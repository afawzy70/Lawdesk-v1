#!/usr/bin/env python3
"""The recovery point of a deployment, run by deploy.sh as the account that already operates Docker for deployments.

  protect  after the recovery backup was taken and BEFORE anything changes: restore that backup into a throw-away database with no
           network, and keep a read-only copy outside the backup rotation. A non-zero exit refuses the deployment.
  verify   after the release is serving: inspect ownership and privileges (read-only), compare row counts with the recovery point and
           re-check the protected backups. It reports; it never changes or rolls back anything.

Protected store (<backup dir>/protected, 0700, files 0400): the first verified recovery point of each schema version and every backup
named in protected-backups.txt. Nothing there is ever deleted by the pipeline. It is on the same disk as the database: it protects
against rotation and bad releases, not against losing the host.

The deployment's output is published (the repository is public): verdicts, backup names and hashes only. Counts and the inspection
lines stay in the report on the host.
"""
import argparse
import datetime
import hashlib
import json
import os
import secrets
import shutil
import signal
import subprocess
import sys
import tempfile
import time
from contextlib import contextmanager
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import preflight  # noqa: E402
import workflow  # noqa: E402

INSPECTION = "ownership and privilege inspection"
INSPECTION_CHECKS = 15  # lines verify-ownership.sql answers with; fewer means it did not all run
SCHEMA_VERSION = "select max(version::int) from lawdesk.flyway_schema_history where success"
TABLES = "select tablename from pg_tables where schemaname = 'lawdesk' order by 1"


def file_hash(path):
    sha = hashlib.sha256()
    with Path(path).open("rb") as handle:
        for block in iter(lambda: handle.read(1 << 20), b""):
            sha.update(block)
    return sha.hexdigest()


class Store:
    def __init__(self, directory):
        self.directory = Path(directory)
        self.manifest = self.directory / "manifest.json"
        self.entries = json.loads(self.manifest.read_text()) if self.manifest.is_file() else {}

    def keep(self, source, reason, schema):
        source = Path(source)
        self.directory.mkdir(mode=0o700, parents=True, exist_ok=True)
        self.directory.chmod(0o700)
        target = self.directory / source.name
        partial = self.directory / (source.name + ".partial")
        partial.unlink(missing_ok=True)
        shutil.copyfile(source, partial)
        partial.chmod(0o400)
        digest = file_hash(source)
        if file_hash(partial) != digest:
            partial.unlink()
            raise workflow.Failed("the protected copy differs from its source")
        os.replace(partial, target)
        self.entries[source.name] = {"sha256": digest, "schema": schema, "reason": reason,
                                     "kept_at": datetime.datetime.now(datetime.timezone.utc).strftime("%FT%TZ")}
        draft = self.directory / "manifest.json.partial"
        draft.write_text(json.dumps(self.entries, indent=1, sort_keys=True) + "\n")
        draft.chmod(0o600)
        os.replace(draft, self.manifest)

    def damaged(self):
        return sorted(name for name, entry in self.entries.items()
                      if not (self.directory / name).is_file() or file_hash(self.directory / name) != entry["sha256"])

    def has_recovery_point(self, schema):
        return any(e["reason"] == "recovery-point" and e["schema"] == schema for e in self.entries.values())


def shrunk_tables(before, after, allowed):
    """Tables that disappeared or hold fewer rows than the recovery point."""
    return sorted(t for t, rows in before.items() if t not in after or (after[t] < rows and t not in allowed))


def judge_inspection(report, lines):
    """One published verdict for the whole inspection: which check failed is role detail and stays on the host."""
    results = [line.rsplit("|", 1) for line in lines.splitlines() if "|" in line]
    report.facts["inspection"] = results
    report.check(INSPECTION, len(results) == INSPECTION_CHECKS and all(passed == "t" for _, passed in results))


def public_evidence(report, phase, release):
    passed = sum(c["ok"] for c in report.checks)
    failed = len(report.checks) - passed
    lines = ["-----BEGIN LAWDESK EVIDENCE-----",
             "recovery phase=%s release=%s result=%s passed=%d failed=%d" % (phase, release, "PASS" if passed and not failed else "FAIL",
                                                                           passed, failed)]
    lines += ["protected=%s sha256=%s reason=%s" % kept for kept in report.facts.get("protected", [])]
    # Not a failure (a new host has no such file), but never silent: a pinned backup that cannot be protected is published.
    lines += ["pinned-not-on-this-host=%s" % name for name in report.facts.get("pins_not_on_this_host", [])]
    lines += ["%s %s" % ("PASS" if c["ok"] else "FAIL", c["check"]) for c in report.checks]
    lines.append("-----END LAWDESK EVIDENCE-----")
    return "\n".join(lines) + "\n"


def row_counts(database, name="lawdesk"):
    return {t: int(database.query('select count(*) from lawdesk."%s"' % t, name)) for t in database.query(TABLES, name).split()}


@contextmanager
def scratch(image, sql):
    """A throw-away database server with no network at all, and the cluster roles a dump refers to."""
    preflight.remove_leftovers()
    name = preflight.PREFIX + secrets.token_hex(3) + "-restore"
    work = Path(tempfile.mkdtemp(prefix="lawdesk-recovery-"))
    try:
        env = work / "db.env"
        env.write_text("POSTGRES_PASSWORD=%s\n" % secrets.token_hex(24))
        env.chmod(0o600)
        preflight.docker("run", "-d", "--name", name, "--network", "none", "--memory", "1g", "--env-file", str(env), image)
        for _ in range(90):
            if preflight.docker("exec", name, "pg_isready", "-h", "127.0.0.1", "-U", "postgres", check=False).returncode == 0:
                break
            time.sleep(1)
        copy = preflight.Database(name)
        copy.psql((sql / "roles.sql").read_text(), "postgres")

        def restore(source, database):
            copy.query("create database %s" % database, "postgres")
            with Path(source).open("rb") as handle:
                return subprocess.run(["docker", "exec", "-i", name, "pg_restore", "--exit-on-error", "-U", "postgres", "-d", database],
                                      stdin=handle, capture_output=True, check=False, timeout=600)

        yield copy, restore
    finally:
        preflight.docker("rm", "-f", "-v", name, check=False)
        shutil.rmtree(work, ignore_errors=True)


def protect(args, report, baseline_file):
    store = Store(Path(args.backup_dir) / "protected")
    report.require("every protected backup still matches its recorded hash", not store.damaged(), store.damaged())
    live_container = args.project + "-db-1"
    live = preflight.Database(live_container)
    image = preflight.out("inspect", "-f", "{{.Config.Image}}", live_container)
    dump = Path(args.dump)
    report.require("the recovery backup exists", dump.is_file() and dump.stat().st_size > 0)
    schema = live.query(SCHEMA_VERSION)
    pins = [p for p in sorted(preflight.expected_changes(HERE / "protected-backups.txt")) if p not in store.entries]
    with scratch(image, Path(args.sql_dir)) as (copy, restore):
        done = restore(dump, "lawdesk")
        report.require("the recovery backup restores completely into an isolated database", done.returncode == 0,
                       done.stderr.decode(errors="replace")[-400:])
        report.require("the restored schema version and tables are those of the running database",
                       copy.query(SCHEMA_VERSION) == schema and copy.query(TABLES) == live.query(TABLES))
        counts = row_counts(copy)
        if not store.has_recovery_point(schema):
            store.keep(dump, "recovery-point", schema)
        for number, pin in enumerate(pins):
            source = Path(args.backup_dir) / pin
            if not source.is_file():
                report.facts.setdefault("pins_not_on_this_host", []).append(pin)
                continue
            done = restore(source, "pinned_%d" % number)
            report.require("a pinned backup restores completely into an isolated database", done.returncode == 0,
                           done.stderr.decode(errors="replace")[-400:])
            store.keep(source, "pinned", copy.query(SCHEMA_VERSION, "pinned_%d" % number))
    report.require("a restore-verified recovery point of this schema version is protected from rotation",
                   store.has_recovery_point(schema) and not store.damaged())
    report.facts["protected"] = [(n, e["sha256"], e["reason"]) for n, e in sorted(store.entries.items())]
    baseline_file.write_text(json.dumps({"release": args.release, "schema": schema, "rows": counts}) + "\n")
    baseline_file.chmod(0o600)


def verify(args, report, baseline_file):
    live = preflight.Database(args.project + "-db-1")
    judge_inspection(report, live.query((Path(args.sql_dir) / "verify-ownership.sql").read_text()))
    baseline = json.loads(baseline_file.read_text()) if baseline_file.is_file() else None
    report.check("a recovery point of this deployment is recorded", baseline is not None and baseline["release"] == args.release)
    store = Store(Path(args.backup_dir) / "protected")
    if baseline:
        lost = shrunk_tables(baseline["rows"], row_counts(live), preflight.expected_changes(HERE / "expected-data-changes.txt"))
        report.check("no table holds fewer rows than the recovery point", not lost, lost)
        report.check("the pre-deployment schema version has a protected recovery point", store.has_recovery_point(baseline["schema"]))
    report.check("every protected backup still matches its recorded hash", bool(store.entries) and not store.damaged(), store.damaged())


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("phase", choices=("protect", "verify"))
    for name in ("--release", "--project", "--sql-dir", "--backup-dir", "--report-dir"):
        parser.add_argument(name, required=True)
    parser.add_argument("--dump")
    args = parser.parse_args()
    for signum in (signal.SIGTERM, signal.SIGHUP, signal.SIGINT):
        signal.signal(signum, preflight.interrupted)
    reports = Path(args.report_dir)
    reports.mkdir(mode=0o700, parents=True, exist_ok=True)
    reports.chmod(0o700)
    baseline_file = reports / "baseline.json"
    report = workflow.Report(echo_detail=False)
    try:
        if args.phase == "protect":
            baseline_file.unlink(missing_ok=True)
            protect(args, report, baseline_file)
        else:
            verify(args, report, baseline_file)
    except BaseException as e:  # any failure, an interruption included, is a finding
        report.check("%s completed" % args.phase, False, "%s: %s" % (type(e).__name__, str(e)[:400]))
    passed = sum(c["ok"] for c in report.checks)
    failed = len(report.checks) - passed
    target = reports / ("%s-%s-%s.json" % (datetime.datetime.now(datetime.timezone.utc).strftime("%Y%m%dT%H%M%SZ"), args.phase, args.release))
    target.write_text(json.dumps({"passed": passed, "failed": failed, "facts": report.facts, "checks": report.checks}, indent=1) + "\n")
    target.chmod(0o600)
    print(public_evidence(report, args.phase, args.release), end="")
    print("recovery: report on the host: %s" % target.name)
    return 0 if passed and not failed else 1


if __name__ == "__main__":
    sys.exit(main())
