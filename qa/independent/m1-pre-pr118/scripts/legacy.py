from lib import *
c=conn('postgres','postgres'); cur=c.cursor()
cur.execute("drop database if exists lawdesk"); cur.execute("create database lawdesk")
cur.execute("create role lawdesk_app login nosuperuser nocreatedb nocreaterole noreplication nobypassrls")
c.close()
# old app-role.sql minus psql metas
c=conn('postgres','lawdesk'); cur=c.cursor()
cur.execute("""REVOKE ALL ON DATABASE lawdesk FROM PUBLIC; GRANT CONNECT, TEMPORARY ON DATABASE lawdesk TO lawdesk_app;
REVOKE ALL ON SCHEMA public FROM PUBLIC; CREATE SCHEMA IF NOT EXISTS lawdesk AUTHORIZATION lawdesk_app;
ALTER ROLE lawdesk_app SET search_path = lawdesk;""")
c.close()
apply_migs('lawdesk_app', migrations(845))
print('legacy built; tables:', run('postgres',"select count(*) from pg_tables where schemaname='lawdesk'"))
