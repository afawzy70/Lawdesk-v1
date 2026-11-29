# R6 M1 slice 1 — draft PR #122, head d487eaf (base develop c46311a): independent QA review
Verdict: **ACCEPT WITH CONDITIONS for continued development of the draft; NOT a PASS, NOT approval to merge or deploy.** CI had not run (draft).
No source-document text is reproduced here; the paragraph references used by the PR (e.g. "§5") were NOT checked against the owner's
document by this review (NOT_VERIFIED) and need the owner's/CITRA Legal Affairs' confirmation. The owner's M1 authorization is the
developer session's relay only (NOT_VERIFIED by QA).

## Executed (VERIFIED_EXECUTION)
1. Maven, PR head, embedded PostgreSQL 18.6: PostJudgmentApiTest (9), GuardedTableCatalogTest, DatabaseOwnershipTransferTest,
   CaseBoundEndpointsAccessTest, JudgmentApiTest, JudgmentDetailsApiTest, JudgmentReportApiTest and others: 63 run, 0 failed.
2. Real migrations V1..V901 + V960 (71 files) on isolated PG 18.6 as `lawdesk_owner`; AND the UAT order (everything through V960,
   V901 applied afterwards = out-of-order): both apply. The privilege audit.sql passes after V901 (new tables owned by the owner;
   the runtime role has row access only, no TRUNCATE/REFERENCES/TRIGGER; history sequence usable).
3. 40 direct attacks as the runtime role (`outputs/m1s1-v901-attacks.txt`): shape, keys and checks hold — second authority row,
   cross-case party, wrong case_id, status/decision/legal-basis values outside the allowed list, second live draft, void without a
   reason all refused; history UPDATE/DELETE refused; DELETE of record/litigant/draft refused (also via DELETE..USING);
   TRUNCATE refused; trigger/replica-role/DDL bypasses refused. **Freeze trigger:** date, outcome, final, proceeding_id, id and
   DELETE of a judgment with a record are refused for the runtime role (LD001); a non-null appeal-deadline pointer change is refused;
   summary/status/notified_on stay editable; a judgment without a record behaves as before.

## Findings
- **PR122-QA-1 (P2 for the M1 gate; label, owner/legal decision)**: the panel shows "Appeal period open" / "ميعاد الطعن قائم" for
  EVERY registered judgment — hard-coded in `PostJudgmentPanel.tsx` (not read from the record), directly under the notice that no
  period is calculated and no legal setting is approved. A judgment dated long ago still reads "open". That is a legal-status
  statement the system cannot back. Ask CITRA Legal Affairs for the exact wording, or show a neutral/unassessed label until the
  approved settings exist. The stored `judicial_status='DEADLINE_RUNNING'` default needs the same decision.
- **PR122-QA-2 (P3)**: the database does not enforce "start not before the judgment date" or the basis rule (service only): a
  runtime write can store any date (e.g. 1900-01-01). Acceptable only while the service is the sole writer; record it for M2.
- **PR122-QA-3 (P3)**: the freeze trigger has NO owner exception (documented deviation 3), so a future migration or data fix on a
  recorded judgment fails with LD001 for the owner too. Keep it, but state the correction-writer plan before any such fix is needed.
- **PR122-QA-4 (P3, known)**: rollback to the previous release: its old editors raise a server error on frozen fields of a recorded
  judgment (nothing changes). Make sure the owner accepts this before the first deployment, as the M1-pre downtime was accepted.
- **PR122-QA-5 (P4)**: two parallel statuses on one judgment (`judgment_status` ISSUED/NOTIFIED/CHALLENGED/OTHER, editable, and the
  new procedural status). Not contradictory in data; confirm the UI does not let users read them as one.
- **PR122-QA-6 (P4)**: not covered by the PR's tests: archived case (CASE_READ_ONLY), concurrent register/addLitigant against a
  party unlink (the database foreign keys hold, the loser may get a 500), a user without JUDGMENT_MANAGE on a restricted case.
- **PR122-QA-7 (P4)**: PERIOD/legal effect check: no end date, duration, finality or next stage is computed or writable (checks
  allow one value each: UNDECIDED, DEADLINE_RUNNING, UNAPPROVED). Confirmed in the schema and the attacks. The one legal-looking
  output is QA-1.
- Carried: M1PRE-QA-001 (blocks M2) and 002-006, PR119/121 items.

## What the gate expectations show
GuardedTableCatalogTest now lists `judgment BEFORE post_judgment_guard`; the CI upgrade check names exactly the four new empty tables
beside the three V960 tables. This is an explicit allow-list: a fifth unexpected table still fails. V901's four new indexes on
existing tables are additive and cheap.

## Not verified
CI, browser behaviour (frontend not run), Arabic RTL rendering, the source paragraph references, real UAT data, deployment.

---
## Re-check of head f93dd95 (fix of PR122-QA-1 and part of QA-5)
VERIFIED_EXECUTION (isolated PG 18.6 + Maven): V901 as changed applies (in order and in UAT order); `judicial_status` is nullable and the
runtime role can store only null ('DEADLINE_RUNNING' and 'FINAL' refused, 23514; 0 non-null rows); all 37 attack results identical to
d487eaf (`outputs/m1s1-v901-attacks-f93dd95.txt`); Maven PostJudgmentApiTest (10, incl. the new archived-case test),
GuardedTableCatalogTest, DatabaseOwnershipTransferTest, CaseBoundEndpointsAccessTest: 20 run, 0 failed. VERIFIED_SOURCE: the panel
shows "Not determined" / "غير محدد" (no stored value is read); the old "period open" strings are gone.
- **PR122-QA-1 CLOSED.** The frontend test and the browser were NOT run by QA (Arabic wording is a source read only).
- PR122-QA-5: archived-case test added (closed); concurrency and restricted-case-without-manage tests still open.
- PR122-QA-2, 3, 4, 6 and the carried M1PRE items remain open as the developer stated. Verdict unchanged: accept with conditions for
  development; no PASS, no approval to merge or deploy.
