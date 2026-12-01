-- LD-069: an assistant may name another responsible member for a hearing, but it takes effect only when the head of the
-- department approves it. Until then the hearing keeps its responsible member. Additive; nothing is backfilled.
create table hearing_assignee_request (
    id           uuid         primary key default gen_random_uuid(),
    hearing_id   uuid         not null references hearing (id),
    case_id      uuid         not null references legal_case (id),
    member_id    uuid         not null references app_user (id),
    requested_at timestamptz  not null default now(),
    requested_by uuid         not null,
    -- LAPSED: overtaken before a decision (another request, a direct change or a recorded result).
    decision     varchar(8)   check (decision in ('APPROVED', 'REJECTED', 'LAPSED')),
    decided_at   timestamptz,
    decided_by   uuid,
    note         varchar(500) check (note is null or length(btrim(note)) > 0),
    constraint hearing_assignee_request_decision_complete
        check ((decision is null) = (decided_at is null) and (decision is null) = (decided_by is null))
);
create unique index hearing_assignee_request_one_open on hearing_assignee_request (hearing_id) where decision is null;
create index hearing_assignee_request_case on hearing_assignee_request (case_id);

-- History: a row is never removed, and the only change ever made to it is its decision, once.
create function hearing_assignee_request_is_history() returns trigger language plpgsql as $$
begin
    if tg_op = 'DELETE' then
        raise exception 'hearing_assignee_request rows are not deleted';
    end if;
    if old.decision is not null or new.id <> old.id or new.hearing_id <> old.hearing_id or new.case_id <> old.case_id
       or new.member_id <> old.member_id or new.requested_at <> old.requested_at or new.requested_by <> old.requested_by then
        raise exception 'hearing_assignee_request rows only record their decision, once';
    end if;
    return new;
end $$;
create trigger hearing_assignee_request_history before update or delete on hearing_assignee_request
    for each row execute function hearing_assignee_request_is_history();
