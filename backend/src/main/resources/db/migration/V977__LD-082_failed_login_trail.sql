-- LD-082: a refused sign-in records what was typed as the user name and the address it came from, also when no such
-- account exists, so repeated guessing can be traced. A password is never recorded. Both columns are empty for every
-- other event and for the events already stored.
alter table audit_event add column attempted_login varchar(128);
alter table audit_event add column client_address varchar(64);
