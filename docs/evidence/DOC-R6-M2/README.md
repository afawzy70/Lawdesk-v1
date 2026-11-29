# R6 (LD-062): appeal decisions and appeal filings

Design: `LD-DOC-R6-05` §C, `LD-DOC-R6-07` §4.2 (branch `feature/LD-DOC-r6-m0-requirements`, PR #115). Source references are
paragraph numbers of the program document, which is not in the repository.

| Delivered | Source | Not delivered |
|---|---|---|
| The authority's decision (appeal / no appeal / undecided); no appeal needs reason, approver name and date; append-only decisions table | §2 ¶27, §3 ¶46-50, ¶57 | an in-system maker/checker approval (D-09) |
| One appeal per party, independent, with its own next-level proceeding (court, circuit, number, year, date); an existing child proceeding can be linked | §2 ¶19-26, ¶32-41, §6 ¶120-129 | joining two appeals in one proceeding (D-08) |
| Authority capacity per appeal (appellant / respondent, appeal or cassation) | §2 ¶20-21, ¶25-26 | exceptional remedies |
| Documents of the case linked to an appeal; a linked document cannot be purged | §6 ¶128 | |
| Statuses "under appeal" / "under cassation" and "appeal filed"; status history and audit | §3 ¶51-58, §5 ¶99-103 | "period open", "final", "final (accepted)" (D-07) |
| Database refuses a period start before the judgment | §3 ¶44 | |

A decision not to appeal never makes a judgment final (§2 ¶28, §3 ¶59). No end date, duration or alert exists.

Choices to review: permissions are `JUDGMENT_MANAGE`, plus `PROCEEDING_MANAGE` to record a new proceeding and `DOCUMENT_VIEW` to
link documents; a voided appeal keeps its row and leaves the proceeding to the proceeding screens; after a recorded decision not
to appeal the procedural status stays "appeal being prepared" and the decision is shown beside it (label wording is D-21).

Rolling back to the previous release leaves these records in place and unused.

## Appeal-deadline settings entries (LD-063)
Program document §4: entries per judgment level, appeal type and claim type, with period, default start, legal basis, effective
range and status; every save keeps a version with who and when; suspended, never deleted; administrator or legal affairs
manager only (on top of the deadline permissions). Nothing is seeded, nothing can be active (database check), and nothing reads
the entries to calculate. Not delivered until legal approval exists: activation and its overlap rule (§4 ¶93), matching an entry
to a judgment, calculation, manual duration (¶96) and recalculation.
