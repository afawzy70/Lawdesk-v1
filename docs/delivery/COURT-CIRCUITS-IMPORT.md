# LD-060 — Kuwait courts and judicial circuits 2026–2027: model, reconciliation plan, import runbook

Status: draft PR, not merged, not deployed. The dataset is a **supplied dataset** from the owner (workbook
`حصر المحاكم والدوائر في الكويت 2026-2027.xlsx`); LawDesk does not claim it is verified official court information.
The workbook and its CSV are **not committed** (the repository is public, one note names a judge). They are kept at
`/srv/ai-workspaces/lawdesk/courts-dataset/` (directory 0700, files 0600) with a `SHA256SUMS` file.

## 1. What the existing model supports (inspected on develop `fa1e912`)

| Area | Found | Consequence |
|---|---|---|
| `court` (V300) | code, name_ar/en, `level` (FIRST_INSTANCE/APPEAL/CASSATION/…), governorate, active; deactivated, never deleted; `COURT_VIEW`/`COURT_MANAGE` | A court is a body of a level. It cannot carry 853 circuits as 853 courts. |
| Circuits | **No circuit entity.** Only free text: `legal_case.chamber` (V601), `proceeding.chamber` (V603), `hearing.chamber` (V660) | A new table is needed. Free-text chambers stay untouched. |
| `proceeding` (V301) | `court_id` FK, stage must match court level (`COURT_LEVEL_MISMATCH`) | The circuit hangs off the proceeding, in a separate link table. |
| Case registration | `POST /api/v1/cases/intake` records the first-instance proceeding with `firstInstance.courtId` | Optional `firstInstance.circuitId` added. |
| Audit | `AuditLog.recordWithChange` (reason ≤ 64 chars) | Used for every dry run and apply. |
| Court admin screen | `/courts` create/edit courts | Unchanged. Circuits are read-only in the UI; only the import changes them. |

## 2. Design

* **Three courts, 853 circuits.** One worksheet = one court: `الكلية وجزئياتها` → FIRST_INSTANCE (`KW-FIRST`, 710 circuits),
  `الاستئناف` → APPEAL (`KW-APPEAL`, 124), `التمييز` → CASSATION (`KW-CASSATION`, 19).
* **Migration V960** (additive only; no existing table changes): `court_circuit`, `court_circuit_import_run`,
  `proceeding_circuit` (+ a trigger that refuses a circuit of another court than the proceeding's).
  *Number choice:* the highest Flyway version on any remote branch is V900 (M1-pre) and R6 plans V900–V949 and R5 uses
  V860–V881, so V960 is outside every planned range. `out-of-order` is enabled, so it can merge before or after either.
* **Natural key** = `source year | worksheet | type | number | location | name`, all as written. Two circuits that
  only share a number never merge (111 type+number groups repeat in the workbook; 0 keys collide).
* **Preserved as written:** type, number, Arabic name (typos such as «الأولي» are kept), location text, venue/hall, sitting
  days and times (text), bench formation, member count, notes, source year, worksheet and original row number.
  A governorate is stored only when the location is one of the six named governorates; «عامة (دون محافظة في الكشف)» stays
  as location text and the governorate stays unknown. Empty cells are `NULL`.
* **Arabic search** runs on a normalised copy (alef forms, ya/alef-maqsura, ta-marbuta, diacritics, tatweel, Arabic digits);
  the stored wording is never changed.

## 3. Reconciliation rules

For each worksheet the importer resolves its court:

1. explicit `mapping` (worksheet → existing court id; must exist and have the same level) → **MATCH**;
2. exactly one existing court of the same level and the same normalised Arabic name → **MATCH** (the court is not changed);
3. several such courts → **CONFLICT** (`COURT_AMBIGUOUS`), no circuit of that worksheet is written;
4. no match but the code (`KW-…`) is used by another court → **CONFLICT** (`CODE_IN_USE`);
5. otherwise → **CREATE** (applied only on apply).

For each circuit: new key → **INSERT**; key exists and equals → **UNCHANGED**; source changed and the stored row is as
imported → **UPDATE**; the stored row was edited outside the import (its recomputed hash differs from the stored import hash)
or belongs to another court → **CONFLICT** (reported, never overwritten); invalid or duplicate-in-file row → **REJECTED**.
Nothing is deleted or truncated; circuits missing from a later file are left alone.

Validation per row: known worksheet, source row ≥ 1, type, number ≥ 1, name, member count 1–99 when present, lengths.
`apply` is refused (`422`) unless it names a dry run of the **same file hash, year and mapping**, there are no rejected
rows (`IMPORT_HAS_REJECTED_ROWS`), and the plan still equals the dry run (otherwise `409`, run the dry run again).
Applies are serialised with an advisory lock and written in one transaction.

## 4. Procedure (operator, UAT first)

```
# on the host, privately (needs openpyxl; produces the CSV, prints counts and sha256)
python3 tools/courts/xlsx_to_csv.py kuwait-courts-circuits-2026-2027.xlsx kuwait-courts-circuits-2026-2027.csv
# 1. dry run: nothing is written to courts or circuits
POST /api/v1/court-circuit-imports   multipart: file=<csv>, sourceYear=2026-2027, dryRun=true
# 2. read the report (courts created/matched/conflicted, circuits inserted/updated/unchanged/conflicted/rejected)
# 3. apply the same file with the id of that dry run
POST /api/v1/court-circuit-imports   multipart: file=<csv>, sourceYear=2026-2027, dryRun=false, dryRunId=<id>
GET  /api/v1/court-circuit-imports/<id>         # the stored report; audit event COURT_CIRCUIT_IMPORT
```
Requires `COURT_MANAGE`. Expected on an empty UAT: 853 rows, 853 inserted, 3 courts created; a second apply: 853 unchanged.

## 5. Rollback and recovery

* Application rollback: redeploy the previous jar. V960's tables stay, unused; the previous release's court/proceeding SQL
  works with circuits present (`CircuitMigrationTest`).
* A wrong import is corrected by a corrected file (updates) or, for a mistaken first load on an environment with no proceedings
  using circuits, by a reviewed one-off SQL run by the operator after a backup. LawDesk never drops or truncates these tables.
* Database restore follows `docs/operations` (last resort).

## 6. Coordination

* No R6/M1-pre file is touched. The only shared files: `Permission` (not changed), `IntakeRequest`/`IntakeService`
  (one optional field), `ProceedingService`/`ProceedingRequests` (optional circuit). R5 (#114, unaccepted) also edits intake
  and proceeding forms; expect a mechanical rebase conflict, resolved after R5 is decided.
* Not merged and not deployed from this PR until Codex agrees the window with the M1-pre / R6 owners, because a merge to
  `develop` auto-deploys to UAT.
