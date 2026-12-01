# LD-067 — case team: further members, assignment history, handover

Owner decisions (2026-11-30): an assistant works on the case but does not change its record, status or parties; open work
moves only when the supervisor chooses it.

## What changed
- Further members of a case: principal (works like the specialist member) or assistant.
- Assistant: sees the case, works on its hearings (not handing them to someone else through reassignment), adds
  documents and new versions, creates tasks for themselves. Everything else is refused.
- `case_assignment` (V967): every assignment with start and end. A database trigger mirrors the specialist and alternate
  members. Rows are never deleted and are closed once. Nothing is backfilled.
- `case_visible` / `case_changeable` redefined to include further members.
- Supervisor screen: add, end, and hand over chosen open tasks and scheduled hearings.

## Reviewed changes to gates
- A new trigger on `legal_case` (`legal_case_assignment_mirror`) was added to `GuardedTableCatalogTest`: it writes only
  `case_assignment`.

## Checks
Backend `mvnw clean verify`: 1500 tests, 0 failures, 6 skipped. Frontend: 1013 tests, branch coverage 90.23%, typecheck,
lint and build. Repository tool tests: 186.

## Limits
- Handover covers tasks and hearings, not legal deadlines.
- Further members do not receive the reminders addressed to the specialist and alternate, and see in "my calendar" only
  what names them.
- An assistant who creates or edits a hearing can still name its responsible member.
- A member whose assignment ended keeps sight of the case while an unfinished task names them (earlier rule).
- No browser journey on a running stack.
