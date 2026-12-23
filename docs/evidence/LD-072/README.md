# LD-072 — the simple case view

Interface only: no backend, database or permission change.

## What changed

The case details page opens with a one-page summary (`CaseOverview`):

- **Basic data**: internal reference, title, case type, subject, status (in its own strong colour per status), the court of the latest stage and the assigned specialist member.
- **Parties**: name and role or side.
- **Hearings**: the last hearing, the next scheduled one, and a button that shows or hides the others.
- **Case stages**: every proceeding with its court and case number.
- **Documents**: title, date and a download link.

Each section loads its own list. A section the user may not read says so instead of hiding the page.

Everything the page offered before (status change, assignment, review, team, access, parties editing, counsel, timeline, stages, pleadings, operations, follow-up, brief) is unchanged and sits under one collapsible block, "All case details and tools". Rows of the old fact list that the summary now shows were removed from that list to avoid showing them twice.

## Not in this change (next)

- The edit-request and delete-request icons belong to the approval cycle (LD-073), because an icon that does nothing would be a false promise.
- The view-in-platform icon on documents and the document types belong to LD-074.
