# LD-071: removals and merged screens (interface only)

No backend, database or permission change. Data is kept.

## Removed from the interface
- Legal risk: the case section, the summary row, the timeline entries and filter, the risk notification choice, the risk report family and the high-risk indicator. The server still holds the records; nothing was deleted.
- Legal assistant: the screen, the case panel, the navigation entry and its messages.
- «Judgments and precedents» section of the case page.

## Merged
- Case reviews: a tab in Administration (`/admin/reviews`); `/case-reviews` redirects. Administration shows for holders of USER_VIEW or CASE_REVIEW.
- Decisions, assignments and tasks: `/directives` with two tabs; `/tasks` redirects.
- Calendar and sessions: `/calendar` with Calendar, Sessions schedule and Legal deadlines tabs; `/hearings` and `/deadlines` redirect.
- Legal library: `/library` with Judgments, Documents, Archive, Legal templates and Defence wording; one search box above them opens the unified search. Old addresses redirect.

## Limits
- The merged tabs embed the former screens, so each still shows its own heading.
- The unified search filters by type, case type and dates; filtering by court and case number is not added.
- «Defence wording» inside a defence on the case page (library starter, similar judgments) is kept: the brief's wording was not clear that it meant those.
- The risk and assistant permissions still exist in the role editor, and the server endpoints still answer.
- Calendar: the day/week/month view and print/export are the existing ones; no new view was built.
- Not tried in a browser.
