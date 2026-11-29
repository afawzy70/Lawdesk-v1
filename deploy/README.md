# LawDesk staging deployment (LD-006)

Status: **prepared and tested in CI, not deployed yet.** Host setup is the devops runbook
(`docs/operations/STAGING-RUNBOOK.md`). Nothing here restarts or recreates Matbakhy.

## What runs

Compose project `lawdesk-staging` (`compose.yaml`): `db` (PostgreSQL 18.6), `backend` (Spring Boot), `web` (nginx with
the React build, forwarding `/api/*` and the public health endpoints). No host ports are published. `db` and `backend`
are on an internal-only network; only `web` joins the external network `lawdesk-edge` (alias `lawdesk-web`).
Containers drop all capabilities, use `no-new-privileges`, read-only root file systems (backend, web), memory limits,
health checks and size-bounded logs. A one-shot `migrate` job (the backend image) applies the migrations as the schema
owner; the backend connects as `lawdesk_app`, which owns nothing (see "Database ownership").

Observability baseline: structured JSON (ECS) logs with request ids (`docker compose logs`), container health checks
(readiness includes the database), `app_release` rows recording each started build, and `state/history.log` written by
the deploy script.

## Database ownership (M1-pre)

| Role | Login | What it is |
|------|-------|------------|
| `lawdesk_owner` | yes, only in the `migrate` job | owns the schema and every object; Flyway runs as this role |
| `lawdesk_dml` | no (group) | read and write rows, use sequences, run the existing functions; no `TRUNCATE`, `TRIGGER`, `REFERENCES`, `CREATE`, `TEMPORARY` |
| `lawdesk_app` | yes (backend) | member of `lawdesk_dml`, owns nothing; reads but never writes `flyway_schema_history` |
| `lawdesk_legal` | **no** | reserved for a later milestone; no password exists |
| `lawdesk_operator` | **no** (group) | reserved; holds no privilege; person logins are added by hand (`postgres/operator-login.sql`), none by default |

**Rehearsal before anything changes.** For every release that replaces a running one, `deploy.sh` first runs
`preflight/preflight.py` (as the account that deploys; the gate needs no change): it reads the running installation,
takes a backup, restores it into a throw-away database on a network with no route out, runs the release's own ownership
scripts and migrations there, compares every existing row and column (`preflight/expected-data-changes.txt` names the
tables a release is meant to change), drives the API, starts the running release on the migrated copy (so a rollback is
known to work) and restores a backup of the result. Any failure refuses the deployment with nothing changed. Then the
recovery backup is taken and the release is applied; afterwards the running backend image must carry the released
commit. A rollback is never rehearsed; `LAWDESK_PREFLIGHT=off` exists for `host/rollback-drill.sh` only. Reports stay
on the host (`state/preflight/`); only verdicts, versions and hashes are published, because the repository is public.

**Recovery point and inspection** (`preflight/recovery.py`, run by `deploy.sh`; the gate needs no change):

- *Before anything changes* the recovery backup is restored into a throw-away database with **no network**; a backup that does
  not restore refuses the deployment. A read-only copy is kept in `backups/protected/` (0700, files 0400, SHA-256 recorded):
  the first verified recovery point of each schema version, plus the names in `preflight/protected-backups.txt`. The pipeline
  never deletes from it; its hashes are re-checked at every deployment. It is on the same disk as the database, so it is not an
  off-host backup.
- *After the release is serving* `postgres/verify-ownership.sql` inspects ownership and privileges in a read-only transaction,
  row counts are compared with the recovery point, and the protected hashes are checked again. A finding turns the pipeline run
  red and **never rolls back or restores by itself** (users may already have written).
- Published: one aggregate verdict for the inspection, backup names and hashes. The individual checks, row counts and role
  detail stay in `state/recovery/` (0700) on the host.
**What the public log may say.** Staging's account, address and URL are GitHub *secrets*, and every line the host sends passes
through a filter in `deploy-staging.yml` that replaces paths (keeping the file name), accounts, addresses and host names. No
line is dropped. The unfiltered log stays on the host (`logs/`, deploying account only).

**Limits** (measured on staging 2026-11-29: preflight 906 s, protect 61 s, verify 40 s, whole job 20 min): preflight 1800 s,
each recovery phase 900 s, the CI job 75 min. `deploy.sh` logs how long each took and warns above three quarters.

- A legitimate deletion by a user during the deployment shows as "fewer rows": investigate the host report before acting.

`deploy.sh` then runs, in this order: `database.sql` → `roles.sql` → `ownership.sql` → `passwords.sql`, the `migrate` job,
`ownership.sql` again, `audit.sql`, and only then starts the backend and web. A failure before the last step leaves the
running release serving. All scripts are idempotent. On an existing installation `ownership.sql` transfers every object
owned by `lawdesk_app` to `lawdesk_owner` in one transaction (20 s lock timeout); nothing in the data changes. The owner's
password file `db_owner_password.txt` is generated by `deploy.sh` when missing and is never mounted into the backend.

* **Audit** (also after any restore): `psql -U postgres -d lawdesk -v ON_ERROR_STOP=1 -f postgres/audit.sql`.
* **Before the first transfer** of an installation: `postgres/inspect-ownership.sql` (read-only) and keep the output.
* **Rolling back to a release from before the split** uses that release's own `app-role.sql`; it runs on the split schema
  because it needs no migration of its own. Its script grants `TEMPORARY` to `lawdesk_app` again until the next
  deployment withdraws it. **Limit:** a release that has to run its own DDL cannot start on the split schema; it fails
  without changing anything. The only way back for such a case is the operator's `postgres/revert-ownership.sql`
  (emergency, after a backup), which removes the protection until the next deployment.
* **Restore:** `roles.sql` first (the dump names these owners), then an empty database, `pg_restore --exit-on-error`,
  then `ownership.sql`, `passwords.sql`, `audit.sql`. Do not create the schema before `pg_restore`.

## Deploy, verify, roll back

On the host these run through the gate (`lawdesk-deploy-gate deploy <sha>` / `rollback` / `status`), which sets
`LAWDESK_IMAGE_SOURCE=local` and the host paths. Directly (e.g. with registry images):

```bash
LAWDESK_REGISTRY=<registry> scripts/deploy.sh <commit-sha>
scripts/rollback.sh               # redeploys the previous release
LAWDESK_TAG=<sha> LAWDESK_REGISTRY=<registry> scripts/smoke.sh
```

`deploy.sh` takes a lock (one deployment at a time), pulls the two images for that exact SHA (or, with
`LAWDESK_IMAGE_SOURCE=local`, refuses unless they were built on the host), dumps the database when
`LAWDESK_BACKUP_DIR` is set and a release is running, starts them with
`docker compose up --wait`, runs `smoke.sh`, and records the release. If health checks or the smoke test fail it
redeploys the running release and exits 1; if the release that failed *is* the running one (a redeploy), it falls
back to the release before it and forgets the failed one as a rollback target. `smoke.sh` fails on the first check
that does not hold: web and SPA reachable, readiness body `UP`, `/api/v1/cases` exactly 401, `/actuator/env` exactly
404. Migrations are forward-only; an older release still starts on a newer
schema (tested in LD-004). Data volumes are never removed by these scripts.

## Staging on Contabo

Automatic deployment after every validated merge into `develop`, the host gate, image builds on the host, the shared
proxy route and every operator command are in [`docs/operations/STAGING-RUNBOOK.md`](../docs/operations/STAGING-RUNBOOK.md).

| Path | Role |
|------|------|
| `host/lawdesk-deploy-gate` | SSH forced command for CI: `deploy <sha>` / `rollback` / `status` |
| `host/bootstrap.sh` | one-time, idempotent host preparation as `devops` |
| `host/rollback-drill.sh` | proves on the real stack that a broken release is rolled back |
| `proxy/attach.sh`, `proxy/detach.sh` | add/remove the LawDesk site on the shared Caddy in place (no restart) |

## Dedicated QA accounts on UAT

Independent QA signs in with its own accounts, never the bootstrap administrator. `qa/qa_accounts.py` (Python, outside
the shell-only `host/` directory) uses only the public user administration API. It creates or rotates:

| Account | Role |
|---|---|
| `qa.admin` | ADMIN |
| `qa.manager` | LEGAL_MANAGER |
| `qa.staff` | LEGAL_STAFF |
| `qa.viewer` | `QA_READ_ONLY` (view cases, courts, proceedings and judgments) |

All of them have `@example.invalid` emails. Before it releases anything, the script:
- completes each forced first password change;
- checks that every account's effective permissions match its role;
- checks the administration boundary: `GET /api/v1/users` returns 200 or 403 as the role requires.

It never changes the administrator's own account. If that account still needs its first password change, the script
stops with exit 3 and changes nothing.

**Privilege boundary.** Each command runs under one identity and holds only what that identity needs:

| Command | Runs as | Reads | Holds |
|---|---|---|---|
| `provision` | the operator who holds the administrator password (`devops` on the host) | the administrator password | the QA passwords only in memory; writes no file |
| `receive` | the QA execution identity | the bundle from the pipe | never sees the administrator password |

**How the credentials are kept out of every log:**
- `provision` writes the bundle only when stdout is a pipe or a named pipe. A terminal, a file or a CI log is refused
  before anything is changed.
- Passwords never appear in arguments, stderr or tracebacks. An unexpected error prints only its type.
- Passwords are sent only over https (plain http only to loopback, for the tests).
- `receive` writes the files atomically, removes its temporary files on failure, and prints only the variable names and
  paths.

On the host, the QA identity prepares a named pipe that only it and the `users` group (`devops`, `aiagent`) can open,
and waits on it:

```sh
mkfifo -m 0620 /tmp/lawdesk-qa/handoff.fifo && chgrp users /tmp/lawdesk-qa/handoff.fifo
python3 -I qa_accounts.py receive --dir /srv/ai-workspaces/secrets/lawdesk-qa < /tmp/lawdesk-qa/handoff.fifo
```

The operator then runs, as `devops`:

```sh
python3 -I qa_accounts.py provision --base-url https://lawdesk.167-86-90-174.sslip.io \
    --admin-password-file /srv/deployments/lawdesk/secrets/admin_bootstrap_password.txt > /tmp/lawdesk-qa/handoff.fifo
```

Leave out `--admin-password-file` once the administrator has changed the bootstrap password. The script then prompts
on the terminal without echoing.

An operator with sudo can instead pipe the two commands directly:
`sudo -u devops … provision … | sudo -u aiagent … receive …`.

`receive` writes these files, each `{"username","password"}` with mode 0600, in a 0700 directory:

| File | Variable |
|---|---|
| `admin.json` | `LAWDESK_QA_CREDENTIAL_FILE` |
| `manager.json` | `LAWDESK_QA_MANAGER_CREDENTIAL_FILE` |
| `staff.json` | `LAWDESK_QA_STAFF_CREDENTIAL_FILE` |
| `viewer.json` | `LAWDESK_QA_VIEWER_CREDENTIAL_FILE` |

- `qa_accounts.py verify --base-url … --dir …` re-checks the accounts as the QA identity and prints only outcomes.
- Rerunning `provision` rotates every QA password.
- To withdraw an account, disable it in Administration → Users.
