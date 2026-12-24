-- LD-076: the approved list of case statuses (7 main, 36 detailed) replaces the ten values of LD-075. The ten keep their
-- meaning; four are renamed to the approved identifiers. The status changes only along the approved transitions, and every
-- change is recorded in a history that is never edited or removed. Additive: no row is deleted, no table is rebuilt.
alter table legal_case drop constraint legal_case_litigation_status_known;
update legal_case set litigation_status = case litigation_status
        when 'IN_PROGRESS' then 'ACTIVE'
        when 'AWAITING_NOTIFICATION' then 'AWAITING_SERVICE'
        when 'AWAITING_MEMO' then 'AWAITING_BRIEF'
        when 'STAYED' then 'STAYED_PENDING'
        else litigation_status end
    where litigation_status in ('IN_PROGRESS', 'AWAITING_NOTIFICATION', 'AWAITING_MEMO', 'STAYED');
alter table legal_case add constraint legal_case_litigation_status_known check (litigation_status in (
        'NEW',
        'ASSIGNED',
        'UNDER_STUDY',
        'SETTLEMENT_TALKS',
        'DRAFTING',
        'AWAITING_FILING',
        'FILED',
        'AWAITING_SERVICE',
        'ACTIVE',
        'ADJOURNED',
        'AWAITING_BRIEF',
        'AWAITING_DOCUMENTS',
        'REFERRED_TO_EXPERT',
        'AWAITING_EXPERT_REPORT',
        'REFERRED_TO_INVESTIGATION',
        'RESERVED_FOR_JUDGMENT',
        'JUDGMENT_POSTPONED',
        'REOPENED_FOR_PLEADING',
        'STAYED_PENDING',
        'STAYED_BY_AGREEMENT',
        'STAYED_AS_PENALTY',
        'INTERRUPTED',
        'STRUCK_OFF',
        'TRANSFERRED',
        'CONSOLIDATED',
        'JUDGMENT_ISSUED',
        'APPEAL_WINDOW',
        'APPEALED',
        'FINAL_JUDGMENT',
        'UNDER_EXECUTION',
        'EXECUTED',
        'SETTLED',
        'ABANDONED',
        'DEEMED_VOID',
        'LAPSED',
        'ARCHIVED'));

-- The lifecycle status follows the status (owner decision): it is set from the main status of the recorded status.
update legal_case set status = case
        when litigation_status in ('NEW', 'ASSIGNED', 'UNDER_STUDY', 'SETTLEMENT_TALKS') then 'OPEN'
        when litigation_status in ('DRAFTING', 'AWAITING_FILING', 'FILED', 'AWAITING_SERVICE', 'ACTIVE', 'ADJOURNED', 'AWAITING_BRIEF', 'AWAITING_DOCUMENTS', 'REFERRED_TO_EXPERT', 'AWAITING_EXPERT_REPORT', 'REFERRED_TO_INVESTIGATION', 'RESERVED_FOR_JUDGMENT', 'JUDGMENT_POSTPONED', 'REOPENED_FOR_PLEADING', 'JUDGMENT_ISSUED', 'APPEAL_WINDOW', 'APPEALED', 'FINAL_JUDGMENT', 'UNDER_EXECUTION', 'EXECUTED') then 'ACTIVE'
        when litigation_status in ('STAYED_PENDING', 'STAYED_BY_AGREEMENT', 'STAYED_AS_PENALTY', 'INTERRUPTED', 'STRUCK_OFF', 'TRANSFERRED', 'CONSOLIDATED') then 'SUSPENDED'
        when litigation_status in ('SETTLED', 'ABANDONED', 'DEEMED_VOID', 'LAPSED') then 'CLOSED'
        when litigation_status in ('ARCHIVED') then 'ARCHIVED'
        else status end
    where litigation_status is not null;

create table case_status_history (
    id              uuid          primary key default gen_random_uuid(),
    case_id         uuid          not null references legal_case (id),
    -- null on the first recording of a status for the case
    from_status     varchar(32),
    to_status       varchar(32)   not null,
    changed_at      timestamptz   not null default now(),
    changed_by      uuid          not null,
    next_hearing_on date,
    -- a status of waiting records who must act and by when, so that reminders can be built on it
    waiting_party   varchar(200)  check (waiting_party is null or length(btrim(waiting_party)) > 0),
    waiting_until   date,
    note            varchar(1000) check (note is null or length(btrim(note)) > 0),
    -- an administrator may leave the approved transitions, with the reason
    override_reason varchar(500)  check (override_reason is null or length(btrim(override_reason)) > 0),
    constraint case_status_history_to_known check (to_status in (
        'NEW',
        'ASSIGNED',
        'UNDER_STUDY',
        'SETTLEMENT_TALKS',
        'DRAFTING',
        'AWAITING_FILING',
        'FILED',
        'AWAITING_SERVICE',
        'ACTIVE',
        'ADJOURNED',
        'AWAITING_BRIEF',
        'AWAITING_DOCUMENTS',
        'REFERRED_TO_EXPERT',
        'AWAITING_EXPERT_REPORT',
        'REFERRED_TO_INVESTIGATION',
        'RESERVED_FOR_JUDGMENT',
        'JUDGMENT_POSTPONED',
        'REOPENED_FOR_PLEADING',
        'STAYED_PENDING',
        'STAYED_BY_AGREEMENT',
        'STAYED_AS_PENALTY',
        'INTERRUPTED',
        'STRUCK_OFF',
        'TRANSFERRED',
        'CONSOLIDATED',
        'JUDGMENT_ISSUED',
        'APPEAL_WINDOW',
        'APPEALED',
        'FINAL_JUDGMENT',
        'UNDER_EXECUTION',
        'EXECUTED',
        'SETTLED',
        'ABANDONED',
        'DEEMED_VOID',
        'LAPSED',
        'ARCHIVED')),
    constraint case_status_history_from_known check (from_status is null or from_status in (
        'NEW',
        'ASSIGNED',
        'UNDER_STUDY',
        'SETTLEMENT_TALKS',
        'DRAFTING',
        'AWAITING_FILING',
        'FILED',
        'AWAITING_SERVICE',
        'ACTIVE',
        'ADJOURNED',
        'AWAITING_BRIEF',
        'AWAITING_DOCUMENTS',
        'REFERRED_TO_EXPERT',
        'AWAITING_EXPERT_REPORT',
        'REFERRED_TO_INVESTIGATION',
        'RESERVED_FOR_JUDGMENT',
        'JUDGMENT_POSTPONED',
        'REOPENED_FOR_PLEADING',
        'STAYED_PENDING',
        'STAYED_BY_AGREEMENT',
        'STAYED_AS_PENALTY',
        'INTERRUPTED',
        'STRUCK_OFF',
        'TRANSFERRED',
        'CONSOLIDATED',
        'JUDGMENT_ISSUED',
        'APPEAL_WINDOW',
        'APPEALED',
        'FINAL_JUDGMENT',
        'UNDER_EXECUTION',
        'EXECUTED',
        'SETTLED',
        'ABANDONED',
        'DEEMED_VOID',
        'LAPSED',
        'ARCHIVED'))
);
create index case_status_history_case on case_status_history (case_id, changed_at desc);

create function case_status_history_is_history() returns trigger language plpgsql as $$
begin
    raise exception 'case_status_history rows are never changed or removed';
end $$;
create trigger case_status_history_guard before update or delete on case_status_history
    for each row execute function case_status_history_is_history();

-- Owner decision: "inadmissible" (عدم قبول) and "no jurisdiction" (عدم اختصاص) are outcomes of their own, apart from "dismissed".
alter table judgment drop constraint judgment_outcome_known;
alter table judgment add constraint judgment_outcome_known
    check (outcome in ('IN_FAVOUR', 'AGAINST', 'PARTIAL', 'DISMISSED', 'INADMISSIBLE', 'NO_JURISDICTION', 'OTHER'));
