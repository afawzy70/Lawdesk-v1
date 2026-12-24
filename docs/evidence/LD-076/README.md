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

## Added before the release (owner requests)

### Capacity of the authority per stage (V973)

- `proceeding.authority_capacities` (checked by the database): first instance — plaintiff, defendant or intervening party (one);
  appeal — appellant and/or appellee (both allowed, for a cross appeal); cassation — petitioner or respondent (one); other tracks none.
- The position that was recorded on the case moved to its first-instance stage (V973); the case-level column stays, unchanged,
  and is still what the registration writes, so nothing that reads it breaks.
- An appeal that the authority files (or that is filed against it) opens a new stage with its own capacity; the capacity of the
  stage it attacks is never touched. Stage, parent and capacity of an earlier stage are separate records.

### Effect of a judgment on the authority (V973)

- Required when a judgment is recorded or edited: wholly for the authority / wholly against it / partly against it.
- A judgment enters the post-judgment record when it is wholly or partly against the authority, whatever its outcome (dismissal,
  inadmissibility, no jurisdiction, …). A judgment wholly for the authority does not. A judgment recorded before the field existed has
  no effect: it enters, and the researcher decides «no appeal» with the reason (the old reading by outcome is kept for its first status).

### Administrator's full authority, with its controls (V974)

- **How.** A holder of the right to manage roles can turn on «Administrator mode». Every request then says so (`X-Admin-Mode`); a
  request that changes anything also carries the reason (`X-Override-Reason`, 10 to 500 characters; refused with 400 otherwise). The
  screen asks for a confirmation before the mode is turned on and for the reason before every change. For anyone else the headers are ignored.
- **What it passes.** Membership of a case and the scope of the user (view and change); the read-only state of closed and archived
  cases in every module that has it (cases, parties, team, reviews, hearings, deadlines, tasks, notes, documents, settlements,
  directives, legal documents, experts, enforcement, information requests, calendar dates, risk, case links); the order of the
  lifecycle status (reopen, unarchive, any status by hand) and the approved transitions of the case status.
- **Audit.** `admin_change_log` (database triggers on cases, parties, stages, judgments, hearings, assignments and tasks): for every row
  an overridden request changes, the user, the time, the row before and after, and the reason. It is read through
  `GET /api/v1/admin/change-log` (administrators), shown on the case page, and nobody can update, delete or truncate it, the owner
  of the database included (the triggers refuse it). Ordinary work is never written to it.
- **Deletion.** The change adds no deletion. Removal in the application hides or ends a record and keeps its history.

### Hiding instead of deleting, and the correction procedures (V975)

Owner decisions of 2026-12-24. The database rules are not switched off for anyone, and no general exception is open to them. Each
correction below is a named action for a system administrator (`ROLE_MANAGE`): its body carries a reason (10 to 500 characters)
and `confirm: true`, the application runs it inside one transaction under the administrator's override, and the rows it changes
are written to `admin_change_log` (user, time, row before and after, reason).

- **Documents.** `DELETE /documents/{id}` now needs a reason and only withdraws (hides) the document; the old call without a reason
  is refused (400). Restoring stays `POST /documents/{id}/restore`. The permanent deletion
  (`POST /documents/{id}/permanent-deletion`) now always answers 422 `PERMANENT_DELETION_DISABLED`; the log of earlier deletions stays.
- **Parties.** `DELETE /cases/{id}/parties/{partyId}?reason=` needs a reason, which is kept in `case_party_departed.left_reason`, the
  case timeline and the audit trail. `POST /cases/{id}/parties/{partyId}/restore` (administrator, with a reason) puts the party
  back with the role and side it left with. A restored party no longer shows among the former parties.
- **Case number.** `POST /admin/corrections/proceedings/{id}/case-number`. The rule stays: one number per **court, year, number and
  stage** (index `proceeding_court_number_unique`: `court_id, court_case_year, lower(court_case_number), stage`). The case type and
  the circuit are not part of the key. A duplicate answers 409.
- **Stage.** `POST /admin/corrections/proceedings/{id}/stage` changes the stage, the stage it attacks, the mark "earlier stages not
  recorded in the system" and the capacities of a stage that has no judgment, decision or stage attacking it (else 422
  `STAGE_HAS_RECORDS`). The ladder and the court-level rules apply to the new place.
  `POST /admin/corrections/cases/{id}/unrecorded-start` records an appeal or a cassation as the first stage of a case, marked
  `earlier_stages_unrecorded`, when the stage before it is not recorded on the case (422 `UNRECORDED_START_NOT_ALLOWED` otherwise).
  The database check allows this shape only for the mark, never for a first instance.
- **Frozen judgment.** `POST /admin/corrections/judgments/{id}/frozen` is the only way to change the date, outcome, finality or
  effect of a judgment that has a post-judgment record. The guard trigger stays; it admits the one judgment the correction names for the
  length of its own transaction. Afterwards the period drafts follow the corrected date (a draft counted from the judgment moves to
  the new date; one counted from a notification that would now start before the judgment is voided with the reason), and the primary
  and alternate member of the case get a `JUDGMENT_CORRECTED` notification. A deadline named as the judgment's appeal deadline is not
  changed (no legal period rule is approved); the answer says so (`linkedDeadlineToReview`).

### Not covered (reported to the owner)

- Hiding a **stage** (as opposed to correcting it) is not built: about sixty queries read proceedings, and each would need the
  hidden mark. It needs its own change.
- The end of an appeal period is still not computed anywhere: no legal rule is approved, so only the drafts' start dates follow a
  corrected judgment.
- The other deletion endpoints that already existed (links between records, case-team assignments, notes, grants, scopes and so on)
  are unchanged and were not reviewed one by one in this change; the owner approved hiding for documents and parties only.
