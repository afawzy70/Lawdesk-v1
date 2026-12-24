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

## Owner decisions applied

1. **The lifecycle status follows the status.** It is set from the main status of the recorded status and is never changed by
   hand for a case that has one: before the lawsuit → open; filing, hearing, judgment and appeal, execution → active; suspended or
   transferred → suspended; settled, abandoned, deemed void, lapsed → closed; closed / archived → archived. The closing checks are
   unchanged: ending a case still shows the open items and needs them acknowledged, and reopening a closed case still needs a
   reason. An archived case stays final and read-only, administrator included. V972 sets the lifecycle status of the cases that
   already have a status in the same way.
2. **Judgment outcomes.** `INADMISSIBLE` (عدم قبول) and `NO_JURISDICTION` (عدم اختصاص) are outcomes of their own, apart from
   `DISMISSED` (رفض). The list is: in favour, against, partial, dismissed, inadmissible, no jurisdiction, other. The post-judgment
   record covers only in favour, against and partial; the two new outcomes are, like dismissed, not covered (rule
   `OUTCOME_NOT_COVERED`), so no appeal rule is invented for them.
3. **Next session of loaded cases.** The condition applies when a status is changed. The date written in the notes of loaded cases
   is to be moved into the next-session field; the cases without a clear date are listed for manual review.
4. **Cases without a status.** `GET /api/v1/cases?litigationStatus=NONE` and a filter and a column on the case list.
5. **Reminders** are a later step; the waiting party and the deadline are recorded now.

## Still different from the file

- Cases loaded earlier have no recorded next session as a record (see 3).
- Older cases (before LD-075) have no status until one is recorded; the first recording may be any status.
- An archived case cannot be left again, even with an administrator override, because archived cases are final in the system.
