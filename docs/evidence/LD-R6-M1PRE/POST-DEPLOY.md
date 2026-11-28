# M1-pre — staging release and handoff for independent QA

Not a QA verdict. The developer session accepts nothing on QA's behalf. Public repository: no record counts or record data here.

| | |
|---|---|
| Deployed release | `fa1e912d4b59e7f912fb672946efbff3adcd6e14` (merge of PR #118, head `30feb730`; tree identical to that head) |
| Previous release | `92822792dbb31c0246380d1ba3046bbd6b51d341` |
| URL | https://lawdesk.167-86-90-174.sslip.io |
| Run | https://github.com/afawzy70/Lawdesk-v1/actions/runs/46189159533 (all gates, develop guard, deploy, QA notice: success) |
| Live SHA | `GET /api/v1/release` with a QA account answers `fa1e912d…`; the host verified the running image's revision label |
| Merged | 2026-11-28 20:58 UTC by the developer session under `OWNER-AUTHORIZATION.md` |

## Preflight on the real database, before anything changed
```
-----BEGIN LAWDESK EVIDENCE-----
preflight release=fa1e912d4b59e7f912fb672946efbff3adcd6e14 running=92822792dbb31c0246380d1ba3046bbd6b51d341 result=PASS passed=29 failed=0
server_version=18.6
tables=91
transfer_seconds=1.49
rehearsal_seconds=649
split_before=False
split_after=True
backup=20261128T211135Z-92822792dbb31c0246380d1ba3046bbd6b51d341.preflight.pgdump sha256=12fada8e32956879c891d71112c495a8259956e97736ede6ab7199c8e1152c52
PASS the candidate image carries the released commit
PASS the running backend is the recorded release
PASS no migration job of this project is running
PASS enough free disk (five times the database and 3 GB)
PASS backup of the running database taken
PASS the backup restores completely into the isolated database 'lawdesk'
PASS runningRelease: backend becomes ready on the restored data
PASS ownership transfer and migration job succeed on the copy
PASS privilege audit passes on the copy
PASS no existing table, row or column value changed unexpectedly
PASS no unvalidated constraint and no invalid index
PASS candidate: backend becomes ready on the restored data
PASS candidate: rehearsal_admin signs in
PASS candidate: drill.staff7001 changes the temporary password
PASS candidate: drill.staff7001 signs in
PASS candidate: 28 API calls of the existing product succeed
PASS candidate: every earlier case is still listed
PASS candidate: no permission error in the backend log
PASS rollbackRelease: backend becomes ready on the restored data
PASS rollbackRelease: rehearsal_admin signs in
PASS rollbackRelease: drill.staff7002 changes the temporary password
PASS rollbackRelease: drill.staff7002 signs in
PASS rollbackRelease: 28 API calls of the existing product succeed
PASS rollbackRelease: every earlier case is still listed
PASS rollbackRelease: no permission error in the backend log
PASS the backup restores completely into the isolated database 'lawdesk_restored'
PASS a backup of the migrated database restores and passes the audit
PASS that restore is identical
PASS the running installation was not changed
-----END LAWDESK EVIDENCE-----
```

## Migration and privilege audit on the live database
```
2026-11-28T21:22:27Z backed up database to backups/20261128T212223Z-92822792dbb31c0246380d1ba3046bbd6b51d341.dump
Successfully validated 69 migrations (execution time 00:00.808s)
Successfully applied 1 migration to schema \
NOTICE:  privilege audit passed
2026-11-28T21:24:45Z verified the running backend: revision fa1e912d4b59e7f912fb672946efbff3adcd6e14
2026-11-28T21:24:47Z deployed fa1e912d4b59e7f912fb672946efbff3adcd6e14
```
The "privilege audit passed" above ran on the live database after its migration, so by `audit.sql` (whose gaps QA listed as 003-005): every object in schema `lawdesk` is owned by `lawdesk_owner`, runtime roles hold no DDL, ownership, power attribute, history write or stored setting beyond `search_path`. **A listing of owners on the real database is not published** (QA asked for it): it needs an operator; the pre-transfer inspection is in the host report `state/preflight/20261128T212223Z-fa1e912d….json`.

## Availability — longer than predicted
From the log: `db` recreated 21:22:29, healthy 21:22:40; old backend replaced 21:23:08; web healthy 21:24:44. **About 1.5–2 minutes of unavailability**, not the ~25 s measured on CI. The rehearsal itself took 649 s of its 1200 s limit (slow backend starts and data comparison on the shared host): **a growing database could make a future deployment time out and be refused.**

## Checks on staging after the release (developer's, not QA)
* Existing data through the API before and after (cases, users, courts, deadlines, documents, tasks, hearings, role permissions): nothing missing, no record version changed.
* Smoke with test records: 35 passed, 1 failed. Passed: sign-in/out, permissions (staff, read-only), case create and update, consecutive reference numbers, search, proceeding, hearing, deadline, document upload/download/withdrawal, reports and export, reminder and follow-up runs.
* The failure: no audit event for a case created by `POST /api/v1/cases`. `CaseService.create` records none and is unchanged by this release (pre-existing); sign-in, denial, export and document events were recorded. For QA to rate.
* Public probes of LawDesk, Matbakhy and Floorplan answer as before the release.
* Test records left in place (nothing deleted): two cases whose titles end in "(TEST)" with one proceeding, hearing, deadline and a withdrawn document.

## Changed by this release
`git diff --stat 92822792 fa1e912d`: deployment scripts and SQL, `deploy/preflight/`, CI and deploy workflows, tests, documents; backend: `MigrateOnly`, the `migrate` entry point; one migration, `V900__LD-050_case_reference_counter_guard.sql`.

## Known and deferred
* QA reviewed `eb60d46` (accept with conditions) and the pipeline diff `30feb730` (no blocker); no `QA-VERDICT: PASS`. Conditions 1 and 2 (review of preflight and inspection before deploying) were not met as pre-deploy gates, by the owner's order.
* M1PRE-QA-001 blocks M2; 002–006 and pipeline notes D-1…D-5 open. QA-R6-M0-017…020 and the rest of 021 carried.
* The stored password of the `qa.admin` account is rejected (4 attempts by the developer, then stopped; lockout is 5). Admin-only functions were not smoke-tested.
* Rollback: `lawdesk-deploy-gate rollback` returns to `92822792`, which was exercised on the migrated copy of this database during the preflight. Never restore a backup over newer writes without the owner.
* Destructive tests only on an isolated restored copy.

## After QA's post-deployment review (`f91f556`: accept with conditions, partial; no P0/P1)
* Interruption, stated precisely: from recreating `db` (21:22:29) to a healthy web container (21:24:44) is **2 min 15 s**; the owner had been told about 25 s. The rehearsal took **649 s of its 1200 s limit** (M1PRE-QA-010, 011). Reported to the owner.
* Open conditions: (1) a read-only owner listing of the real database: `owner-listing.sql` in this folder, run by an operator; (2) a read-only login for QA, given by the owner; (4) keep the backup `20261128T212223Z-92822792….dump` until the owner closes M1-pre (note: deploy.sh keeps only the newest ten `*.dump` files).
