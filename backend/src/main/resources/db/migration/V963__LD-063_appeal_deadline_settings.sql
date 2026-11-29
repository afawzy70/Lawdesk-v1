-- LD-063 (R6): the entries of the "appeal deadline settings" screen (program document section 4). No row is seeded and no entry
-- can be made active: using a period needs a legal approval record that does not exist yet, so nothing is calculated from it.
-- Additive only.

create table appeal_deadline_setting (
    id              uuid          primary key default gen_random_uuid(),
    judgment_level  varchar(16)   not null constraint appeal_setting_level_known check (judgment_level in ('FIRST_INSTANCE', 'APPEAL', 'CASSATION')),
    appeal_type     varchar(16)   not null constraint appeal_setting_type_known check (appeal_type in ('APPEAL', 'CASSATION', 'RECONSIDERATION')),
    claim_type      varchar(16)   not null constraint appeal_setting_claim_known
                    check (claim_type in ('ALL', 'ORDINARY', 'URGENT', 'ADMINISTRATIVE', 'LABOUR')),
    period_days     integer       not null constraint appeal_setting_period_range check (period_days between 1 and 3650),
    start_basis     varchar(16)   not null constraint appeal_setting_basis_known check (start_basis in ('JUDGMENT_DATE', 'NOTIFICATION')),
    legal_reference varchar(1000) not null constraint appeal_setting_reference_visible check (length(btrim(legal_reference)) > 0),
    effective_from  date          not null,
    effective_to    date,
    status          varchar(10)   not null default 'DRAFT' constraint appeal_setting_not_activatable check (status in ('DRAFT', 'SUSPENDED')),
    version         bigint        not null default 0,
    created_at      timestamptz   not null default now(),
    created_by      uuid          not null,
    updated_at      timestamptz   not null default now(),
    updated_by      uuid          not null,
    constraint appeal_setting_range check (effective_to is null or effective_to > effective_from)
);

-- Every version of an entry as it was saved: what changed, who changed it and when. Rows are only added.
create table appeal_deadline_setting_version (
    id              bigint generated always as identity primary key,
    setting_id      uuid          not null references appeal_deadline_setting (id),
    version         bigint        not null,
    judgment_level  varchar(16)   not null,
    appeal_type     varchar(16)   not null,
    claim_type      varchar(16)   not null,
    period_days     integer       not null,
    start_basis     varchar(16)   not null,
    legal_reference varchar(1000) not null,
    effective_from  date          not null,
    effective_to    date,
    status          varchar(10)   not null,
    changed_at      timestamptz   not null default now(),
    changed_by      uuid          not null,
    constraint appeal_setting_version_once unique (setting_id, version)
);

create function appeal_setting_history_append_only() returns trigger language plpgsql as $$
begin
    raise exception 'appeal_deadline_setting_version is append-only';
end $$;
create trigger appeal_setting_history_append_only before update or delete on appeal_deadline_setting_version
    for each row execute function appeal_setting_history_append_only();

-- An entry is suspended, never deleted, so what applied earlier can always be read.
create function appeal_setting_no_delete() returns trigger language plpgsql as $$
begin
    raise exception 'appeal deadline settings are not deleted';
end $$;
create trigger appeal_setting_no_delete before delete on appeal_deadline_setting
    for each row execute function appeal_setting_no_delete();
