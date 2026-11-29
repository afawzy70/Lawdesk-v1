from lib import *
audit=open('verify119.sql').read()
D=[
("db owned by app","alter database lawdesk owner to lawdesk_app"),
("col UPDATE on flyway hist","grant update (version) on lawdesk.flyway_schema_history to lawdesk_app"),
("col INSERT on flyway hist to dml","grant insert (version,description) on lawdesk.flyway_schema_history to lawdesk_dml"),
("default acl TRUNCATE for dml","alter default privileges for role lawdesk_owner in schema lawdesk grant truncate on tables to lawdesk_dml"),
("default acl app as grantor-role","alter default privileges for role lawdesk_owner in schema lawdesk grant all on tables to lawdesk_app"),
("db-specific stored setting","alter role lawdesk_app in database lawdesk set search_path = public"),
("role-wide stored extra","alter role lawdesk_app set statement_timeout = 0"),
("legal login","alter role lawdesk_legal login"),
("operator extra member of dml-owner-like","create role evil login; grant lawdesk_owner to evil; grant lawdesk_operator to evil"),
("SECDEF fn exec by public","create function lawdesk.sd() returns int language sql security definer as 'select 1'; alter function lawdesk.sd() owner to lawdesk_owner"),
("SECDEF fn exec by public (revoked from public, granted none)","create function lawdesk.sd() returns int language sql security definer as 'select 1'; revoke execute on function lawdesk.sd() from public"),
("fn owned by app","create function lawdesk.f9() returns int language sql as 'select 1'; alter function lawdesk.f9() owner to lawdesk_app"),
("event trigger","create event trigger ev on ddl_command_end execute function lawdesk.case_reference_counter_guard()"),
("table with RLS bypass not an issue: policy none","alter table lawdesk.app_user disable trigger all"),
("trigger disabled on counter","alter table lawdesk.case_reference_counter disable trigger case_reference_counter_guard"),
("counter trigger dropped","drop trigger case_reference_counter_guard on lawdesk.case_reference_counter"),
("public schema CREATE for public","grant create on schema public to public"),
("lawdesk_app granted TEMPORARY via PUBLIC","grant temporary on database lawdesk to public"),
("dml member of pg_read_all_data","grant pg_read_all_data to lawdesk_dml"),
("app can SET ROLE owner","grant lawdesk_owner to lawdesk_app with set true"),
("owner superuser","alter role lawdesk_owner superuser"),
("view owned by app","create view lawdesk.vv as select 1; alter view lawdesk.vv owner to lawdesk_app"),
("seq grant option","grant usage on all sequences in schema lawdesk to lawdesk_app with grant option"),
("dml has UPDATE on history","grant update on lawdesk.flyway_schema_history to lawdesk_dml"),
("foreign data wrapper usage","create foreign data wrapper w; grant usage on foreign data wrapper w to lawdesk_app"),
("type owned by app","create type lawdesk.ty as enum('a'); alter type lawdesk.ty owner to lawdesk_app"),
("large object owned by app","select lo_create(7777); alter large object 7777 owner to lawdesk_app"),
("lang usage plpython-like: language grant","grant usage on language plpgsql to lawdesk_app"),
("tablespace create","grant create on tablespace pg_default to lawdesk_app"),
("default privs for role app","alter default privileges for role lawdesk_app in schema lawdesk grant all on tables to public"),
("sequence owned by app","create sequence lawdesk.sq; alter sequence lawdesk.sq owner to lawdesk_app"),
("app owns an object in public","create table public.zz(a int); alter table public.zz owner to lawdesk_app"),
("schema ACL app CREATE via grant","grant create on schema lawdesk to lawdesk_app"),
("extension in lawdesk schema untracked","create extension if not exists pg_trgm schema lawdesk"),
]
for name,sql in D:
    c=conn('postgres','lawdesk',ac=False); cur=c.cursor()
    try:
        cur.execute(sql)
        try:
            cur.execute(audit.replace('BEGIN TRANSACTION READ ONLY;','').replace('ROLLBACK;',''))
            rows=cur.fetchall(); bad=[r[0] for r in rows if not r[1]]
            res=('caught: '+'; '.join(bad)[:110]) if bad else 'MISSED (all %d checks pass)'%len(rows)
        except Exception as e:
            res='ERROR '+str(e).splitlines()[0][:110]
    except Exception as e: res='setup err '+str(e).splitlines()[0][:80]
    c.rollback(); c.close()
    print(('!!! ' if res.startswith('MISSED') else '    ')+name,'=>',res)
