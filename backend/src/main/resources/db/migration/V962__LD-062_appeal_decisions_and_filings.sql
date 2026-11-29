-- LD-062 (R6): the authority's appeal decisions and the appeals recorded against a judgment, as facts. Source: program document
-- sections 2, 3 and 6; approved design LD-DOC-R6-05 section C and 07 section 4.2. No due date, no period and no finality.
-- Additive apart from widening the checks of the V961 tables to the values recorded facts can now produce.

alter table judgment_procedural drop constraint judgment_procedural_status_known;
alter table judgment_procedural add constraint judgment_procedural_status_known
    check (procedural_status in ('AWAITING_APPEAL_PERIOD', 'PREPARING_APPEAL', 'UNDER_APPEAL', 'UNDER_CASSATION'));
alter table judgment_procedural drop constraint judgment_procedural_decision_known;
alter table judgment_procedural add constraint judgment_procedural_decision_known
    check (citra_decision in ('UNDECIDED', 'APPEAL', 'NOT_APPEAL'));
-- "Appeal filed" is a recorded fact; a running period or finality still cannot be stated.
alter table judgment_procedural drop constraint judgment_procedural_judicial_not_determined;
alter table judgment_procedural add constraint judgment_procedural_judicial_known
    check (judicial_status is null or judicial_status = 'APPEAL_FILED');
create unique index judgment_procedural_proceeding_uq on judgment_procedural (judgment_id, proceeding_id);
create unique index proceeding_attack_uq on proceeding (id, case_id, parent_proceeding_id, stage);

alter table judgment_litigant drop constraint judgment_litigant_position_known;
alter table judgment_litigant add constraint judgment_litigant_position_known check (position in ('UNRESOLVED', 'APPEALED'));

-- The appeal decisions table of the source: decision, reason, who approved it and when. Rows are only added; the latest is current.
create table judgment_appeal_decision (
    id            bigint generated always as identity primary key,
    judgment_id   uuid          not null references judgment_procedural (judgment_id),
    decision      varchar(16)   not null constraint judgment_appeal_decision_known check (decision in ('APPEAL', 'NOT_APPEAL')),
    reason        varchar(2000),
    approver_name varchar(200),
    decided_on    date          not null,
    recorded_at   timestamptz   not null default now(),
    recorded_by   uuid          not null,
    constraint judgment_appeal_decision_not_appeal_complete
        check (decision <> 'NOT_APPEAL' or (reason is not null and approver_name is not null))
);
create index judgment_appeal_decision_judgment on judgment_appeal_decision (judgment_id, id);

create function appeal_decision_append_only() returns trigger language plpgsql as $$
begin
    raise exception 'judgment_appeal_decision is append-only';
end $$;
create trigger appeal_decision_append_only before update or delete on judgment_appeal_decision
    for each row execute function appeal_decision_append_only();

-- One appeal by one litigant, with its own proceeding at the next level (which carries the court, circuit, number and year).
create table judgment_appeal (
    id                   uuid          primary key default gen_random_uuid(),
    judgment_id          uuid          not null,
    case_id              uuid          not null,
    litigant_id          uuid          not null,
    parent_proceeding_id uuid          not null,
    appeal_type          varchar(16)   not null constraint judgment_appeal_type_known check (appeal_type in ('APPEAL', 'CASSATION')),
    proceeding_id        uuid          not null,
    filed_on             date          not null,
    citra_capacity       varchar(16)   not null constraint judgment_appeal_capacity_known check (citra_capacity in ('APPELLANT', 'RESPONDENT')),
    note                 varchar(1000),
    status               varchar(8)    not null default 'FILED' constraint judgment_appeal_status_known check (status in ('FILED', 'VOID')),
    legal_basis_status   varchar(16)   not null default 'UNAPPROVED' constraint judgment_appeal_legal_basis_known
                         check (legal_basis_status in ('UNAPPROVED')),
    void_reason          varchar(1000),
    version              bigint        not null default 0,
    created_at           timestamptz   not null default now(),
    created_by           uuid          not null,
    updated_at           timestamptz   not null default now(),
    updated_by           uuid          not null,
    constraint judgment_appeal_of_litigant foreign key (litigant_id, judgment_id) references judgment_litigant (id, judgment_id),
    constraint judgment_appeal_of_record foreign key (judgment_id, case_id) references judgment_procedural (judgment_id, case_id),
    constraint judgment_appeal_attacks_judged foreign key (judgment_id, parent_proceeding_id)
        references judgment_procedural (judgment_id, proceeding_id),
    constraint judgment_appeal_child foreign key (proceeding_id, case_id, parent_proceeding_id, appeal_type)
        references proceeding (id, case_id, parent_proceeding_id, stage),
    constraint judgment_appeal_void_shape check ((status = 'VOID') = (void_reason is not null)),
    constraint judgment_appeal_case_uq unique (id, case_id)
);
create unique index judgment_appeal_one_live on judgment_appeal (litigant_id, appeal_type) where status = 'FILED';
-- Joining two appeals in one proceeding needs a court decision and an approval that do not exist yet.
create unique index judgment_appeal_own_proceeding on judgment_appeal (proceeding_id) where status = 'FILED';
create index judgment_appeal_judgment on judgment_appeal (judgment_id);
create trigger post_judgment_no_delete before delete on judgment_appeal
    for each row execute function post_judgment_no_delete();

create unique index case_document_id_case_uq on case_document (id, case_id);

create table judgment_appeal_document (
    appeal_id   uuid        not null,
    document_id uuid        not null,
    case_id     uuid        not null,
    added_at    timestamptz not null default now(),
    added_by    uuid        not null,
    primary key (appeal_id, document_id),
    constraint judgment_appeal_document_of_appeal foreign key (appeal_id, case_id) references judgment_appeal (id, case_id),
    constraint judgment_appeal_document_of_case foreign key (document_id, case_id) references case_document (id, case_id)
);
create index judgment_appeal_document_document on judgment_appeal_document (document_id);

-- A period cannot start before the judgment, and one counted from the judgment starts on its date, for every writer.
create function post_judgment_draft_start_guard() returns trigger language plpgsql as $$
declare
    judged date;
begin
    select j.judgment_date into judged from judgment j where j.id = new.judgment_id;
    if new.start_on < judged or (new.start_basis = 'JUDGMENT_DATE' and new.start_on <> judged) then
        raise exception 'the period start contradicts the judgment date' using errcode = '23514';
    end if;
    return new;
end $$;
create trigger post_judgment_draft_start_guard before insert or update of start_on, start_basis, judgment_id on judgment_party_deadline
    for each row execute function post_judgment_draft_start_guard();
