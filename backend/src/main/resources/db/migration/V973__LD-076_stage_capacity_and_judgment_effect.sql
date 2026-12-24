-- LD-076: the capacity of the authority belongs to the stage, not to the case, and a judgment records its effect on the authority.
-- Additive: nothing is dropped; the case-level position stays as it was and the first-instance stage takes it over.
alter table proceeding add column authority_capacities text[];
alter table proceeding add constraint proceeding_authority_capacities_known check (
    authority_capacities is null or (
        cardinality(authority_capacities) between 1 and (case stage when 'APPEAL' then 2 else 1 end)
        and authority_capacities <@ (case stage
            when 'FIRST_INSTANCE' then array['PLAINTIFF', 'DEFENDANT', 'INTERVENER']
            when 'APPEAL' then array['APPELLANT', 'APPELLEE']
            when 'CASSATION' then array['PETITIONER', 'RESPONDENT']
            else array[]::text[] end)));

-- Where the position was recorded on the case, the first-instance stage takes it.
update proceeding p set authority_capacities = array[c.authority_position]
    from legal_case c
    where p.case_id = c.id and p.stage = 'FIRST_INSTANCE' and c.authority_position in ('PLAINTIFF', 'DEFENDANT');

-- The effect of the judgment on the authority; null on judgments recorded before this field existed (undetermined).
alter table judgment add column effect_on_authority varchar(16)
    constraint judgment_effect_known check (effect_on_authority in ('FULLY_FOR', 'FULLY_AGAINST', 'PARTLY_AGAINST'));
