-- LD-061 (R6 M1, first slice): the post-judgment record of a judgment, its litigants, party-specific deadline DRAFTS and the
-- history of the procedural status. Facts only: no due date, no duration, no finality, no next stage. Source: program document
-- sections 1-3 and 5; approved design LD-DOC-R6-05 section C and 07 section 4.2. Additive; no existing row or column changes.

-- Implied-unique indexes (the primary keys already make these unique): they let the keys below refuse cross-case rows.
create unique index judgment_id_proceeding_uq on judgment (id, proceeding_id);
create unique index proceeding_id_case_uq on proceeding (id, case_id);
create unique index case_party_id_case_role_uq on case_party (id, case_id, role);

-- Only the values this slice can reach are accepted; a later milestone widens each check deliberately.
create table judgment_procedural (
    judgment_id       uuid        primary key,
    proceeding_id     uuid        not null,
    case_id           uuid        not null,
    procedural_status varchar(40) not null constraint judgment_procedural_status_known
                      check (procedural_status in ('AWAITING_APPEAL_PERIOD', 'PREPARING_APPEAL')),
    citra_decision    varchar(16) not null default 'UNDECIDED' constraint judgment_procedural_decision_known
                      check (citra_decision in ('UNDECIDED')),
    -- Not determined (null): saying a period is open, or filed, or final needs a calculation and approvals that do not exist
    -- yet, and an old judgment's period may be long over.
    judicial_status   varchar(24) constraint judgment_procedural_judicial_not_determined check (judicial_status is null),
    version           bigint      not null default 0,
    created_at        timestamptz not null default now(),
    created_by        uuid        not null,
    updated_at        timestamptz not null default now(),
    updated_by        uuid        not null,
    constraint judgment_procedural_of_judgment foreign key (judgment_id, proceeding_id) references judgment (id, proceeding_id),
    constraint judgment_procedural_of_case foreign key (proceeding_id, case_id) references proceeding (id, case_id),
    constraint judgment_procedural_case_uq unique (judgment_id, case_id)
);

-- One row for the authority and one per opposing party of the case; there is no anonymous "the opponent".
create table judgment_litigant (
    id            uuid          primary key default gen_random_uuid(),
    judgment_id   uuid          not null,
    case_id       uuid          not null,
    kind          varchar(8)    not null constraint judgment_litigant_kind_known check (kind in ('CITRA', 'OPPOSING')),
    case_party_id uuid,
    party_role    varchar(16),
    label         varchar(500)  not null,
    position      varchar(24)   not null default 'UNRESOLVED' constraint judgment_litigant_position_known
                  check (position in ('UNRESOLVED')),
    added_reason  varchar(1000),
    created_at    timestamptz   not null default now(),
    created_by    uuid          not null,
    constraint judgment_litigant_of_record foreign key (judgment_id, case_id) references judgment_procedural (judgment_id, case_id),
    constraint judgment_litigant_of_case foreign key (case_party_id, case_id, party_role) references case_party (id, case_id, role),
    constraint judgment_litigant_shape check (
        (kind = 'CITRA' and case_party_id is null and party_role is null)
        or (kind = 'OPPOSING' and case_party_id is not null and party_role is not null and party_role = 'OPPONENT')),
    constraint judgment_litigant_party_once unique (judgment_id, case_party_id),
    constraint judgment_litigant_judgment_uq unique (id, judgment_id)
);
create unique index judgment_litigant_one_citra on judgment_litigant (judgment_id) where kind = 'CITRA';
create index judgment_litigant_case_party on judgment_litigant (case_party_id);

-- A draft records when a party's period is said to start. It has no end date: computing one needs an approved legal setting.
create table judgment_party_deadline (
    id                 uuid          primary key default gen_random_uuid(),
    judgment_id        uuid          not null,
    case_id            uuid          not null,
    litigant_id        uuid          not null,
    appeal_type        varchar(16)   not null constraint judgment_party_deadline_type_known check (appeal_type in ('APPEAL', 'CASSATION')),
    start_on           date          not null,
    start_basis        varchar(16)   not null constraint judgment_party_deadline_basis_known
                       check (start_basis in ('JUDGMENT_DATE', 'NOTIFICATION')),
    note               varchar(1000),
    status             varchar(8)    not null default 'DRAFT' constraint judgment_party_deadline_status_known check (status in ('DRAFT', 'VOID')),
    legal_basis_status varchar(16)   not null default 'UNAPPROVED' constraint judgment_party_deadline_legal_basis_known
                       check (legal_basis_status in ('UNAPPROVED')),
    void_reason        varchar(1000),
    version            bigint        not null default 0,
    created_at         timestamptz   not null default now(),
    created_by         uuid          not null,
    updated_at         timestamptz   not null default now(),
    updated_by         uuid          not null,
    constraint judgment_party_deadline_of_litigant foreign key (litigant_id, judgment_id) references judgment_litigant (id, judgment_id),
    constraint judgment_party_deadline_of_record foreign key (judgment_id, case_id) references judgment_procedural (judgment_id, case_id),
    constraint judgment_party_deadline_void_shape check ((status = 'VOID') = (void_reason is not null))
);
create unique index judgment_party_deadline_one_live on judgment_party_deadline (litigant_id) where status = 'DRAFT';
create index judgment_party_deadline_judgment on judgment_party_deadline (judgment_id);

create table judgment_status_history (
    id          bigint generated always as identity primary key,
    judgment_id uuid        not null references judgment_procedural (judgment_id),
    from_status varchar(40),
    to_status   varchar(40) not null,
    changed_at  timestamptz not null default now(),
    changed_by  uuid        not null
);
create index judgment_status_history_judgment on judgment_status_history (judgment_id, id);

create function post_judgment_history_append_only() returns trigger language plpgsql as $$
begin
    raise exception 'judgment_status_history is append-only';
end $$;
create trigger post_judgment_history_append_only before update or delete on judgment_status_history
    for each row execute function post_judgment_history_append_only();

-- Post-judgment records are never deleted: a wrong draft is voided and stays.
create function post_judgment_no_delete() returns trigger language plpgsql as $$
begin
    raise exception '% rows are not deleted', tg_table_name;
end $$;
create trigger post_judgment_no_delete before delete on judgment_procedural
    for each row execute function post_judgment_no_delete();
create trigger post_judgment_no_delete before delete on judgment_litigant
    for each row execute function post_judgment_no_delete();
create trigger post_judgment_no_delete before delete on judgment_party_deadline
    for each row execute function post_judgment_no_delete();

-- A judgment with a post-judgment record: its date, outcome, finality and appeal-deadline pointer are frozen for every writer,
-- the previous release included (design I-1 to I-3). Finality is never set by expiry or by the old editing screens (PJ-09).
-- The audited correction and finality writers belong to a later milestone.
create function post_judgment_guard() returns trigger language plpgsql as $$
begin
    if exists (select 1 from judgment_procedural p where p.judgment_id = old.id)
       and (tg_op = 'DELETE'
            or new.id is distinct from old.id
            or new.proceeding_id is distinct from old.proceeding_id
            or new.judgment_date is distinct from old.judgment_date
            or new.outcome is distinct from old.outcome
            or new.final is distinct from old.final
            or new.appeal_deadline_id is distinct from old.appeal_deadline_id) then
        raise exception 'the judgment has a post-judgment record' using errcode = 'LD001';
    end if;
    if tg_op = 'DELETE' then
        return old;
    end if;
    return new;
end $$;
create trigger post_judgment_guard before update or delete on judgment
    for each row execute function post_judgment_guard();
