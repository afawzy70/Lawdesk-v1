# LD-076 — the approved case statuses

Source: the owner-approved file of case statuses («حالات القضايا»): 7 main statuses, 36 detailed statuses, 88 transitions.
The file was checked before it was implemented: every transition names defined statuses, the transitions of the status sheet and
of the matrix are the same 88, every status can be reached from the first one, and every status can reach the archive.

## What changed

- **Status list.** The ten procedural values of LD-075 become the 36 approved ones (`LitigationStatus`). The file's codes
  (`CS-01`…`CS-36`) and the seven main statuses are kept. The list is a workflow of the department; no period or condition of
  the law is held in it.
- **Transitions.** `POST /api/v1/cases/{id}/litigation-status` moves a case only along the approved transitions. The first
  recording of a case without a status may be any status. Only an administrator (right ROLE_MANAGE) may leave the
  transitions, and only with a reason; that is recorded in the history, the timeline and the audit log.
- **What a status asks for.** The twelve statuses marked in the file need the date of the next session; the five statuses of
  waiting («بانتظار …») need the party that must act and the deadline.
- **History.** `case_status_history` (V972, empty, never changed or removed): previous and new status, date, user, next
  session, party and deadline, notes, override reason. `GET /api/v1/cases/{id}/litigation-status/history`.
- **Editing.** Editing a case no longer changes its status; the edit form shows it without a selector. The registration form
  still records the first status.
- **Screens.** The case page has «Change the case status» with only the allowed statuses and the fields the chosen status asks
  for, and the history of the status.
- **Data.** V972 renames four values already stored by the data load of LD-075 (`IN_PROGRESS`→`ACTIVE`,
  `AWAITING_NOTIFICATION`→`AWAITING_SERVICE`, `AWAITING_MEMO`→`AWAITING_BRIEF`, `STAYED`→`STAYED_PENDING`). Their meaning is
  unchanged. `legal_case` is therefore listed in `deploy/preflight/expected-data-changes.txt` for this release.

## Points where the file and the system differ (reported to the owner)

1. The lifecycle status of a case (open, active, suspended, closed, archived) is kept as it is, with its closing checks. The two
   are independent; nothing moves one when the other changes.
2. Rule 2 (result of a judgment: for the authority, against it, partly for it, inadmissible, no jurisdiction, other): the
   system has in favour, against, partial, dismissed and other. «No jurisdiction» has no value yet. Not changed here.
3. Cases loaded earlier have no recorded next session as a record (it is in their notes), so the rule «a status needs the next
   session» applies when their status is changed, not retroactively.
4. Older cases (before LD-075) have no status until one is recorded.
5. Rule 4 records the party and the deadline; reminders built on them are a later step.
