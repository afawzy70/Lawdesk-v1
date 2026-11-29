-- LD-060 judicial circuits of the courts (owner-supplied dataset "Kuwait courts and judicial circuits 2026-2027").
-- Additive only: three new tables, no existing table or row is touched. A circuit is not a court: it belongs to one court
-- (court.level says which worksheet it came from) and is identified by a natural key that includes the source year,
-- worksheet, type, number, location and name, so circuits that merely share a number are never merged.
-- The data are a supplied dataset, not independently verified official information; missing values stay NULL.
create table court_circuit (
    id              uuid primary key default gen_random_uuid(),
    court_id        uuid         not null references court (id),
    natural_key     varchar(600) not null constraint court_circuit_natural_key_unique unique,
    source_year     varchar(9)   not null constraint court_circuit_source_year_format check (source_year ~ '^[0-9]{4}-[0-9]{4}$'),
    source_sheet    varchar(100) not null,
    -- Worksheet row number in the workbook, and the "م" sequence of the sheet.
    source_row      integer      not null constraint court_circuit_source_row_positive check (source_row >= 1),
    source_seq      integer,
    circuit_type    varchar(100) not null constraint court_circuit_type_visible check (length(btrim(circuit_type)) > 0),
    circuit_number  integer      not null constraint court_circuit_number_positive check (circuit_number >= 1),
    name_ar         varchar(300) not null constraint court_circuit_name_visible check (length(btrim(name_ar)) > 0),
    -- The location column exactly as written, and the governorate only when it is a known one.
    location_ar     varchar(200),
    governorate     varchar(100),
    venue_hall      varchar(300),
    sitting_days    varchar(300),
    bench_formation varchar(50),
    member_count    integer constraint court_circuit_members_range check (member_count is null or member_count between 1 and 99),
    notes           varchar(2000),
    -- Arabic-normalised text the search runs on (alef/ya/ta marbuta variants, diacritics and tatweel removed).
    search_text     text         not null,
    -- Hash of the descriptive fields as last imported: a stored row that no longer matches it was edited outside the import.
    content_hash    char(64)     not null,
    active          boolean      not null default true,
    last_import_run_id uuid,
    version         bigint       not null default 0,
    created_at      timestamptz  not null default now(),
    created_by      uuid         not null,
    updated_at      timestamptz  not null default now(),
    updated_by      uuid         not null,
    constraint court_circuit_text_visible check (
        (location_ar is null or length(btrim(location_ar)) > 0) and (venue_hall is null or length(btrim(venue_hall)) > 0)
        and (sitting_days is null or length(btrim(sitting_days)) > 0) and (notes is null or length(btrim(notes)) > 0))
);

create index court_circuit_court on court_circuit (court_id, circuit_type, circuit_number);
create index court_circuit_governorate on court_circuit (governorate) where governorate is not null;
create index court_circuit_source on court_circuit (source_year, source_sheet, source_row);

-- One row per dry run or applied import: the counts and the reconciliation report stay readable afterwards.
create table court_circuit_import_run (
    id               uuid primary key default gen_random_uuid(),
    mode             varchar(10)  not null constraint court_circuit_import_mode check (mode in ('DRY_RUN', 'APPLY')),
    source_year      varchar(9)   not null,
    file_name        varchar(255),
    file_sha256      char(64)     not null,
    mapping          text         not null default '{}',
    total_rows       integer      not null,
    circuits_inserted   integer   not null,
    circuits_updated    integer   not null,
    circuits_unchanged  integer   not null,
    circuits_conflicted integer   not null,
    circuits_rejected   integer   not null,
    courts_created      integer   not null,
    courts_matched      integer   not null,
    courts_conflicted   integer   not null,
    dry_run_id       uuid references court_circuit_import_run (id),
    report           text         not null,
    actor_id         uuid         not null,
    actor_username   varchar(64)  not null,
    created_at       timestamptz  not null default now()
);

alter table court_circuit add constraint court_circuit_import_run_fk
    foreign key (last_import_run_id) references court_circuit_import_run (id);

-- The circuit chosen for a proceeding; a proceeding without a row simply has no circuit recorded.
create table proceeding_circuit (
    proceeding_id uuid primary key references proceeding (id),
    circuit_id    uuid        not null references court_circuit (id),
    created_at    timestamptz not null default now(),
    created_by    uuid        not null
);
create index proceeding_circuit_circuit on proceeding_circuit (circuit_id);

-- A circuit chosen for a proceeding must belong to the proceeding's court.
create function proceeding_circuit_same_court() returns trigger language plpgsql as $$
begin
    if (select court_id from proceeding where id = new.proceeding_id)
       is distinct from (select court_id from court_circuit where id = new.circuit_id) then
        raise exception 'the circuit belongs to another court than the proceeding' using errcode = 'check_violation';
    end if;
    return new;
end
$$;
create trigger proceeding_circuit_same_court before insert or update on proceeding_circuit
    for each row execute function proceeding_circuit_same_court();
