-- LD-075: two more natures of a case (enforcement, urgent) and the procedural position of a case as its own record,
-- next to (never instead of) the lifecycle status: open, active, suspended, closed, archived keep their rules.
-- The position is free to change and is not a legal rule; null means "not specified".
alter table legal_case drop constraint legal_case_case_type_check;
alter table legal_case add constraint legal_case_case_type_check
    check (case_type in ('CIVIL', 'CRIMINAL', 'COMMERCIAL', 'LABOR', 'FAMILY', 'ADMINISTRATIVE', 'CONSTITUTIONAL', 'OTHER',
                         'ENFORCEMENT', 'URGENT'));

alter table library_judgment drop constraint library_judgment_case_type_known;
alter table library_judgment add constraint library_judgment_case_type_known
    check (case_type in ('CIVIL', 'CRIMINAL', 'COMMERCIAL', 'LABOR', 'FAMILY', 'ADMINISTRATIVE', 'CONSTITUTIONAL', 'OTHER',
                         'ENFORCEMENT', 'URGENT'));

alter table legal_case
    add column litigation_status varchar(32),
    add constraint legal_case_litigation_status_known check (litigation_status in (
        'IN_PROGRESS', 'ADJOURNED', 'RESERVED_FOR_JUDGMENT', 'JUDGMENT_ISSUED', 'AWAITING_NOTIFICATION',
        'AWAITING_DOCUMENTS', 'AWAITING_MEMO', 'AWAITING_EXPERT_REPORT', 'REFERRED_TO_EXPERT', 'STAYED'));
