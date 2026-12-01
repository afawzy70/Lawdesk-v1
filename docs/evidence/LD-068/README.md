# LD-068: review and approval of a case

Owner brief, area 2: review by the head of the department, importance and risks, approval or return for completion, and
alerts for a late review and a coming hearing.

## Behaviour
- A case registered through intake is sent for review. Cases registered earlier are under no review until sent by hand.
- Steps: sent, approved (with the importance), returned (with what is missing). Append-only (`case_review`, V968).
- The review is not a case status and blocks no work.
- Approving or returning needs the new `CASE_REVIEW` permission (ADMIN, LEGAL_MANAGER, SECTION_HEAD) and the right to
  change the case. Whoever sent the case does not approve it.
- Approval writes the importance on the case. The screen says when no risk assessment exists; it does not require one.
- Alerts (in the application only): waiting for review, returned, late (only after a number of days is set; no
  default), and the existing coming-hearing alert for the reviewers of a case not yet approved.
- A reviewer is told only when their scope lets them change the case. The administrator role is not told.

## Data changes
- New tables `case_review` and `case_review_setting`, empty.
- Three rows added to `role_permission`; declared in `deploy/preflight/expected-data-changes.txt`, which must be
  emptied again in the next release, together with its pin in `deploy/tests/test_preflight.py`. The upgrade test checks that every earlier row is unchanged.

## Limits
- Signed-in users receive the new permission when they sign in again.
- A case with no owning unit is covered only by a department-wide scope or a top-level unit (earlier rule).
- Not tried in a browser against a running installation.

## Tests
`CaseReviewApiTest`, `review.test.tsx`, and the updated access, ownership and notification tests.

## Checks
Backend `mvnw clean verify`: 1506 tests, 0 failures, 6 skipped. Frontend: 1025 tests, branch coverage 90.12%, typecheck,
lint and build. Repository tool tests: 186. Deploy script tests: 195.
