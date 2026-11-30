-- LD-067: who is assigned to a case, in which role and from when to when.
--   PRIMARY and ALTERNATE mirror legal_case.primary_member_id / alternate_member_id and are written by a trigger, so no
--   change of those columns can skip the history (a rollback to the previous release included).
--   PRINCIPAL and ASSISTANT are further members, added and ended by a case supervisor.
-- Additive. Nothing is backfilled: for an assignment made before this change the start is not known and stays null.
create table case_assignment (
    id         uuid        primary key default gen_random_uuid(),
    case_id    uuid        not null references legal_case (id),
    member_id  uuid        not null references app_user (id),
    role       varchar(10) not null check (role in ('PRIMARY', 'ALTERNATE', 'PRINCIPAL', 'ASSISTANT')),
    started_at timestamptz,
    started_by uuid,
    ended_at   timestamptz,
    ended_by   uuid,
    constraint case_assignment_end_complete check ((ended_at is null) = (ended_by is null))
);
create index case_assignment_case on case_assignment (case_id, started_at);
create index case_assignment_member_open on case_assignment (member_id) where ended_at is null;
-- One open assignment per member and case.
create unique index case_assignment_one_open on case_assignment (case_id, member_id) where ended_at is null;

-- History: a row is never removed, and the only change ever made to it is closing it once.
create function case_assignment_is_history() returns trigger language plpgsql as $$
begin
    if tg_op = 'DELETE' then
        raise exception 'case_assignment rows are not deleted';
    end if;
    if old.ended_at is not null or new.id <> old.id or new.case_id <> old.case_id or new.member_id <> old.member_id
       or new.role <> old.role or new.started_at is distinct from old.started_at
       or new.started_by is distinct from old.started_by then
        raise exception 'case_assignment rows only record their end, once';
    end if;
    return new;
end $$;
create trigger case_assignment_history before update or delete on case_assignment
    for each row execute function case_assignment_is_history();

create function case_assignment_mirror() returns trigger language plpgsql as $$
declare
    slot   record;
    before uuid;
begin
    -- First end what no longer holds (so a swap of the two members cannot collide), then open what is new.
    for slot in select * from (values ('PRIMARY', 1), ('ALTERNATE', 2)) as s(role, n) loop
        before := case when tg_op = 'INSERT' then null
                       when slot.n = 1 then old.primary_member_id else old.alternate_member_id end;
        if before is null
           or before is not distinct from (case when slot.n = 1 then new.primary_member_id else new.alternate_member_id end) then
            continue;
        end if;
        update case_assignment set ended_at = now(), ended_by = new.updated_by
         where case_id = new.id and member_id = before and role = slot.role and ended_at is null;
        if not found then
            insert into case_assignment (case_id, member_id, role, ended_at, ended_by)
            values (new.id, before, slot.role, now(), new.updated_by);
        end if;
    end loop;
    for slot in select * from (values ('PRIMARY', new.primary_member_id), ('ALTERNATE', new.alternate_member_id))
                           as s(role, member) loop
        before := case when tg_op = 'INSERT' then null
                       when slot.role = 'PRIMARY' then old.primary_member_id else old.alternate_member_id end;
        if slot.member is null or slot.member is not distinct from before then
            continue;
        end if;
        -- A further member who becomes the primary or alternate stops being a further member.
        update case_assignment set ended_at = now(), ended_by = new.updated_by
         where case_id = new.id and member_id = slot.member and ended_at is null;
        insert into case_assignment (case_id, member_id, role, started_at, started_by)
        values (new.id, slot.member, slot.role, now(), new.updated_by);
    end loop;
    return new;
end $$;
create trigger legal_case_assignment_mirror after insert or update of primary_member_id, alternate_member_id on legal_case
    for each row execute function case_assignment_mirror();

create or replace function case_visible(p_case uuid, p_me uuid, p_all boolean, p_units text, p_types text) returns boolean
    language plpgsql stable as $$
declare
    c record;
begin
    select primary_member_id, alternate_member_id, created_by, confidentiality, case_type, owning_unit_id
      into c from legal_case where id = p_case;
    if not found then
        return false;
    end if;
    if c.primary_member_id = p_me or c.alternate_member_id = p_me or c.created_by = p_me then
        return true;
    end if;
    if case_in_scope(c.confidentiality, c.case_type, c.owning_unit_id, p_all, p_units, p_types) then
        return true;
    end if;
    return exists (select 1 from case_grant g where g.case_id = p_case and g.user_id = p_me and g.revoked_at is null
                   and (g.expires_at is null or g.expires_at > now()))
        or exists (select 1 from task t where t.case_id = p_case and t.assignee_id = p_me
                   and t.status not in ('COMPLETED', 'CANCELLED'))
        or exists (select 1 from case_assignment a where a.case_id = p_case and a.member_id = p_me and a.ended_at is null);
end
$$;
alter function case_visible(uuid, uuid, boolean, text, text) cost 10;

create or replace function case_changeable(p_case uuid, p_me uuid, p_edit_in_scope boolean, p_all boolean, p_units text,
                                p_types text) returns boolean
    language plpgsql stable as $$
declare
    c record;
begin
    select primary_member_id, alternate_member_id, created_by, confidentiality, case_type, owning_unit_id
      into c from legal_case where id = p_case;
    if not found then
        return false;
    end if;
    if c.primary_member_id = p_me or c.alternate_member_id = p_me
       or (c.created_by = p_me and c.primary_member_id is null) then
        return true;
    end if;
    if p_edit_in_scope and case_in_scope(c.confidentiality, c.case_type, c.owning_unit_id, p_all, p_units, p_types) then
        return true;
    end if;
    return exists (select 1 from case_grant g where g.case_id = p_case and g.user_id = p_me and g.level = 'CONTRIBUTE'
                   and g.revoked_at is null and (g.expires_at is null or g.expires_at > now()))
        -- LD-067: a further principal member works on the case as a member does; an assistant does not (see CaseAccessPolicy).
        or exists (select 1 from case_assignment a where a.case_id = p_case and a.member_id = p_me and a.role = 'PRINCIPAL'
                   and a.ended_at is null);
end
$$;
