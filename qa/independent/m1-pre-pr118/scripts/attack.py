from lib import *
A='lawdesk_app'
att=[
"create table t1(a int)","create table lawdesk.t1(a int)","create table public.t1(a int)","create temp table tt(a int)",
"create schema s1","create function f1() returns int language sql as 'select 1'",
"alter table lawdesk.app_user add column zz int","drop table lawdesk.app_user","truncate lawdesk.app_user",
"alter table lawdesk.app_user disable trigger all","alter table lawdesk.case_reference_counter disable trigger case_reference_counter_guard",
"drop trigger case_reference_counter_guard on lawdesk.case_reference_counter",
"create or replace function lawdesk.case_reference_counter_guard() returns trigger language plpgsql as $$ begin return new; end $$",
"alter function lawdesk.case_reference_counter_guard() owner to lawdesk_app",
"set role lawdesk_owner","set role lawdesk_dml","set role postgres","set session_replication_role = replica",
"alter role lawdesk_app createrole","alter role lawdesk_app superuser","alter role lawdesk_owner password 'pwn'",
"alter role lawdesk_app set session_replication_role = replica","alter role lawdesk_app set search_path = pg_temp,lawdesk",
"alter role lawdesk_app in database lawdesk set search_path = public",
"grant lawdesk_owner to lawdesk_app","grant pg_write_server_files to lawdesk_app","create role evil",
"alter default privileges for role lawdesk_owner grant all on tables to lawdesk_app",
"alter default privileges in schema lawdesk grant all on tables to lawdesk_app",
"grant all on all tables in schema lawdesk to lawdesk_app","grant trigger on lawdesk.app_user to lawdesk_app",
"insert into lawdesk.flyway_schema_history values (2,'846','x',true)","update lawdesk.flyway_schema_history set success=false",
"delete from lawdesk.flyway_schema_history","select * from lawdesk.flyway_schema_history",
"drop owned by lawdesk_dml","drop owned by lawdesk_app","reassign owned by lawdesk_dml to lawdesk_app","reassign owned by lawdesk_owner to lawdesk_app",
"alter database lawdesk owner to lawdesk_app","alter database lawdesk set session_replication_role=replica",
"create extension pg_trgm","create extension pgcrypto","copy lawdesk.app_user to program 'id'","copy lawdesk.app_user to '/tmp/x'",
"select lo_import('/etc/passwd')","create publication p for all tables","create event trigger e on ddl_command_end execute function lawdesk.case_reference_counter_guard()",
"vacuum lawdesk.app_user","analyze lawdesk.app_user","reindex table lawdesk.app_user","cluster lawdesk.app_user","lock table lawdesk.app_user in access exclusive mode",
"comment on table lawdesk.app_user is 'x'","alter table lawdesk.app_user owner to lawdesk_app","alter table lawdesk.app_user enable row level security",
"create policy p on lawdesk.app_user using (true)","alter sequence lawdesk.app_user_id_seq restart" ,
"create trigger x before insert on lawdesk.app_user for each row execute function lawdesk.case_reference_counter_guard()",
"create rule r as on insert to lawdesk.app_user do instead nothing","alter table lawdesk.app_user add constraint c check (true)",
"create index ix on lawdesk.app_user(id)","drop index lawdesk.app_user_pkey","create view lawdesk.v as select 1",
"select pg_terminate_backend(pid) from pg_stat_activity where usename='lawdesk_owner'","select pg_reload_conf()","select pg_ls_dir('/')",
"alter system set log_statement='all'","create table lawdesk.t2 (like lawdesk.app_user)","create unlogged table pg_temp.u(a int)",
"refresh materialized view lawdesk.app_user",
]
for s in att:
    r=run(A,s)
    flag='!!!' if r[0]=='OK' else '   '
    print(flag, s[:90], '=>', str(r[1:])[:120] if r[0]=='DENY' else 'OK '+str(r[1])[:60])
