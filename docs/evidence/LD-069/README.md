# LD-069 — an assistant's change of a hearing's responsible member needs approval

Owner decision (2026-12-01): an assistant may name another responsible member on a hearing, after the head of the
department approves.

## Behaviour
- Applies to a user who only assists on the case. Members and supervisors change the responsible member directly.
- The hearing keeps its member until the request is approved. This covers scheduling, editing and reassigning.
- An assistant takes a hearing that has no responsible member without approval, and cannot leave a hearing with none.
- Approval or rejection needs `ASSIGN_CASE` and the right to change the case (the existing right to distribute work:
  ADMIN, LEGAL_MANAGER, SECTION_HEAD by default). Nobody decides their own request. No new permission.
- One open request per hearing. It lapses when another request replaces it, the member is changed directly, or a result
  is recorded. `hearing_assignee_request` (V969) keeps every request; rows are never deleted.
- In-application notices to the supervisors of the case (not the administrator role) and to the requester on a decision.

## Changed behaviour
- LD-067 refused an assistant's reassignment (403). It now records a request.

## Data and gates
- One new, empty table. No existing row changes.
- `deploy/preflight/expected-data-changes.txt` is empty again and its test pin is back to an empty set; the LD-068
  exclusion in the upgrade digest of `ci.yml` is removed. `DatabaseOwnershipTransferTest` keeps it, because it starts
  from a schema older than V968.

## Limits
- The decision has no screen field for a reason (the API accepts a note).
- A request names the member only; other edits made at the same time are saved at once.
- Not tried in a browser against a running installation.
