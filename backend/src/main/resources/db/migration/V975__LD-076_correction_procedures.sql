-- LD-076: the corrections only an administrator may make. No rule is switched off: each one is a named procedure that the
-- application runs with a reason and a confirmation, and what it changes is logged in admin_change_log.

-- 1. A case may start at an appeal or a cassation when the earlier stages were never recorded in the system; the stage says so.
alter table proceeding add column earlier_stages_unrecorded boolean not null default false;
alter table proceeding drop constraint proceeding_parent_by_stage;
alter table proceeding add constraint proceeding_parent_by_stage check (
    (stage = 'FIRST_INSTANCE' and parent_proceeding_id is null and not earlier_stages_unrecorded)
    or (stage <> 'FIRST_INSTANCE' and (parent_proceeding_id is not null or earlier_stages_unrecorded))
    and not (parent_proceeding_id is not null and earlier_stages_unrecorded));

-- 2. The frozen judgment: the guard stays for every writer, except the one correction procedure, which names the judgment it
-- corrects for the length of its own transaction. The judgment itself, its proceeding and its existence never change.
create or replace function post_judgment_guard() returns trigger language plpgsql as $$
begin
    if exists (select 1 from judgment_procedural p where p.judgment_id = old.id) then
        if tg_op = 'UPDATE' and current_setting('lawdesk.judgment_correction', true) = old.id::text
           and new.id = old.id and new.proceeding_id = old.proceeding_id then
            return new;
        end if;
        if tg_op = 'DELETE'
           or new.id is distinct from old.id
           or new.proceeding_id is distinct from old.proceeding_id
           or new.judgment_date is distinct from old.judgment_date
           or new.outcome is distinct from old.outcome
           or new.final is distinct from old.final
           or new.appeal_deadline_id is distinct from old.appeal_deadline_id then
            raise exception 'the judgment has a post-judgment record' using errcode = 'LD001';
        end if;
    end if;
    if tg_op = 'DELETE' then
        return old;
    end if;
    return new;
end $$;

-- 3. A party taken off a case keeps the reason; the record of it already stays (case_party_departed is append-only).
alter table case_party_departed add column left_reason varchar(500);

-- 4. A notice to the researcher of a case when an administrator corrects its judgment is a notification type of its own; the
-- type list lives in the application.
