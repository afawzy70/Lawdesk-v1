# LD-066 — case registration fields and former parties

Owner decision (2026-11-30): case registration keeps the fields of the new functional brief; other registration fields are
no longer entered. The financial impact stays.

## What changed
- Registration and edit screens no longer ask for: chamber (free text), date received, referring unit, referred by, facts
  summary, claimed amount, internal notes, party telephone. Lawyers and agents are no longer added.
- Nothing is dropped from the database. Recorded values stay visible and an edit sends them back unchanged.
- The claim filing date is typed once and is also the case's opening date.
- The intake no longer limits the number of parties to 50.
- A party removed from a case keeps a record (V966, append-only), shown as "former parties".

## Checks
Backend `mvnw clean verify`: 1496 tests, 0 failures, 6 skipped. Frontend: 1003 tests, branch coverage 90.06%, typecheck,
lint and build. Repository tool tests: 186.

## Limits
- No browser journey on a running stack for this change.
- A party that has a lawyer recorded, or is a litigant of a post-judgment record, still cannot be removed.
- Parties removed before V966 appear only in the case timeline.
- Rolling back to the previous release keeps the new table; removals made by that release are not recorded in it.
