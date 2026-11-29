# R6 M1, first slice (LD-061): post-judgment record and appeal-period drafts

Design: `LD-DOC-R6-05` §C and §D.5, `LD-DOC-R6-07` §4.2, `LD-DOC-R6-08` §9 (branch `feature/LD-DOC-r6-m0-requirements`, PR #115).
Source references are paragraph numbers of the program document; the document itself is not in the repository.

| Delivered | Source / register | Not delivered by this slice |
|---|---|---|
| Post-judgment record for IN_FAVOUR, AGAINST, PARTIAL; procedural status by outcome | §2 ¶16, ¶23, ¶31; PJ-02, PJ-04 | transitions after registration (PJ-17) |
| Authority decision and judicial position kept separately; the judicial position is "not determined" (nothing stored) | §3 ¶56-58; PJ-14 (storage) | recording a decision (PJ-12), appeal filings (PJ-08, PJ-19) |
| One litigant per opposing party plus the authority; late opponent with a reason | §1 ¶13; PJ-05 (part) | litigant positions |
| Per-litigant period start: judgment date or notification date, as a draft; void keeps history | §3 ¶44; PJ-10, PJ-05 (part) | end date, duration, settings (PJ-03, §4) |
| Status history, append-only; case timeline event for every write, with old and new values | §3 ¶51-55; PJ-13 (registration only) | |
| Date, outcome, finality and appeal-deadline pointer frozen for a recorded judgment (service and trigger) | §3 ¶43; PJ-09 (part); design I-1 to I-3 | the audited correction and finality writers |
| Arabic RTL and English panel inside the case's stages | | |

Migration number: `V961`, above the highest deployed version (V960). A lower number would be "missing" rather than "future" to the
release before it, which then fails to start on the migrated database (found by the rollback rehearsal in CI).

## Deliberately off
No due date is computed or stored; no period value exists; nothing becomes final; no next stage is opened; no alert is sent; no
legal approval, authority or setting is created. `legal_basis_status` is `UNAPPROVED` and the database accepts no other value.

## Deviations from the design, to be reviewed
1. Permissions are `JUDGMENT_VIEW` / `JUDGMENT_MANAGE`; the `POSTJ_*` authorities wait for the allocation decision (D-09). Nothing new is granted.
2. Refusals answer 422 with a rule code (the repository's convention), not 409 as `07` §3.6 proposes for `JUDGMENT_R6_MANAGED`.
3. The guard refuses every writer, without the `current_user = lawdesk_owner` writer exception: no writer function exists yet.
4. The deadline guard (I-4/I-5) is not part of this slice: existing deadlines of a judgment stay editable as before.
5. The design's initial judicial position (period open) is neither stored nor shown: it would assert a legal state nothing
   computes, also for old judgments (independent QA finding). The initial value and wording need CITRA Legal Affairs.
6. The rest of M1 as designed (`legal_approval`, `legal_authority_*`, `sensitive_permission`, `judgment_appeal`) is not built.

## Known limits
- A judgment registered with a wrong date or outcome cannot be corrected until the audited correction writer exists.
- A party named as a litigant can no longer be removed from its case (409).
- Rolling back to the previous release: its editors fail with a server error on a recorded judgment's frozen fields (nothing changes).
