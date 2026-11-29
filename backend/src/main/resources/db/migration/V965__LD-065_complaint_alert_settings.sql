-- LD-065 (R6): the configurable periods of the complaint alerts (program document, second part): before an investigation
-- session, an unanswered prosecution request and an investigation with no recorded activity. No default is seeded: until
-- somebody sets a period that alert is off. The grievance alerts need an approved grievance period and are not here.
create table complaint_alert_setting (
    id                     boolean     primary key default true constraint complaint_alert_setting_single check (id),
    session_days_before    integer     constraint complaint_alert_session_range check (session_days_before between 1 and 365),
    unanswered_after_days  integer     constraint complaint_alert_unanswered_range check (unanswered_after_days between 1 and 365),
    inactivity_after_days  integer     constraint complaint_alert_inactivity_range check (inactivity_after_days between 1 and 3650),
    updated_at             timestamptz not null default now(),
    updated_by             uuid        not null
);
