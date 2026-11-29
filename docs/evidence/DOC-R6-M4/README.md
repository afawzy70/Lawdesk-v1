# R6 (LD-064): complaints filed with the Public Prosecution

Source: the second part of the program document (not in the repository). Design: `LD-DOC-R6-05` §B and §G (branch
`feature/LD-DOC-r6-m0-requirements`, PR #115).

## Delivered
- Submission with an automatic internal number, prosecution number and year, competent prosecution, dates, incident summary,
  legal qualification, responsible researcher, several respondents (person or entity, civil or commercial number), documents.
- Investigation: sessions (date, attendees, what happened, next date, what is required), prosecution requests with their
  response dates, memoranda and attachments; "under investigation" once a session or request is recorded.
- Preservation decision (reason, decision date, date the authority learned of it, attached copy); grievance or no-grievance
  decision (the latter with reason and approver); explicit closure only after a no-grievance decision.
- Status history and audit of every change, including document downloads. Nothing is deleted. Arabic RTL and English.

## Who sees a complaint (interim, the owner's confidentiality decision D-20 is pending)
Only members of the legal department, and of them: the responsible researcher, whoever recorded it, the legal affairs manager,
and members given access. The technical administrator role gives no access. A complaint is not in search, reports, the
assistant or case screens. Anyone who can assign roles can still make themselves a legal affairs manager.

## Deliberately not delivered
- Grievance period and its alerts: no legally approved period (D-10). A filed grievance keeps the complaint open (D-11).
- Closure because the grievance period elapsed: needs that period.
- Referral completion and the two-way link to a new case: the referral is a draft. It needs the owner's decision on the
  authority's side in the linked case (D-25) and on moving complaint data into a restricted case (P-MANIFEST).

## Limits
The new-complaint form takes up to three respondents (more are added on the complaint). Sessions and decisions cannot be
edited after saving.

## Complaint alerts (LD-065)
In-app, to the responsible researcher while an active member of the legal department: before an investigation session, a request
with no response, and an investigation with no recorded activity. Each period is set by the administrator or legal affairs
manager and is off until set; none is seeded. "Recorded activity" means a session, request, document or status change (design
D-23, to be confirmed). Not delivered: grievance alerts (no approved period) and alerts to the direct manager (no source of who
that is, D-14).
