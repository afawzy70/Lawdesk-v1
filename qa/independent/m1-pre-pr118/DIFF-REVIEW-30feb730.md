# Focused pre-merge diff review: PR #118 `eb60d46` → `30feb730340f19ed1b89021e5fb9db5b3daf0762`

Scope requested by the development session: `deploy/preflight/{preflight,workflow}.py`, `deploy.sh` (preflight, migrate, verify_running, order), `rollback-drill.sh`, the evidence step in `deploy-staging.yml`, the `notify-qa` job. Not a full QA pass; the verdict of `M1PRE-REVIEW.md` (eb60d46) still applies to the unchanged code. No Docker, no UAT, nothing merged or deployed.

## Result: no blocker found (no P0/P1). The preflight itself is NOT_VERIFIED by execution.
Executed: `deploy/tests` 182 OK, `tools/tests` 185 OK (fake docker), shellcheck clean, both Python files compile. Everything else below is VERIFIED_SOURCE.

## The four questions
1. **Isolation from the live stack.** Reads only: `docker inspect/ps/info/image inspect`, `psql` with the READ ONLY `inspect-ownership.sql`, SELECT/SHOW, one online `pg_dump` (0600 file, newest 3 kept). The copy is a uniquely named database container, backend containers and migrate container on a new `--internal` network; cleanup removes only those names, in reverse order, with `rm -f -v`; the migrate container is named so a time-out can remove it (the real `migrate()` in deploy.sh still cannot, M1PRE-QA-006). `remove_leftovers()` filters on the prefix `lawdesk-rehearsal-`, which cannot match `lawdesk-staging-*`. CI runs on a separate rootless daemon (CI-RUNNER.md), so the CI rehearsal cannot meet the host's. Final check asserts the live image and Flyway head are unchanged.
2. **Failure and interruption.** All exceptions, including SIGTERM/SIGHUP/SIGINT (`BaseException`), are caught, cleanup runs with signals ignored, exit code 1. SIGKILL after 1200+120 s skips cleanup; the next run removes leftovers first (work directory with secrets, 0700, remains until then). The gate ignores HUP/PIPE, so a CI disconnect or the 30-minute job limit does not interrupt a deployment half-way.
3. **A failure really stops the deployment.** `if ! preflight; then ... exit 1` precedes the backup and every change; `timeout` exit 124/137 and a missing `preflight.py` both refuse. The gate runs the new release's own deploy.sh with `LAWDESK_BACKUP_DIR` set and `LAWDESK_PREFLIGHT` unset, so the rehearsal runs on the first upgrade. **Fail-open cases (P3):** preflight is skipped silently when `LAWDESK_BACKUP_DIR` or the current release is empty (the gate always sets the first; empty current = first deploy) and when `LAWDESK_PREFLIGHT=off`; this env var can only come from the process that starts deploy.sh (not from the SSH client). `verify_running` fails closed (two or no images → refuse).
4. **Deploy user with Docker access.** Nothing new is required beyond what deploy.sh already uses (docker/compose as the deploy user, root-equivalent as before). Rehearsal containers run the candidate image on a copy of real data without the compose hardening (`cap_drop`, `no-new-privileges`, `pids_limit`) — P3.

## Public log
Everything the gate prints reaches the public job log and the step summary (already so before). New: the evidence block prints verdicts, check names (no data), server version, table count, timings, backup file name + sha256, and the host path of the report. `migrate()` now keeps Flyway output on the host and prints only `Successfully…/Migrating schema…` lines; failure details of the rehearsal go to the host report (`echo_detail=False`). Not filtered: psql output of `run_sql` (the audit's failure message names roles/objects; no row data) and docker/compose output. No secret or row value reaches the log by my reading. `notify-qa` posts the commit, run URL and the staging URL to the merged PR (the URL is already public as the environment URL); it states it is not a QA verdict; it takes `.[0]` of the commit's pulls.

## Findings on this diff (all P3 unless stated)
| ID | Finding | Action |
|---|---|---|
| D-1 | Preflight skipped silently when backup dir or `LAWDESK_PREFLIGHT=off` | refuse unless `off` is set explicitly and log it loudly (already logged) |
| D-2 | Before/after digest runs after the running release started on the copy; its start-up or scheduled jobs could change rows → false FAIL that blocks a deployment (fail-closed) | take `before` after the serving backend is ready, or exclude job tables; observe on first run |
| D-3 | Evidence publishes host path and backup name/hash | drop the path; keep the hash only if wanted |
| D-4 | Rehearsal containers lack compose hardening | add `--cap-drop ALL --security-opt no-new-privileges --pids-limit` |
| D-5 | No memory check; host (23 GiB) is shared with another product | add a free-memory check |
| D-6 (P4) | `notify-qa` comment could be misread as clearance | already worded as not a verdict; keep |

## What this does not establish
The preflight has never run on the real staging host or real data; its first execution is the deployment itself (fail-closed). `LAWDESK_DEVELOP_POLICY=uat` and the owner's "deploy first" instruction are recorded by the development session (`OWNER-AUTHORIZATION.md`) and are not verified by QA. After the deployment QA still needs: deployed SHA, the evidence block, the audit result and ownership of every object on the real database, and a rollback-readiness check. M1PRE-QA-001 still blocks M2.
