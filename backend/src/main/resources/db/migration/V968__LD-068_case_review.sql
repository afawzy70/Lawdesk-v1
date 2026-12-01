-- LD-068: review of a case by the head of the department: sent for review, approved, or returned for what is missing.
-- A record beside the case, not a case status, and it blocks no work. Additive; nothing is backfilled, so a case
-- registered before this change is under no review until somebody sends it.
create table case_review (
    id         uuid          primary key default gen_random_uuid(),
    seq        bigint        generated always as identity,
    case_id    uuid          not null references legal_case (id),
    action     varchar(10)   not null check (action in ('SUBMITTED', 'APPROVED', 'RETURNED')),
    note       varchar(1000) check (note is null or length(btrim(note)) > 0),
    importance varchar(10)   check (importance in ('LOW', 'NORMAL', 'HIGH', 'CRITICAL')),
    acted_at   timestamptz   not null default now(),
    acted_by   uuid          not null,
    constraint case_review_return_has_note check (action <> 'RETURNED' or note is not null),
    constraint case_review_approval_has_importance check (action <> 'APPROVED' or importance is not null)
);
create index case_review_case on case_review (case_id, seq);

create function case_review_is_append_only() returns trigger language plpgsql as $$
begin
    raise exception 'case_review is append-only';
end $$;
create trigger case_review_no_change before update or delete on case_review
    for each row execute function case_review_is_append_only();

-- After how many days a case still waiting is reported as late. No default: until somebody sets it there is no such alert.
create table case_review_setting (
    id              boolean     primary key default true constraint case_review_setting_single check (id),
    late_after_days integer     constraint case_review_late_range check (late_after_days between 1 and 365),
    updated_at      timestamptz not null default now(),
    updated_by      uuid        not null
);

insert into role_permission (role_id, permission)
select r.id, 'CASE_REVIEW' from app_role r where r.code in ('ADMIN', 'LEGAL_MANAGER', 'SECTION_HEAD')
on conflict do nothing;
