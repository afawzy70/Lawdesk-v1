-- LD-076: what an administrator changes outside the ordinary rules is logged with the row before and after, the user, the time and
-- the reason. The log is never changed or removed, by anyone. Nothing is logged for ordinary work: the application sets the
-- session values below only for a request that carries an administrator's override reason.
create table admin_change_log (
    id          bigint       generated always as identity primary key,
    occurred_at timestamptz  not null default clock_timestamp(),
    actor_id    uuid,
    reason      varchar(500) not null check (length(btrim(reason)) > 0),
    table_name  varchar(64)  not null,
    row_id      uuid,
    case_id     uuid,
    operation   varchar(6)   not null check (operation in ('INSERT', 'UPDATE', 'DELETE')),
    old_row     jsonb,
    new_row     jsonb
);
create index admin_change_log_case on admin_change_log (case_id, occurred_at desc);
create index admin_change_log_actor on admin_change_log (actor_id, occurred_at desc);

create function admin_change_log_immutable() returns trigger language plpgsql as $$
begin
    raise exception 'admin_change_log is never changed or removed';
end $$;
create trigger admin_change_log_no_change before update or delete on admin_change_log
    for each row execute function admin_change_log_immutable();
create trigger admin_change_log_no_truncate before truncate on admin_change_log
    for each statement execute function admin_change_log_immutable();

create function log_admin_change() returns trigger language plpgsql as $$
declare
    reason text := nullif(btrim(coalesce(current_setting('lawdesk.override_reason', true), '')), '');
    actor  text := nullif(coalesce(current_setting('lawdesk.override_actor', true), ''), '');
    old_j  jsonb;
    new_j  jsonb;
begin
    if reason is null then
        return null;
    end if;
    if tg_op <> 'INSERT' then old_j := to_jsonb(old); end if;
    if tg_op <> 'DELETE' then new_j := to_jsonb(new); end if;
    insert into admin_change_log (actor_id, reason, table_name, row_id, case_id, operation, old_row, new_row)
    values (actor::uuid, left(reason, 500), tg_table_name,
            nullif(coalesce(new_j ->> 'id', old_j ->> 'id'), '')::uuid,
            nullif(case when tg_table_name = 'legal_case' then coalesce(new_j ->> 'id', old_j ->> 'id')
                        else coalesce(new_j ->> 'case_id', old_j ->> 'case_id') end, '')::uuid,
            tg_op, old_j, new_j);
    return null;
end $$;
create trigger zz_admin_change_log after insert or update or delete on legal_case
    for each row execute function log_admin_change();
create trigger zz_admin_change_log after insert or update or delete on case_party
    for each row execute function log_admin_change();
create trigger zz_admin_change_log after insert or update or delete on party
    for each row execute function log_admin_change();
create trigger zz_admin_change_log after insert or update or delete on proceeding
    for each row execute function log_admin_change();
create trigger zz_admin_change_log after insert or update or delete on judgment
    for each row execute function log_admin_change();
create trigger zz_admin_change_log after insert or update or delete on hearing
    for each row execute function log_admin_change();
create trigger zz_admin_change_log after insert or update or delete on case_assignment
    for each row execute function log_admin_change();
create trigger zz_admin_change_log after insert or update or delete on task
    for each row execute function log_admin_change();
