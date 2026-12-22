# LD-070 — judgments need a result for every request; memos are filed with proof

Owner decisions (2026-12-01): a case with no registered requests may still have a judgment (with a warning on screen);
editing a judgment recorded before is not forced to add results; defence positions stay optional; filing (مودعة)
applies to memos and pleadings, letters stay "sent".

## Behaviour
- **New judgment.** `POST /proceedings/{id}/judgment` takes `claimResults` and stores them with the judgment in one
  transaction. A request without a result for every request the judgment could decide is refused with 422
  `JUDGMENT_CLAIM_RESULTS_MISSING`, and nothing is stored. A request counts unless it was submitted after the judgment
  date, or raised in a stage outside the judged proceeding and the ones it came from. The twelve existing results already
  include "not decided" and "deferred".
- **Recorded judgments** keep what they have; `PUT /judgments/{id}` is unchanged and `PUT .../claim-results` still works.
- **Attendance and service.** `GET/POST /judgments/{id}/attendance`: per litigant (each party of the case, and the authority
  when no party stands for it): present/absent, service date, the event said to start the appeal period (judgment date,
  service, other with a note) and a supporting document. Every save adds a row (`judgment_attendance`, append-only); the
  latest row is current. A party that left the case stays on the record. Nothing is calculated from these facts.
- **Memos.** New status FILED. `POST /legal-documents/{id}/record-filed` from APPROVED or SENT, only for a statement of
  claim, a defence memo or an appeal pleading (by category code), with the filing day (not in the future) and a document
  of the case that proves it (not the memo's own copy). `legal_document_filing` is append-only. Archive also accepts FILED.
  Records already SENT are not converted.
- **Due date and links.** A memo may carry a due date, a hearing, requests and defences of the same case
  (`legal_document_plan`, `legal_document_claim`, `legal_document_defense`); each save of a draft states them again.
- **Alert.** `memo_alert_setting.lead_days` (set by the administrator or the legal affairs manager; empty by default, so
  nobody is told until it is set). The follow-up run notifies the memo's member (else the case's specialist) once per due
  date, while a memo or pleading is not filed, or another document not sent. New notification type `MEMO_DUE`.

## Data and gates
- V970: six new empty tables; one check constraint on `legal_document.status` widened to allow FILED. No existing row
  changes; `deploy/preflight/expected-data-changes.txt` stays empty.
- Added to the upgrade new-empty-table list in `ci.yml` and `test_ci_workflow.py`, `DatabaseOwnershipTransferTest`,
  `tools/contracts.py` (range to LD-070), the access test seed, and the test cleanups.

## Limits
- The filing categories are the three codes named above; a category an administrator adds later is not filable.
- A filing cannot be withdrawn once recorded (a wrong one needs a correction path that does not exist yet).
- The document-usage view does not list filing proofs or attendance documents.
- The alert setting is shown in the memo section of a case, not on a separate settings page.
- Not tried in a browser against a running installation.
