-- LD-064 (R6): complaints filed by the authority with the Public Prosecution (program document, second part): submission,
-- respondents, investigation sessions and prosecution requests, documents, the preservation decision with the authority's
-- grievance decision, closure, and a referral kept as a draft. No grievance period is calculated and no referral opens a case:
-- the legal period and the owner's decisions those need do not exist yet. Additive only; nothing is deleted.

create table complaint (
    id                  uuid          primary key default gen_random_uuid(),
    number_seq          bigint        generated always as identity,
    prosecution_number  varchar(64),
    prosecution_year    integer       constraint complaint_year_range check (prosecution_year between 1900 and 2100),
    prosecution         varchar(200)  not null constraint complaint_prosecution_visible check (length(btrim(prosecution)) > 0),
    submitted_on        date          not null,
    incident_summary    varchar(4000) not null constraint complaint_summary_visible check (length(btrim(incident_summary)) > 0),
    incident_on         date          not null,
    legal_qualification varchar(2000) not null constraint complaint_qualification_visible check (length(btrim(legal_qualification)) > 0),
    researcher_id       uuid          not null references app_user (id),
    status              varchar(24)   not null default 'SUBMITTED' constraint complaint_status_known
                        check (status in ('SUBMITTED', 'UNDER_INVESTIGATION', 'ARCHIVED', 'CLOSED')),
    version             bigint        not null default 0,
    created_at          timestamptz   not null default now(),
    created_by          uuid          not null,
    updated_at          timestamptz   not null default now(),
    updated_by          uuid          not null
);
create unique index complaint_number_uq on complaint (number_seq);
create index complaint_researcher on complaint (researcher_id);
create index complaint_status on complaint (status, submitted_on);

create table complaint_respondent (
    id             uuid          primary key default gen_random_uuid(),
    complaint_id   uuid          not null references complaint (id),
    name           varchar(500)  not null constraint complaint_respondent_name_visible check (length(btrim(name)) > 0),
    kind           varchar(8)    not null constraint complaint_respondent_kind_known check (kind in ('PERSON', 'ENTITY')),
    identifier     varchar(64),
    removed_reason varchar(1000),
    created_at     timestamptz   not null default now(),
    created_by     uuid          not null
);
create index complaint_respondent_complaint on complaint_respondent (complaint_id);

-- People given access besides the responsible researcher, the person who recorded it and the legal affairs manager.
create table complaint_access (
    complaint_id uuid        not null references complaint (id),
    user_id      uuid        not null references app_user (id),
    granted_at   timestamptz not null default now(),
    granted_by   uuid        not null,
    revoked_at   timestamptz,
    revoked_by   uuid,
    primary key (complaint_id, user_id)
);

create table complaint_status_history (
    id           bigint generated always as identity primary key,
    complaint_id uuid        not null references complaint (id),
    from_status  varchar(24),
    to_status    varchar(24) not null,
    changed_at   timestamptz not null default now(),
    changed_by   uuid        not null
);
create index complaint_status_history_complaint on complaint_status_history (complaint_id, id);

create table complaint_session (
    id              uuid          primary key default gen_random_uuid(),
    complaint_id    uuid          not null references complaint (id),
    held_on         date          not null,
    attendees       varchar(1000) not null,
    proceedings     varchar(4000) not null,
    next_on         date,
    required_before varchar(2000),
    created_at      timestamptz   not null default now(),
    created_by      uuid          not null,
    constraint complaint_session_next_after check (next_on is null or next_on > held_on)
);
create index complaint_session_complaint on complaint_session (complaint_id, held_on);

create table complaint_request (
    id            uuid          primary key default gen_random_uuid(),
    complaint_id  uuid          not null references complaint (id),
    kind          varchar(20)   not null constraint complaint_request_kind_known
                  check (kind in ('DOCUMENTS', 'TECHNICAL_REPORT', 'WITNESSES', 'OTHER')),
    description   varchar(2000) not null,
    requested_on  date          not null,
    responded_on  date,
    response_note varchar(2000),
    version       bigint        not null default 0,
    created_at    timestamptz   not null default now(),
    created_by    uuid          not null,
    constraint complaint_request_response_after check (responded_on is null or responded_on >= requested_on)
);
create index complaint_request_complaint on complaint_request (complaint_id, requested_on);

-- A complaint's own documents: they are not case documents and are reached only through the complaint.
create table complaint_document (
    id           uuid         primary key default gen_random_uuid(),
    complaint_id uuid         not null references complaint (id),
    category     varchar(20)  not null constraint complaint_document_category_known
                 check (category in ('COMPLAINT_COPY', 'ATTACHMENT', 'MEMO', 'DECISION_COPY')),
    title        varchar(200) not null,
    file_name    varchar(255) not null,
    media_type   varchar(100) not null,
    size_bytes   integer      not null constraint complaint_document_size_range check (size_bytes between 1 and 10485760),
    sha256       char(64)     not null,
    content      bytea        not null,
    created_at   timestamptz  not null default now(),
    created_by   uuid         not null,
    constraint complaint_document_complaint_uq unique (id, complaint_id)
);
create index complaint_document_complaint on complaint_document (complaint_id);

create table complaint_archive_decision (
    complaint_id         uuid          primary key references complaint (id),
    reason               varchar(2000) not null,
    decided_on           date          not null,
    authority_knew_on    date          not null,
    decision_document_id uuid          not null,
    recorded_at          timestamptz   not null default now(),
    recorded_by          uuid          not null,
    constraint complaint_archive_knew_after check (authority_knew_on >= decided_on),
    constraint complaint_archive_document foreign key (decision_document_id, complaint_id)
        references complaint_document (id, complaint_id)
);

create table complaint_grievance_decision (
    complaint_id  uuid          primary key references complaint_archive_decision (complaint_id),
    decision      varchar(16)   not null constraint complaint_grievance_known check (decision in ('GRIEVANCE', 'NO_GRIEVANCE')),
    reason        varchar(2000),
    approver_name varchar(200),
    decided_on    date          not null,
    recorded_at   timestamptz   not null default now(),
    recorded_by   uuid          not null,
    constraint complaint_no_grievance_complete check (decision <> 'NO_GRIEVANCE' or (reason is not null and approver_name is not null))
);

-- What the prosecution's referral said. It opens no case and changes no status.
create table complaint_referral_draft (
    complaint_id      uuid          primary key references complaint (id),
    referred_on       date,
    court_id          uuid          references court (id),
    court_case_number varchar(32),
    charges           varchar(4000),
    version           bigint        not null default 0,
    updated_at        timestamptz   not null default now(),
    updated_by        uuid          not null
);

-- A preserved complaint closes only after a recorded decision not to file a grievance, for every writer. Closure after the
-- grievance period elapses needs that period, which is not approved yet. A closed complaint stays closed.
create function complaint_status_guard() returns trigger language plpgsql as $$
begin
    if old.status = 'CLOSED' and new.status <> 'CLOSED' then
        raise exception 'a closed complaint is not reopened';
    end if;
    if new.status = 'CLOSED' and old.status <> 'CLOSED' and (old.status <> 'ARCHIVED' or not exists (
            select 1 from complaint_grievance_decision g where g.complaint_id = new.id and g.decision = 'NO_GRIEVANCE')) then
        raise exception 'the complaint cannot be closed yet';
    end if;
    return new;
end $$;
create trigger complaint_status_guard before update of status on complaint
    for each row execute function complaint_status_guard();

create function complaint_no_delete() returns trigger language plpgsql as $$
begin
    raise exception '% rows are not deleted', tg_table_name;
end $$;
create trigger complaint_no_delete before delete on complaint for each row execute function complaint_no_delete();
create trigger complaint_no_delete before delete on complaint_respondent for each row execute function complaint_no_delete();
create trigger complaint_no_delete before delete on complaint_session for each row execute function complaint_no_delete();
create trigger complaint_no_delete before delete on complaint_request for each row execute function complaint_no_delete();
create trigger complaint_no_delete before delete on complaint_document for each row execute function complaint_no_delete();
create trigger complaint_no_delete before delete on complaint_archive_decision for each row execute function complaint_no_delete();
create trigger complaint_no_delete before delete on complaint_grievance_decision for each row execute function complaint_no_delete();
create trigger complaint_history_append_only before update or delete on complaint_status_history
    for each row execute function complaint_no_delete();
