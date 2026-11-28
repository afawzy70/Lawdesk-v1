# M1-pre independent QA review — PR #118 (draft)

Reviewer: independent QA lead (not the development session). Date: 2026-11-28.
Target: PR #118 head `eb60d463147dea0666330841a270901c947ce426` (code = `11954b7`, later commit documents only), base `develop` `92822792dbb31c0246380d1ba3046bbd6b51d341`.
Also read: branch `chore/LD-050-uat-preflight` `ef83d5974b62bddef81acc0eaaddd699e7a12729` (not part of the PR).
Evidence classes: VERIFIED_EXECUTION / VERIFIED_SOURCE / INFERRED / NOT_VERIFIED. No UAT, no Docker, no merge, no deploy, no developer file modified.

## Verdicts
| Item | Verdict |
|---|---|
| M1-pre code and SQL/scripts (isolated PG 18.6, synthetic data) | **ACCEPT WITH CONDITIONS** — no P0/P1 found |
| Approval to merge / deploy | **NOT GIVEN by QA.** Gates 6 and 7 and real-Docker deploy behaviour are open (below); the owner decides, QA does not |
| `QA-VERDICT: PASS` line for the PR | **Not issued.** Would cover only the code-level criteria 1, 3, 4, 5, 8 on isolated PG 18.6; it would NOT cover 2 (partial), 6, 7, 9 (partial), or anything on the real staging host |
| M1 | NOT READY (needs M1-pre deployed and verified first, plus 018 before any completion path) |
| `uat_preflight.py` | No data-safety defect found by source review; **not executed** (no Docker). Cautions M1PRE-QA-006, 007 |

## What I executed (all on my own PG 18.6 clusters and jars built from the two SHAs)
* Real migrations V100..V845 as `lawdesk_app` (92 tables) → real `roles.sql`, `ownership.sql`, V900 as owner, `ownership.sql`, `audit.sql`: pass. Transfer is one transaction (VERIFIED_EXECUTION, `scripts/legacy.py`, `transfer.py`).
* Real `java -jar app.jar migrate` as `lawdesk_owner` on a fresh DB: 70 migrations validated and applied. A migration numbered 846 added afterwards still applies (application.yaml `out-of-order: true`): my suspicion that V900 blocks lower numbers is **refuted**.
* Author's `compat_drill.py` with real jars (previous built from 92822792, current from eb60d46): **62/62 reproduced** (`outputs/author-compat-drill-replay.txt`). Note: a first run failed only because my psql lacked libpq; not a product issue.
* Author's four DB test classes via `mvnw -o test`: 15/15 pass (`DatabaseOwnershipTransferTest` 4, `GuardedTableCatalogTest` 3, `RuntimeRolePrivilegeTest` 5, `RestrictedRoleApplicationTest` 3). `deploy/tests` 170 OK, `tools/tests` 182 OK (these use a fake docker: they prove script logic, not Docker behaviour).
* My own 70 attacks as `lawdesk_app` (`outputs/runtime-attacks.txt`): create/alter/drop/truncate, trigger disable/drop, replace guard function, change function owner, SET ROLE owner/dml/postgres, session_replication_role, role attribute/membership changes, default privileges, history-table writes, DROP/REASSIGN OWNED, ALTER DATABASE, extensions, COPY PROGRAM, lo_import, publications, event triggers, VACUUM/CLUSTER/REINDEX/LOCK, RLS/policy/rule, pg_terminate_backend, ALTER SYSTEM. **No DDL, trigger control, owner role or history write was gained.** 12 statements returned OK; each analysed: grants/default-privilege statements are no-ops (the role holds no grant option; privileges unchanged, audit unchanged), `DROP OWNED BY lawdesk_dml` did not remove dml's 369 grants, `VACUUM/ANALYZE` on an accessible table, reading the history table (intended), and role-own stored settings (finding M1PRE-QA-002).
* V900 counter guard (`outputs/counter-guard.txt`): +1 allowed; +2, rewind, year change, delete, jump insert, ON CONFLICT reset, MERGE and TRUNCATE refused; the application's real upsert (`CaseRepository.nextReferenceNumber`) works; owner may repair. Matches the documented residual (step-by-step advance and `insert (new year, 1)` remain possible).
* `ownership.sql` re-run keeps a right withdrawn later (`outputs/rerun-and-old-dump.txt`). Operator login (`op_qa`) can connect but cannot read data, create temp tables or SET ROLE.

## Criteria (my M1-PRE-HANDOFF.md)
| # | Result | Evidence |
|---|---|---|
| 1 catalog audit | **MET with P3 gaps** | audit caught 22 of 34 deliberate drifts, did not catch 11 (5 of them are low-relevance such as language/FDW/tablespace usage), 1 case not executable (`audit-drift.txt`); real misses are M1PRE-QA-003..005 |
| 2 runtime attacks 42501, audit fails deploy, restore re-audits | **PARTIAL** (as the author says) | attacks VERIFIED_EXECUTION; deploy failure on audit VERIFIED only with fake docker; restore audit is manual |
| 3 no owner secret in backend | **MET (source)** | compose backend mounts `db_app_password` and `admin_bootstrap_password` only; owner secret only in `migrate` and `db`. CI step not re-run by me |
| 4 FK catalog + trigger order | **MET** | 15/15 tests re-run |
| 5 previous-release jar on split schema | **MET (synthetic data)** | drill 62/62 reproduced; documented limit (old release needing its own DDL cannot start) accepted as a limit, owner must accept it |
| 6 real-data copy, PG matrix, rollback drill | **OPEN** | synthetic only, PG 18.6 only; the preflight is the instrument and has not run |
| 7 read-only UAT ownership inspection | **OPEN** | needs an operator with Docker; `inspect-ownership.sql` reviewed and is read-only |
| 8 nothing R6, gates off, no frontend change | **MET** | diff: V900 only new migration, no R6 object, no frontend file |
| 9 independent QA + 021 items | **PARTIAL** | counter item addressed; pending-bootstrap, cancel-DoS, statistics items correctly carried (objects do not exist yet) |

## New findings (none P0/P1)
| ID | Sev | Finding | Action |
|---|---|---|---|
| M1PRE-QA-001 | **P2** | Restoring an old (pre-split) dump, or anything that leaves an object owned by `lawdesk_app`, makes `ownership.sql` take the transfer branch and **re-grant full DML on ALL tables**, silently undoing any right a later milestone withdrew (R6 protected tables). Reproduced; the audit does not notice. | Before M2: re-apply the milestone's explicit revokes after every transfer (or run a grants-manifest step), and add them to the audit |
| M1PRE-QA-002 | P3 | A compromised runtime can store a per-database setting (`ALTER ROLE lawdesk_app IN DATABASE lawdesk SET search_path=public`); `roles.sql` resets only the role-wide search_path, so the audit then fails every later deployment until a superuser repairs it (outage of the pipeline, new connections get a wrong path). | `roles.sql`: `ALTER ROLE … RESET ALL` and `IN DATABASE … RESET ALL` before setting |
| M1PRE-QA-003 | P3 | Audit does not check column-level privileges (e.g. `UPDATE(version)` on `flyway_schema_history`). | use `has_any_column_privilege` / `has_column_privilege` |
| M1PRE-QA-004 | P3 | Audit does not check default privileges of the owner for future objects (a TRUNCATE default for dml would reach later tables), nor sequence grant options. | check `pg_default_acl` |
| M1PRE-QA-005 | P3 | Audit does not verify that the V900 trigger exists and is enabled (dropped/disabled passes). Matters when R6 guards arrive. | add `tgenabled='O'` check for a guarded-table list (ties to T-DB-15) |
| M1PRE-QA-006 | P3 | `timeout --foreground 600 docker compose run --rm -T migrate`: whether the container is stopped when the timeout fires is NOT_VERIFIED (no Docker). A surviving migration would hold locks. | operator to test on a disposable host, or name the container and `docker stop` on timeout |
| M1PRE-QA-007 | P3 | Preflight: SIGHUP/SIGTERM skips cleanup and leaves a container holding a copy of real data; it does not hold `deploy.lock`; load on the shared host (dump + image build + JVM) is checked only for disk; report failure detail can carry up to 200 chars of stderr. | run under tmux/nohup, freeze deploys, review the report before sharing |
| M1PRE-QA-008 | P4 | `LAWDESK_BACKUP_DIR` is optional; without it deploy.sh takes no backup. Operator must set it or rely on the preflight backup. | document in runbook |
Carried unchanged from Round 5: QA-R6-M0-017, 018, 019, 020, 021 (non-counter items).

## Not covered by this verdict (explicitly)
Real staging ownership and role settings; a restored copy of a real UAT backup; PostgreSQL versions other than 18.6; deploy.sh and compose behaviour with real Docker (incl. hung migration, container recreation downtime ~25 s on CI, secrets on the real host); CI run results (read from the author's report, not re-run); browser E2E; the running UAT SHA (author read 92822792 from the release API; not re-checked by me); `uat_preflight.py` execution; Spring code beyond the migrate job; any R6 behaviour (none exists).

## Preflight review (`uat_preflight.py`, VERIFIED_SOURCE)
Live-stack contact: `docker inspect/ps/info/version`, `psql` with the READ ONLY `inspect-ownership.sql`, one online `pg_dump` (0600 file in `backups/`), a non-blocking flock probe of `deploy.lock`. Everything else is in uniquely named containers on an `--internal` network; cleanup removes only those names; no prune; no volume or network of the project is touched; secrets for the copy are random and removed. Its final check asserts that the live image, recorded release and Flyway head did not change. Cautions: M1PRE-QA-007. The candidate it builds is the checked-out HEAD (the preflight branch, `ef83d59`), whose backend code is identical to `eb60d46` (diff touches docs, `compat_drill.py` and the new script only), but is not the SHA that will eventually be merged.

## Conditions before QA would issue a PASS for deployment
1. Preflight executed on the staging host with all checks green; report reviewed by QA.
2. `inspect-ownership.sql` output reviewed (any non-standard owner, stored setting or extra role must be explained before the transfer).
3. Owner accepts in writing the old-release-DDL limit, the ~25 s interruption and the window.
4. M1PRE-QA-001 recorded as a blocker for M2 and M1PRE-QA-002 fixed or accepted.
5. After deployment: QA post-deployment review (deployed SHA, owner of every object, audit run, smoke, rollback readiness).
