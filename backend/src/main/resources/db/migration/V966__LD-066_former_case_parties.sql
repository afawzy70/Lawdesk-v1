-- LD-066: a party that leaves a case keeps a record of its time on it. Additive only; nothing is backfilled, so parties
-- removed before this change appear only in the case timeline, as before.
create table case_party_departed (
    id         uuid         primary key default gen_random_uuid(),
    case_id    uuid         not null references legal_case (id),
    party_id   uuid         not null references party (id),
    party_name varchar(200) not null,
    role       varchar(16)  not null check (role in ('CLIENT', 'OPPONENT', 'OTHER')),
    side       varchar(16)  check (side in ('PLAINTIFF', 'DEFENDANT')),
    joined_at  timestamptz  not null,
    joined_by  uuid         not null,
    left_at    timestamptz  not null default now(),
    left_by    uuid         not null
);
create index case_party_departed_case on case_party_departed (case_id, left_at);

create function case_party_departed_is_append_only() returns trigger language plpgsql as $$
begin
    raise exception 'case_party_departed is append-only';
end $$;
create trigger case_party_departed_no_change before update or delete on case_party_departed
    for each row execute function case_party_departed_is_append_only();
