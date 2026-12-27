-- LD-073: a researcher does not change or hide a recorded fact directly; the request goes to the system administrator, who
-- approves or rejects it, and an approved request is carried out in the same transaction. Additive; nothing is backfilled.

-- The direct supervisor of a user, named by the system administrator. Empty: the head of the user's section takes the role.
alter table app_user add column direct_supervisor_id uuid references app_user (id);
alter table app_user add constraint app_user_not_own_supervisor check (direct_supervisor_id is null or direct_supervisor_id <> id);

create sequence change_request_number;

create table change_request (
    id                     uuid         primary key default gen_random_uuid(),
    number                 bigint       not null unique default nextval('change_request_number'),
    kind                   varchar(8)   not null constraint change_request_kind_known check (kind in ('EDIT', 'HIDE', 'RESTORE')),
    target_type            varchar(12)  not null
        constraint change_request_target_known check (target_type in ('CASE', 'PROCEEDING', 'PARTY', 'DOCUMENT')),
    target_id              uuid         not null,
    case_id                uuid         not null references legal_case (id),
    -- The version of the record the request was written against; a later change shows the administrator a warning.
    target_version         bigint       not null,
    -- EDIT only: [{"field": ..., "current": ..., "proposed": ...}]
    changes                jsonb,
    reason                 varchar(500) not null constraint change_request_reason_stated check (length(btrim(reason)) >= 10),
    supporting_document_id uuid references case_document (id),
    status                 varchar(10)  not null default 'PENDING'
        constraint change_request_status_known check (status in ('PENDING', 'APPROVED', 'REJECTED', 'WITHDRAWN')),
    requested_by           uuid         not null references app_user (id),
    requested_at           timestamptz  not null default now(),
    decided_by             uuid references app_user (id),
    decided_at             timestamptz,
    decision_reason        varchar(500),
    applied_at             timestamptz,
    last_apply_error       varchar(500),
    constraint change_request_edit_has_changes check ((kind = 'EDIT') = (changes is not null)),
    constraint change_request_decision_complete
        check ((status = 'PENDING') = (decided_at is null) and (status = 'PENDING') = (decided_by is null)),
    constraint change_request_rejection_explained
        check (status <> 'REJECTED' or length(btrim(coalesce(decision_reason, ''))) >= 10),
    constraint change_request_not_decided_by_requester check (status not in ('APPROVED', 'REJECTED') or decided_by <> requested_by),
    constraint change_request_withdrawn_by_requester check (status <> 'WITHDRAWN' or decided_by = requested_by),
    constraint change_request_applied_only_when_approved check (applied_at is null or status = 'APPROVED')
);
-- One open request on one record of one case.
create unique index change_request_one_open on change_request (target_type, target_id, case_id) where status = 'PENDING';
create index change_request_case on change_request (case_id);
create index change_request_requester on change_request (requested_by, requested_at desc);
create index change_request_open on change_request (requested_at) where status = 'PENDING';

-- History: a row is never removed. Open, only the failure note changes; once decided, only the time it was carried out is
-- written, once.
create function change_request_is_history() returns trigger language plpgsql as $$
begin
    if tg_op = 'DELETE' then
        raise exception 'change_request rows are not deleted';
    end if;
    if new.id <> old.id or new.number <> old.number or new.kind <> old.kind or new.target_type <> old.target_type
       or new.target_id <> old.target_id or new.case_id <> old.case_id or new.target_version <> old.target_version
       or new.changes is distinct from old.changes or new.reason <> old.reason
       or new.supporting_document_id is distinct from old.supporting_document_id
       or new.requested_by <> old.requested_by or new.requested_at <> old.requested_at then
        raise exception 'change_request rows keep what was asked';
    end if;
    if old.status <> 'PENDING' then
        if new.status <> old.status or new.decided_by is distinct from old.decided_by or new.decided_at is distinct from old.decided_at
           or new.decision_reason is distinct from old.decision_reason or new.last_apply_error is distinct from old.last_apply_error
           or old.applied_at is not null or new.applied_at is null then
            raise exception 'a decided change_request only records when it was carried out, once';
        end if;
    end if;
    return new;
end $$;
create trigger change_request_history before update or delete on change_request
    for each row execute function change_request_is_history();

-- Every step of every request, for the administrators' own screen; appended, never changed.
create table change_request_event (
    id         bigint generated always as identity primary key,
    request_id uuid         not null references change_request (id),
    event      varchar(16)  not null constraint change_request_event_known
        check (event in ('SUBMITTED', 'APPROVED', 'REJECTED', 'WITHDRAWN', 'APPLIED', 'APPLY_FAILED', 'CONFLICT_SEEN', 'REMINDED')),
    actor_id   uuid,
    at         timestamptz  not null default now(),
    note       varchar(500)
);
create index change_request_event_request on change_request_event (request_id, id);
create function change_request_event_is_append_only() returns trigger language plpgsql as $$
begin
    raise exception 'change_request_event rows are never changed or removed';
end $$;
create trigger change_request_event_append_only before update or delete on change_request_event
    for each row execute function change_request_event_is_append_only();
