#!/usr/bin/env python3
"""M1-pre pre-deployment preflight for the staging host, run by an operator with Docker access (devops). NOT part of the product.

WHAT IT DOES TO THE RUNNING STACK: reads only. `docker inspect`, `psql` running the READ ONLY inspect-ownership.sql, and one
`pg_dump` (a normal online backup). It never restarts, writes, migrates or reconfigures anything of the running project.

Everything else happens in a throw-away PostgreSQL and backend on their own `--internal` network (no route out, so nothing can be
sent to anyone): the backup is restored there, the previous release is started on it, the ownership transfer and migration of the
candidate run exactly as deploy.sh runs them, data digests are compared, the API is exercised with a temporary account that exists
only in the copy, the previous release is started again on the split schema (rollback safety), and a dump of the split copy is
restored once more. Containers, network, built image and temporary secrets are removed; the backup is kept.

The report holds check results, versions, role/ownership facts, row counts and hashes: no data rows, no secrets, no application
log lines. Usage (from a checkout of the candidate):

    python3 -I tools/db-split/uat_preflight.py [--home /srv/deployments/lawdesk] [--project lawdesk-staging]

Exit 0 only if every check passed. A failed or skipped check means: do not deploy.
"""
import argparse
import datetime
import fcntl
import hashlib
import json
import os
import secrets
import shutil
import subprocess
import sys
import tempfile
import time
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import compat_drill  # noqa: E402  (the API workflow and the report)

CHECKOUT = HERE.parents[1]
SQL = CHECKOUT / "deploy" / "postgres"
REHEARSAL_ADMIN = "rehearsal_admin"


class Docker:
    def __init__(self, report):
        self.report = report

    def run(self, *argv, stdin=None, check=True, timeout=1800):
        result = subprocess.run(["docker", *argv], input=stdin, capture_output=True, check=False, timeout=timeout)
        if check and result.returncode != 0:
            raise compat_drill.Failed("docker %s: %s" % (" ".join(argv[:3]), result.stderr.decode(errors="replace")[-600:]))
        return result

    def out(self, *argv, **kw):
        return self.run(*argv, **kw).stdout.decode(errors="replace").strip()


class Database:
    """psql inside a database container; the superuser connects over the local socket as deploy.sh does."""

    def __init__(self, docker, container):
        self.docker, self.container = docker, container

    def psql(self, sql, database="lawdesk", check=True):
        return self.docker.run("exec", "-i", self.container, "psql", "-X", "-v", "ON_ERROR_STOP=1", "-U", "postgres", "-d", database,
                               "-qAt", stdin=sql.encode(), check=check)

    def query(self, sql, database="lawdesk"):
        return self.psql(sql, database).stdout.decode(errors="replace").strip()

    def digest(self, database="lawdesk"):
        """Row count and a hash of per-row hashes for every table; no value leaves the database."""
        tables = self.query("select tablename from pg_tables where schemaname = 'lawdesk'"
                            " and tablename not in ('flyway_schema_history', 'app_release') order by 1", database).split()
        return {t: self.query("select count(*) || ':' || md5(coalesce(string_agg(h, '' order by h), ''))"
                              " from (select md5(x::text) h from lawdesk.%s x) y" % t, database) for t in tables}


class Backend:
    def __init__(self, docker, name, network, image, env_file, command=()):
        self.docker, self.name, self.tag = docker, name, name.rsplit("-", 1)[-1]
        docker.run("run", "-d", "--name", name, "--network", network, "--memory", "768m", "--read-only", "--tmpfs", "/tmp",
                   "--env-file", str(env_file), image, *command)
        self.base = None

    def wait(self, timeout=300):
        deadline = time.time() + timeout
        while time.time() < deadline:
            state = json.loads(self.docker.out("inspect", "-f", "{{json .State}}", self.name))
            if not state["Running"]:
                return False
            address = self.docker.out("inspect", "-f", "{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}", self.name)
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
        logs = self.docker.run("logs", self.name, check=False)
        text = (logs.stdout + logs.stderr).decode(errors="replace").lower()
        return ["%d line(s) mention a permission error" % n for n in
                [sum(1 for line in text.splitlines() if "permission denied" in line or "must be owner" in line or "42501" in line)] if n]

    def remove(self):
        self.docker.run("rm", "-f", "-v", self.name, check=False)


def run(args, report, docker, work, cleanup):
    home = Path(args.home)
    project = args.project
    live_db, live_backend = project + "-db-1", project + "-backend-1"
    stamp = datetime.datetime.now(datetime.timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    run_id = "lawdesk-rehearsal-" + secrets.token_hex(3)

    # ---- facts about the running installation (read only)
    lock = home / "state" / "deploy.lock"
    if lock.exists():
        with lock.open("a") as handle:
            try:
                fcntl.flock(handle, fcntl.LOCK_EX | fcntl.LOCK_NB)
                fcntl.flock(handle, fcntl.LOCK_UN)
                free = True
            except OSError:
                free = False
        report.require("no deployment is running (deploy lock free)", free)
    current = (home / "state" / "current-release").read_text().strip()
    revision = docker.out("inspect", "-f", '{{index .Config.Labels "org.opencontainers.image.revision"}}', live_backend)
    previous_image = docker.out("inspect", "-f", "{{.Image}}", live_backend)
    db_image = docker.out("inspect", "-f", "{{.Config.Image}}", live_db)
    report.facts.update(recorded_release=current, running_backend_revision=revision, database_image=db_image,
                        docker_server=docker.out("version", "-f", "{{.Server.Version}}"))
    report.require("the running backend container is the recorded release (%s)" % current[:12], revision == current, revision)
    live = Database(docker, live_db)
    report.facts["server_version"] = live.query("show server_version")
    report.facts["database_bytes"] = int(live.query("select pg_database_size('lawdesk')"))
    report.facts["flyway_head"] = live.query("select max(version::int) from lawdesk.flyway_schema_history where success")
    root = docker.out("info", "-f", "{{.DockerRootDir}}")
    free_bytes = {p: shutil.disk_usage(p).free for p in (root, str(home / "backups")) if os.path.exists(p)}
    report.facts["free_bytes"] = free_bytes
    report.require("free disk is at least five times the database and 3 GB",
                   free_bytes and min(free_bytes.values()) > max(5 * report.facts["database_bytes"], 3 * 10 ** 9), free_bytes)
    report.facts["containers"] = docker.out("ps", "--format", "{{.Names}}\t{{.Status}}").splitlines()
    report.facts["ownership_inspection"] = live.psql((SQL / "inspect-ownership.sql").read_text()).stdout.decode().splitlines()

    # ---- backup of the live database (online, read only)
    backups = home / "backups"
    dump = backups / ("%s-%s.preflight.pgdump" % (stamp, current))
    old = os.umask(0o077)
    try:
        with dump.open("wb") as handle:
            result = subprocess.run(["docker", "exec", live_db, "pg_dump", "-U", "postgres", "-d", "lawdesk", "-Fc"],
                                    stdout=handle, stderr=subprocess.PIPE, check=False, timeout=3600)
    finally:
        os.umask(old)
    report.require("backup taken", result.returncode == 0 and dump.stat().st_size > 0, result.stderr.decode()[-300:])
    sha = hashlib.sha256()
    with dump.open("rb") as handle:
        for block in iter(lambda: handle.read(1 << 20), b""):
            sha.update(block)
    report.facts["backup"] = {"file": str(dump), "bytes": dump.stat().st_size, "sha256": sha.hexdigest()}

    # ---- isolated environment
    docker.run("network", "create", "--internal", run_id)
    cleanup.append(lambda: docker.run("network", "rm", run_id, check=False))
    passwords = {"db_app_password": secrets.token_hex(24), "db_owner_password": secrets.token_hex(24)}
    mounts = []
    for name, value in passwords.items():
        path = work / name
        path.write_text(value + "\n")
        path.chmod(0o644)  # read by the postgres user inside the container; the 0700 work directory protects it here
        mounts += ["-v", "%s:/run/secrets/%s:ro" % (path, name)]
    db_name = run_id + "-db"
    docker.run("run", "-d", "--name", db_name, "--network", run_id, "--memory", "1g",
               "-e", "POSTGRES_PASSWORD=" + secrets.token_hex(24), *mounts, db_image)
    cleanup.append(lambda: docker.run("rm", "-f", "-v", db_name, check=False))
    for _ in range(90):
        if docker.run("exec", db_name, "pg_isready", "-h", "127.0.0.1", "-U", "postgres", check=False).returncode == 0:
            break
        time.sleep(1)
    copy = Database(docker, db_name)

    def restore(database):
        copy.query("create database %s" % database, "postgres")
        with dump_source.open("rb") as handle:
            result = subprocess.run(["docker", "exec", "-i", db_name, "pg_restore", "--exit-on-error", "-U", "postgres", "-d", database],
                                    stdin=handle, capture_output=True, check=False, timeout=3600)
        report.require("restore of %s into the isolated database '%s'" % (dump_source.name, database), result.returncode == 0,
                       result.stderr.decode()[-400:])

    dump_source = dump
    copy.psql((SQL / "roles.sql").read_text(), "postgres")
    started = time.time()
    restore("lawdesk")
    report.facts["restore_seconds"] = round(time.time() - started, 1)
    copy.psql((SQL / "app-role.sql").read_text(), "postgres")  # today's database-level privileges, as on the live server
    before = copy.digest()
    report.facts["tables"] = len(before)
    report.facts["rows"] = sum(int(v.split(":")[0]) for v in before.values())
    report.facts["rows_by_table"] = {k: int(v.split(":")[0]) for k, v in before.items() if not v.startswith("0:")}
    report.facts["owner_before"] = copy.query("select pg_get_userbyid(nspowner) from pg_namespace where nspname = 'lawdesk'")

    def env_file(name, role, password, extra=()):
        path = work / name
        path.write_text("\n".join(["SPRING_DATASOURCE_URL=jdbc:postgresql://%s:5432/lawdesk" % db_name,
                                   "SPRING_DATASOURCE_USERNAME=" + role, "SPRING_DATASOURCE_PASSWORD=" + password,
                                   "LAWDESK_FOLLOWUP_SCHEDULE_ENABLED=false", "LAWDESK_OCR_SCHEDULE_ENABLED=false",
                                   "LAWDESK_RELEASE=rehearsal", *extra]) + "\n")
        path.chmod(0o600)
        return path

    previous_env = env_file("previous.env", "lawdesk_app", passwords["db_app_password"])
    current_env = env_file("current.env", "lawdesk_app", passwords["db_app_password"], ("SPRING_FLYWAY_ENABLED=false",))
    owner_env = env_file("owner.env", "lawdesk_owner", passwords["db_owner_password"])

    def backend(label, image, environment):
        instance = Backend(docker, run_id + "-" + label, run_id, image, environment)
        cleanup.append(instance.remove)
        report.require("%s: backend becomes ready on the restored data" % instance.tag, instance.wait())
        return instance

    previous = backend("previousLegacy", previous_image, previous_env)

    # ---- build the candidate and transfer, exactly in deploy.sh's order, while the previous release is serving
    candidate_sha = subprocess.run(["git", "-C", str(CHECKOUT), "rev-parse", "HEAD"], capture_output=True, text=True, check=True).stdout.strip()
    report.facts["candidate_sha"] = candidate_sha
    image = "lawdesk-rehearsal/backend:" + candidate_sha
    docker.run("build", "-q", "--label", "org.opencontainers.image.revision=" + candidate_sha, "-t", image, str(CHECKOUT / "backend"))
    cleanup.append(lambda: docker.run("image", "rm", image, check=False))
    started = time.time()
    copy.psql("".join((SQL / n).read_text() for n in ("database.sql", "roles.sql", "ownership.sql", "passwords.sql")), "postgres")
    report.facts["transfer_seconds"] = round(time.time() - started, 2)
    result = docker.run("run", "--rm", "--network", run_id, "--memory", "768m", "--read-only", "--tmpfs", "/tmp",
                        "--env-file", str(owner_env), image, "migrate", check=False)
    report.require("candidate migration job succeeds", result.returncode == 0, "exit %d" % result.returncode)
    copy.psql((SQL / "ownership.sql").read_text())
    audit = copy.psql((SQL / "audit.sql").read_text(), check=False)
    report.require("privilege audit passes", audit.returncode == 0, audit.stderr.decode()[-600:])
    report.facts["owner_after"] = copy.query("select pg_get_userbyid(nspowner) from pg_namespace where nspname = 'lawdesk'")
    after = copy.digest()
    report.require("%d tables: row counts and content hashes unchanged by transfer and migration" % len(before), after == before,
                   compat_drill.diff(before, after))
    report.check("no unvalidated constraint and no invalid index", copy.query(
        "select (select count(*) from pg_constraint where not convalidated) + (select count(*) from pg_index where not indisvalid)") == "0")
    report.facts["transfer_total_seconds"] = round(time.time() - started, 1)
    previous.remove()

    # ---- the application on the restored data, with an account that exists only in this copy
    copy.query("create database hashing", "postgres")
    copy.query("create extension pgcrypto", "hashing")
    hashed = "{bcrypt}" + copy.query("select crypt('%s', gen_salt('bf', 10))" % compat_drill.NEW_PASSWORD, "hashing")
    copy.psql("""
        insert into lawdesk.app_user (username, email, display_name, password_hash, created_by, updated_by)
          values ('%s', 'rehearsal@example.invalid', 'rehearsal only', '%s', gen_random_uuid(), gen_random_uuid());
        insert into lawdesk.user_role (user_id, role_id)
          select u.id, r.id from lawdesk.app_user u, lawdesk.app_role r where u.username = '%s' and r.code = 'ADMIN';
    """ % (REHEARSAL_ADMIN, hashed, REHEARSAL_ADMIN))
    candidate = backend("candidate", image, current_env)
    compat_drill.workflow(candidate, report, 7001, admin_name=REHEARSAL_ADMIN)
    candidate.remove()
    rollback = backend("previousOnSplit", previous_image, previous_env)
    compat_drill.workflow(rollback, report, 7002, admin_name=REHEARSAL_ADMIN)
    rollback.remove()

    # ---- the split database's own backup restores
    split = copy.digest()
    dump_source = work / "split.dump"
    with dump_source.open("wb") as handle:
        subprocess.run(["docker", "exec", db_name, "pg_dump", "-U", "postgres", "-d", "lawdesk", "-Fc"], stdout=handle, check=True, timeout=3600)
    restore("lawdesk_restored")
    copy.psql((SQL / "ownership.sql").read_text(), "lawdesk_restored")
    audit = copy.psql((SQL / "audit.sql").read_text(), "lawdesk_restored", check=False)
    report.check("restore of the split database: audit passes", audit.returncode == 0, audit.stderr.decode()[-400:])
    report.check("restore of the split database: identical", copy.digest("lawdesk_restored") == split)

    # ---- the running stack was not touched
    report.check("the running installation still has the same containers, release and flyway head",
                 docker.out("inspect", "-f", "{{.Image}}", live_backend) == previous_image
                 and (home / "state" / "current-release").read_text().strip() == current
                 and live.query("select max(version::int) from lawdesk.flyway_schema_history where success") == report.facts["flyway_head"])


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--home", default="/srv/deployments/lawdesk")
    parser.add_argument("--project", default="lawdesk-staging")
    parser.add_argument("--report-dir", default="/tmp/lawdesk-uat-preflight")
    args = parser.parse_args()
    report = compat_drill.Report()
    docker = Docker(report)
    work = Path(tempfile.mkdtemp(prefix="lawdesk-preflight-"))
    cleanup = []
    try:
        run(args, report, docker, work, cleanup)
    except Exception as e:  # any failure is a failed gate, reported
        report.check("preflight stopped", False, "%s: %s" % (type(e).__name__, str(e)[:400]))
    finally:
        for step in reversed(cleanup):
            try:
                step()
            except Exception as e:
                print("cleanup:", e)
        shutil.rmtree(work, ignore_errors=True)
    for check in report.checks:
        if check["ok"]:
            check.pop("detail", None)
        else:
            check["detail"] = check["detail"][:200]
    passed = sum(c["ok"] for c in report.checks)
    summary = {"passed": passed, "failed": len(report.checks) - passed, "facts": report.facts, "checks": report.checks}
    out = Path(args.report_dir)
    out.mkdir(parents=True, exist_ok=True)
    out.chmod(0o755)
    target = out / ("report-%s.json" % datetime.datetime.now(datetime.timezone.utc).strftime("%Y%m%dT%H%M%SZ"))
    target.write_text(json.dumps(summary, indent=1, ensure_ascii=False) + "\n")
    target.chmod(0o644)
    print("RESULT passed=%d failed=%d report=%s" % (passed, summary["failed"], target))
    return 0 if summary["failed"] == 0 and passed > 0 else 1


if __name__ == "__main__":
    sys.exit(main())
