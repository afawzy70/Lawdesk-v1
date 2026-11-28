# M1-pre post-deployment review — release `fa1e912d4b59e7f912fb672946efbff3adcd6e14`

Reviewer: independent QA. Date: 2026-11-28. Read-only: public unauthenticated probes, GitHub run and log, git objects, the developer's evidence report (`docs/LD-050-m1pre-release-evidence` `2aa1b1c`). I had no QA credentials and did not log in; nothing was written to staging; no destructive test was run.

## Verdict
**M1-pre deployment: ACCEPT WITH CONDITIONS (post-deployment, partial).** No P0/P1. The release on staging is the intended one, the real-data rehearsal and the live audit passed, and rollback readiness is evidenced. Two items I asked for are still missing (below), so this is not a full acceptance. No `QA-VERDICT: PASS` line is issued (the PR is already merged). **M1 NOT READY.** M2 stays blocked by M1PRE-QA-001.

## Evidence (class)
| Check | Result | Class |
|---|---|---|
| `fa1e912` is `develop` head, merge of #118, tree `a46679d8…` identical to `30feb730` (reviewed) | yes | VERIFIED_EXECUTION (git) |
| CI run 46189159533 on `fa1e912`: all gates, develop guard, deploy, notify: success | yes | VERIFIED_SOURCE (GitHub API) |
| Host verified the running image revision `fa1e912…` and recorded `current=fa1e912…` | yes | VERIFIED_SOURCE (public deploy log lines 395, 414) |
| Live SHA through authenticated `GET /api/v1/release` | not checked by me (401 without credentials) | NOT_VERIFIED |
| Public endpoint: `/healthz` 200, readiness 200, `/api/v1/cases` 401, `/actuator/env` 404, `/api/v1/release` 401 | as expected | VERIFIED_EXECUTION |
| Rehearsal on a real backup of the staging database: 29/29, split_before=False → split_after=True, no existing row or column changed, rollback release started on the migrated copy, migrated backup restores and audits | PASS | VERIFIED_SOURCE (log, same block as the report) |
| Live: backup taken 21:22:23Z before change; 69 migrations validated, 1 applied (V900); `privilege audit passed` on the live database | yes | VERIFIED_SOURCE |
| Previous release `92822792` is recorded as the rollback target; its start on the migrated schema was exercised on the copy | yes | VERIFIED_SOURCE |

## What the live audit proves (and not)
`audit.sql` passing on the live database means: schema, relations, functions and types in `lawdesk` are owned by `lawdesk_owner`; no object of the database is owned by a runtime role; runtime roles have no DDL, power attribute, history write, or stored setting other than `search_path`. It does not prove the gaps I listed (M1PRE-QA-003..005: column privileges, default privileges, trigger state). The explicit owner listing of the real database that I asked for is **still not provided**.

## Findings
| ID | Sev | Finding |
|---|---|---|
| M1PRE-QA-009 | P3 (pending requirement mapping) | Smoke: no audit event for `POST /api/v1/cases`. Pre-existing (`CaseService.create` records none; only some actions are audited). Not caused by M1-pre. Needs a mapping to the owner's source document to decide if case creation must be audited; then P2 if yes. |
| M1PRE-QA-010 | P3 | **Availability was ~2 min 15 s** (db recreated 21:22:29, web healthy 21:24:44), not the ~25 s the owner was told. The owner's acceptance in `OWNER-AUTHORIZATION.md` named ~25 s; the actual figure should be recorded to the owner. |
| M1PRE-QA-011 | P3 | **The rehearsal used 649 s of a 1200 s limit** on a small database; growth or a loaded host will make a future deployment time out and be refused (fail-closed, but deliveries stall). Raise the limit or cut the work; add a duration warning at 60%. |
| M1PRE-QA-012 | P3 | Public log shows host paths of the secrets directory and backups (`…/secrets/db_owner_password.txt`, `…/backups/…`) and the full deployment history. No secret value. Confirms D-3; remove paths from published output. |
| D-1…D-5 | P3 | Unchanged from the diff review. |
Carried: M1PRE-QA-001 (blocks M2), 002–006; QA-R6-M0-017…020, 021 rest.

## Conditions to close this review
1. An operator (or the developer with a role that can) runs a **read-only** listing on the real database: owner of every relation/function/type/sequence in `lawdesk` and `public`, database owner, `pg_roles` attributes of the five roles, stored role settings, default privileges (`pg_default_acl`), triggers on `case_reference_counter` with `tgenabled`, and `has_table_privilege` checks of `lawdesk_app` for TRUNCATE/TRIGGER/REFERENCES. Output published without data rows. This also closes M1PRE-QA-004/005 for the real database.
2. A QA login (read-only viewer is enough) to read `GET /api/v1/release`; credentials only through the owner's channel, never in the repository or in a message to me.
3. Owner informed of the ~2 min 15 s interruption and of the 649/1200 s margin.
4. Backup `20261128T212223Z-92822792….dump` kept until the owner closes M1-pre.

## Not covered
Authenticated behaviour on staging, the developer's own smoke (35/36 reported), `qa.admin` (stored password rejected; admin-only functions untested), PG versions other than 18.6, any R6 behaviour (none exists), UAT scenarios in Arabic for the owner (not started).
