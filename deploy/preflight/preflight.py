#!/usr/bin/env python3
"""Pre-deployment rehearsal on a fresh backup of the running installation. deploy.sh runs it, as the account that already operates
Docker for deployments, BEFORE it starts, migrates or changes anything; a non-zero exit refuses the deployment.

On the running project it only reads: `docker inspect/ps/info`, SELECT/SHOW through psql, and one `pg_dump`. Everything else happens
in a throw-away database and backends on their own `--internal` network (no route out, so nothing can be sent to anyone): the backup
is restored, the release's own image runs the ownership scripts and its migrations exactly as deploy.sh will, existing data is
compared column by column, the API is exercised with an account that exists only in the copy, the running release is started on the
migrated copy (so a rollback is known to work), and a backup of the migrated copy is restored once more.

The deployment's output is published (the repository is public): it carries check names and a short evidence block only. Details
go to the report file on the host. Containers, network and temporary secrets are removed, also after SIGTERM or SIGHUP; leftovers
of an earlier interrupted run are removed first. The backup is kept (the newest three).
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
import urllib.request
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import workflow  # noqa: E402

PREFIX = "lawdesk-rehearsal-"
ADMIN = "rehearsal_admin"
KEEP_BACKUPS = 3


def docker(*argv, stdin=None, check=True, timeout=900):
    result = subprocess.run(["docker", *argv], input=stdin, capture_output=True, check=False, timeout=timeout)
    if check and result.returncode != 0:
        raise workflow.Failed("docker %s: %s" % (" ".join(argv[:3]), result.stderr.decode(errors="replace")[-600:]))
    return result


def out(*argv, **kw):
    return docker(*argv, **kw).stdout.decode(errors="replace").strip()


class Database:
    def __init__(self, container):
        self.container = container

    def psql(self, sql, database="lawdesk", check=True):
        return docker("exec", "-i", self.container, "psql", "-X", "-v", "ON_ERROR_STOP=1", "-U", "postgres", "-d", database, "-qAt",
                      stdin=sql.encode(), check=check)

    def query(self, sql, database="lawdesk"):
        return self.psql(sql, database).stdout.decode(errors="replace").strip()

    def columns(self, database="lawdesk"):
        rows = self.query("select table_name || ' ' || string_agg(quote_ident(column_name), ',' order by ordinal_position)"
                          " from information_schema.columns where table_schema = 'lawdesk'"
                          " and table_name in (select tablename from pg_tables where schemaname = 'lawdesk')"
                          " and table_name not in ('flyway_schema_history', 'app_release') group by table_name order by table_name", database)
        return dict(line.split(" ", 1) for line in rows.splitlines())

    def digest(self, columns, database="lawdesk"):
        """Per table: row count and a hash over the given columns of every row, so a column added later changes nothing."""
        result = {}
        for table, names in columns.items():
            exists = self.query("select to_regclass('lawdesk.%s') is not null" % table, database)
            if exists == "t":
                result[table] = self.query("select count(*) || ':' || md5(coalesce(string_agg(h, '' order by h), ''))"
                                           " from (select md5(row(%s)::text) h from lawdesk.%s) y" % (names, table), database)
        return result


class Backend:
    def __init__(self, name, network, image, environment):
        self.name, self.tag, self.base = name, name.rsplit("-", 1)[-1], None
        docker("run", "-d", "--name", name, "--network", network, "--memory", "768m", "--read-only", "--tmpfs", "/tmp",
               "--env-file", str(environment), image)

    def wait(self, timeout=240):
        deadline = time.time() + timeout
        while time.time() < deadline:
            if out("inspect", "-f", "{{.State.Running}}", self.name) != "true":
                return False
            address = out("inspect", "-f", "{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}", self.name)
            try:
                with urllib.request.urlopen("http://%s:8080/actuator/health/readiness" % address, timeout=3) as response:
                    if b'"UP"' in response.read():
                        self.base = "http://%s:8080" % address
                        return True
            except OSError:
                pass
            time.sleep(2)
        return False

    def permission_errors(self):
        logs = docker("logs", self.name, check=False)
        lines = (logs.stdout + logs.stderr).decode(errors="replace").lower().splitlines()
        count = sum(1 for line in lines if "permission denied" in line or "must be owner" in line or "42501" in line)
        return ["%d log line(s) mention a permission error" % count] if count else []

    def permission_diagnostics(self, drill_started, drill_ended):
        """The classified description of the permission errors in the log (workflow.describe_permission_lines): no line, no data."""
        logs = docker("logs", self.name, check=False)
        lines = (logs.stdout + logs.stderr).decode(errors="replace").splitlines()
        return workflow.describe_permission_lines(lines, drill_started, drill_ended)

    def remove(self):
        docker("rm", "-f", "-v", self.name, check=False)


def expected_changes(path):
    if not Path(path).is_file():
        return set()
    return {line.strip() for line in Path(path).read_text().splitlines() if line.strip() and not line.startswith("#")}


def unexpected_changes(before, after, allowed):
    """Tables that disappeared, or whose existing rows or columns changed without the release naming them."""
    return [table for table, value in before.items() if table not in after or (after[table] != value and table not in allowed)]


def public_evidence(report, release, current):
    """What may be published: verdicts, versions, the backup's name and hash. No data, counts of records, paths or settings."""
    passed = sum(c["ok"] for c in report.checks)
    failed = len(report.checks) - passed
    lines = ["-----BEGIN LAWDESK EVIDENCE-----",
             "preflight release=%s running=%s result=%s passed=%d failed=%d" % (release, current, "PASS" if passed and not failed else "FAIL",
                                                                              passed, failed)]
    for key in ("server_version", "tables", "transfer_seconds", "rehearsal_seconds", "split_before", "split_after"):
        if key in report.facts:
            lines.append("%s=%s" % (key, report.facts[key]))
    if "backup" in report.facts:
        lines.append("backup=%s sha256=%s" % (Path(report.facts["backup"]["file"]).name, report.facts["backup"]["sha256"]))
    lines += ["%s %s [%ds]" % ("PASS" if c["ok"] else "FAIL", c["check"], c.get("seconds", 0)) for c in report.checks]
    lines += ["WARN " + w for w in getattr(report, "warnings", [])]
    lines += ["DIAG " + d for d in getattr(report, "diagnostics", [])]
    lines += getattr(report, "steps", [])
    lines.append("-----END LAWDESK EVIDENCE-----")
    return "\n".join(lines) + "\n"


def remove_leftovers():
    for container in out("ps", "-aq", "--filter", "name=" + PREFIX).split():
        docker("rm", "-f", "-v", container, check=False)
    for network in out("network", "ls", "-q", "--filter", "name=" + PREFIX).split():
        docker("network", "rm", network, check=False)


def run(args, report, work, cleanup):
    sql = Path(args.sql_dir)
    live_db, live_backend = args.project + "-db-1", args.project + "-backend-1"
    image = "%s/backend:%s" % (args.registry, args.release)
    backups = Path(args.backup_dir)
    started = time.time()
    remove_leftovers()

    revision = '{{index .Config.Labels "org.opencontainers.image.revision"}}'
    report.require("the candidate image carries the released commit", out("image", "inspect", "-f", revision, image) == args.release)
    running_image = out("inspect", "-f", "{{.Image}}", live_backend)
    report.require("the running backend is the recorded release", out("inspect", "-f", revision, live_backend) == args.current)
    report.require("no migration job of this project is running",
                   not out("ps", "-q", "--filter", "label=com.docker.compose.project=" + args.project,
                           "--filter", "label=com.docker.compose.service=migrate"))
    live = Database(live_db)
    db_image = out("inspect", "-f", "{{.Config.Image}}", live_db)
    report.facts["server_version"] = live.query("show server_version")
    flyway_head = live.query("select max(version::int) from lawdesk.flyway_schema_history where success")
    split_before = live.query("select pg_get_userbyid(nspowner) from pg_namespace where nspname = 'lawdesk'") == "lawdesk_owner"
    report.facts["split_before"] = split_before
    size = int(live.query("select pg_database_size('lawdesk')"))
    root = out("info", "-f", "{{.DockerRootDir}}")
    backups.mkdir(parents=True, exist_ok=True)
    free = min(shutil.disk_usage(p).free for p in (root, str(backups)) if os.path.exists(p))
    report.require("enough free disk (five times the database and 3 GB)", free > max(5 * size, 3 * 10 ** 9), free)
    report.facts["live_inspection"] = live.psql((sql / "inspect-ownership.sql").read_text()).stdout.decode().splitlines()

    stamp = datetime.datetime.now(datetime.timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    dump = backups / ("%s-%s.preflight.pgdump" % (stamp, args.current))
    old = os.umask(0o077)
    try:
        with dump.open("wb") as handle:
            result = subprocess.run(["docker", "exec", live_db, "pg_dump", "-U", "postgres", "-d", "lawdesk", "-Fc"], stdout=handle,
                                    stderr=subprocess.PIPE, check=False, timeout=900)
    finally:
        os.umask(old)
    report.require("backup of the running database taken", result.returncode == 0 and dump.stat().st_size > 0, result.stderr.decode()[-300:])
    sha = hashlib.sha256()
    with dump.open("rb") as handle:
        for block in iter(lambda: handle.read(1 << 20), b""):
            sha.update(block)
    report.facts["backup"] = {"file": str(dump), "bytes": dump.stat().st_size, "sha256": sha.hexdigest()}
    for stale in sorted(backups.glob("*.preflight.pgdump"), reverse=True)[KEEP_BACKUPS:]:
        stale.unlink()

    # ---- the isolated copy
    run_id = PREFIX + secrets.token_hex(3)
    docker("network", "create", "--internal", run_id)
    cleanup.append(lambda: docker("network", "rm", run_id, check=False))
    passwords = {"db_app_password": secrets.token_hex(24), "db_owner_password": secrets.token_hex(24)}
    mounts = []
    for name, value in passwords.items():
        path = work / name
        path.write_text(value + "\n")
        path.chmod(0o644)  # read by the postgres user inside the container; the 0700 work directory protects it on the host
        mounts += ["-v", "%s:/run/secrets/%s:ro" % (path, name)]
    superuser_env = work / "db.env"
    superuser_env.write_text("POSTGRES_PASSWORD=%s\n" % secrets.token_hex(24))
    superuser_env.chmod(0o600)
    db_name = run_id + "-db"
    cleanup.append(lambda: docker("rm", "-f", "-v", db_name, check=False))
    docker("run", "-d", "--name", db_name, "--network", run_id, "--memory", "1g", "--env-file", str(superuser_env), *mounts, db_image)
    for _ in range(90):
        if docker("exec", db_name, "pg_isready", "-h", "127.0.0.1", "-U", "postgres", check=False).returncode == 0:
            break
        time.sleep(1)
    copy = Database(db_name)

    def restore(source, database):
        copy.query("create database %s" % database, "postgres")
        with source.open("rb") as handle:
            done = subprocess.run(["docker", "exec", "-i", db_name, "pg_restore", "--exit-on-error", "-U", "postgres", "-d", database],
                                  stdin=handle, capture_output=True, check=False, timeout=900)
        report.require("the backup restores completely into the isolated database '%s'" % database, done.returncode == 0,
                       done.stderr.decode()[-400:])

    def provision_as_running(database="lawdesk"):
        """Database-level privileges are not part of a dump: give the copy those of the running installation."""
        if split_before:
            copy.psql((sql / "ownership.sql").read_text(), database)
            copy.psql((sql / "passwords.sql").read_text(), database)
        else:
            copy.psql((sql / "app-role.sql").read_text(), "postgres")

    copy.psql((sql / "roles.sql").read_text(), "postgres")
    restore(dump, "lawdesk")
    provision_as_running()
    columns = copy.columns()
    before = copy.digest(columns)
    report.facts["tables"] = len(before)

    def environment(name, extra=()):
        path = work / name
        path.write_text("\n".join(["SPRING_DATASOURCE_URL=jdbc:postgresql://%s:5432/lawdesk" % db_name,
                                   "SPRING_DATASOURCE_USERNAME=lawdesk_app", "SPRING_DATASOURCE_PASSWORD=" + passwords["db_app_password"],
                                   "LAWDESK_FOLLOWUP_SCHEDULE_ENABLED=false", "LAWDESK_OCR_SCHEDULE_ENABLED=false",
                                   "LAWDESK_RELEASE=rehearsal", *extra]) + "\n")
        path.chmod(0o600)
        return path

    previous_env = environment("previous.env")
    current_env = environment("current.env", ("SPRING_FLYWAY_ENABLED=false",))
    owner_env = work / "owner.env"
    owner_env.write_text("SPRING_DATASOURCE_URL=jdbc:postgresql://%s:5432/lawdesk\nSPRING_DATASOURCE_USERNAME=lawdesk_owner\n"
                         "SPRING_DATASOURCE_PASSWORD=%s\n" % (db_name, passwords["db_owner_password"]))
    owner_env.chmod(0o600)

    def backend(label, source, env):
        name = run_id + "-" + label
        cleanup.append(lambda: docker("rm", "-f", "-v", name, check=False))
        instance = Backend(name, run_id, source, env)
        report.require("%s: backend becomes ready on the restored data" % instance.tag, instance.wait())
        return instance

    serving = backend("runningRelease", running_image, previous_env)

    # ---- the release, in deploy.sh's order, while the running release serves the copy
    transfer = time.time()
    copy.psql("".join((sql / n).read_text() for n in ("database.sql", "roles.sql", "ownership.sql", "passwords.sql")), "postgres")
    report.facts["transfer_seconds"] = round(time.time() - transfer, 2)
    cleanup.append(lambda: docker("rm", "-f", "-v", run_id + "-migrate", check=False))  # also after a time-out
    result = docker("run", "--rm", "--name", run_id + "-migrate", "--network", run_id, "--memory", "768m", "--read-only", "--tmpfs", "/tmp",
                    "--env-file", str(owner_env), image, "migrate", check=False)
    report.require("ownership transfer and migration job succeed on the copy", result.returncode == 0,
                   result.stdout.decode(errors="replace")[-600:])
    copy.psql((sql / "ownership.sql").read_text())
    audit = copy.psql((sql / "audit.sql").read_text(), check=False)
    report.require("privilege audit passes on the copy", audit.returncode == 0, audit.stderr.decode()[-600:])
    report.facts["split_after"] = copy.query("select pg_get_userbyid(nspowner) from pg_namespace where nspname = 'lawdesk'") == "lawdesk_owner"
    after = copy.digest(columns)
    changed = unexpected_changes(before, after, expected_changes(Path(__file__).resolve().parent / "expected-data-changes.txt"))
    report.require("no existing table, row or column value changed unexpectedly", not changed, {t: (before[t], after.get(t)) for t in changed})
    report.check("no unvalidated constraint and no invalid index", copy.query(
        "select (select count(*) from pg_constraint where not convalidated) + (select count(*) from pg_index where not indisvalid)") == "0")
    serving.remove()

    # ---- the application on the migrated data, with an account that exists only in this copy
    copy.query("create database hashing", "postgres")
    copy.query("create extension pgcrypto", "hashing")
    hashed = "{bcrypt}" + copy.query("select crypt('%s', gen_salt('bf', 10))" % workflow.NEW_PASSWORD, "hashing")
    copy.psql("""
        insert into lawdesk.app_user (username, email, display_name, password_hash, created_by, updated_by)
          values ('%s', 'rehearsal@example.invalid', 'rehearsal only', '%s', gen_random_uuid(), gen_random_uuid());
        insert into lawdesk.user_role (user_id, role_id)
          select u.id, r.id from lawdesk.app_user u, lawdesk.app_role r where u.username = '%s' and r.code = 'ADMIN';
    """ % (ADMIN, hashed, ADMIN))
    candidate = backend("candidate", image, current_env)
    workflow.workflow(candidate, report, 7001, admin_name=ADMIN)
    candidate.remove()
    if not split_before:
        copy.psql((sql / "app-role.sql").read_text(), "postgres")  # what a rollback to the running release runs
    rollback = backend("rollbackRelease", running_image, previous_env)
    workflow.workflow(rollback, report, 7002, admin_name=ADMIN)
    rollback.remove()

    # ---- recovery after the deployment: a backup of the migrated database restores
    copy.psql((sql / "ownership.sql").read_text())
    split = copy.digest(columns)
    second = work / "migrated.dump"
    with second.open("wb") as handle:
        subprocess.run(["docker", "exec", db_name, "pg_dump", "-U", "postgres", "-d", "lawdesk", "-Fc"], stdout=handle, check=True, timeout=900)
    restore(second, "lawdesk_restored")
    copy.psql((sql / "ownership.sql").read_text(), "lawdesk_restored")
    audit = copy.psql((sql / "audit.sql").read_text(), "lawdesk_restored", check=False)
    report.check("a backup of the migrated database restores and passes the audit", audit.returncode == 0, audit.stderr.decode()[-400:])
    report.check("that restore is identical", copy.digest(columns, "lawdesk_restored") == split)

    report.check("the running installation was not changed", out("inspect", "-f", "{{.Image}}", live_backend) == running_image
                 and live.query("select max(version::int) from lawdesk.flyway_schema_history where success") == flyway_head)
    report.facts["rehearsal_seconds"] = round(time.time() - started)


class Interrupted(BaseException):
    pass


def interrupted(signum, frame):
    raise Interrupted(signum)


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    for name in ("--release", "--current", "--project", "--registry", "--sql-dir", "--backup-dir", "--report-dir"):
        parser.add_argument(name, required=True)
    args = parser.parse_args()
    if not (Path(args.sql_dir) / "ownership.sql").is_file():
        print("preflight: %s predates the separated ownership; nothing to rehearse" % args.release)
        return 0
    for signum in (signal.SIGTERM, signal.SIGHUP, signal.SIGINT):
        signal.signal(signum, interrupted)
    report = workflow.Report(echo_detail=False)
    work = Path(tempfile.mkdtemp(prefix="lawdesk-preflight-"))
    cleanup = []
    try:
        run(args, report, work, cleanup)
    except BaseException as e:  # any failure, an interruption included, refuses the deployment after cleaning up
        report.check("preflight completed (%s)" % type(e).__name__, False, "%s: %s" % (type(e).__name__, str(e)[:400]))
    finally:
        for signum in (signal.SIGTERM, signal.SIGHUP, signal.SIGINT):
            signal.signal(signum, signal.SIG_IGN)
        for step in reversed(cleanup):
            try:
                step()
            except Exception as e:  # keep cleaning
                print("preflight cleanup: %s" % type(e).__name__)
        shutil.rmtree(work, ignore_errors=True)
    passed = sum(c["ok"] for c in report.checks)
    failed = len(report.checks) - passed
    reports = Path(args.report_dir)
    reports.mkdir(mode=0o700, parents=True, exist_ok=True)
    reports.chmod(0o700)
    target = reports / ("%s-%s.json" % (datetime.datetime.now(datetime.timezone.utc).strftime("%Y%m%dT%H%M%SZ"), args.release))
    target.write_text(json.dumps({"passed": passed, "failed": failed, "facts": report.facts, "checks": report.checks}, indent=1,
                                 ensure_ascii=False) + "\n")
    target.chmod(0o600)
    print(public_evidence(report, args.release, args.current), end="")
    print("preflight: report on the host: %s" % target.name)
    return 0 if passed and not failed else 1


if __name__ == "__main__":
    sys.exit(main())
