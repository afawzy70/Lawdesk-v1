-- LD-070: who attended and was served for a judgment, and the filing, due date and links of memos. Facts only: no due date of
-- an appeal and no legal period is calculated. Additive: new tables, and one more status a memo may reach. Nothing is
-- backfilled; a memo recorded as sent stays sent, because nothing proves it was filed.

-- Append-only: a correction is a new row, and the latest row of a litigant is the current one. case_party_id has no foreign
-- key because a party may leave the case afterwards; the name is kept as it was. A row with no party is the authority's.
create table judgment_attendance (
    id                  uuid          primary key default gen_random_uuid(),
    seq                 bigint        generated always as identity,
    judgment_id         uuid          not null references judgment (id),
    case_id             uuid          not null references legal_case (id),
    case_party_id       uuid,
    party_name          varchar(200),
    attendance          varchar(8)    constraint judgment_attendance_known check (attendance in ('PRESENT', 'ABSENT')),
    served_on           date,
    start_event         varchar(16)   constraint judgment_attendance_event_known
                        check (start_event in ('JUDGMENT_DATE', 'NOTIFICATION', 'OTHER')),
    start_event_note    varchar(500),
    proof_document_id   uuid          references case_document (id),
    recorded_at         timestamptz   not null default now(),
    recorded_by         uuid          not null,
    constraint judgment_attendance_other_explained check (start_event is distinct from 'OTHER' or start_event_note is not null)
);
create index judgment_attendance_judgment on judgment_attendance (judgment_id, seq);

create function judgment_attendance_is_append_only() returns trigger language plpgsql as $$
begin
    raise exception 'judgment_attendance is append-only';
end $$;
create trigger judgment_attendance_no_change before update or delete on judgment_attendance
    for each row execute function judgment_attendance_is_append_only();

-- «مودعة»: a memo or pleading counts as filed only with the day it was filed and a document of the case that proves it.
alter table legal_document drop constraint legal_document_status_known;
alter table legal_document add constraint legal_document_status_known
    check (status in ('DRAFT', 'IN_REVIEW', 'APPROVED', 'SENT', 'FILED', 'ARCHIVED'));

create table legal_document_filing (
    legal_document_id uuid         primary key references legal_document (id),
    filed_on          date         not null,
    proof_document_id uuid         not null references case_document (id),
    reference         varchar(200),
    recorded_at       timestamptz  not null default now(),
    recorded_by       uuid         not null
);

create function legal_document_filing_is_append_only() returns trigger language plpgsql as $$
begin
    raise exception 'legal_document_filing is append-only';
end $$;
create trigger legal_document_filing_no_change before update or delete on legal_document_filing
    for each row execute function legal_document_filing_is_append_only();

-- When a memo is due and which hearing it is for; both optional.
create table legal_document_plan (
    legal_document_id uuid primary key references legal_document (id),
    due_on            date,
    hearing_id        uuid references hearing (id)
);
create index legal_document_plan_due on legal_document_plan (due_on) where due_on is not null;

create table legal_document_claim (
    legal_document_id uuid not null references legal_document (id),
    claim_id          uuid not null references claim (id),
    primary key (legal_document_id, claim_id)
);

create table legal_document_defense (
    legal_document_id uuid not null references legal_document (id),
    defense_id        uuid not null references defense (id),
    primary key (legal_document_id, defense_id)
);

-- How many days before the due date the member is told. No row or no number: nobody is told; the system proposes none.
create table memo_alert_setting (
    id         boolean     primary key default true constraint memo_alert_setting_single check (id),
    lead_days  integer     constraint memo_alert_lead_range check (lead_days between 0 and 365),
    updated_at timestamptz not null default now(),
    updated_by uuid        not null
);
