from lib import *
print(run('lawdesk_owner',"revoke delete on lawdesk.app_role from lawdesk_dml"))
print('rerun', run('postgres',script('ownership.sql')))
print('dml delete after rerun (expect False):', run('postgres',"select has_table_privilege('lawdesk_dml','lawdesk.app_role','DELETE')"))
# simulate restore of an old dump: objects owned by app again
print(run('postgres',"alter table lawdesk.app_role owner to lawdesk_app"))
print('rerun after old-dump', run('postgres',script('ownership.sql')))
print('owner now', run('postgres',"select tableowner from pg_tables where tablename='app_role' and schemaname='lawdesk'"))
print('dml delete after old-dump transfer (rights re-granted?):', run('postgres',"select has_table_privilege('lawdesk_dml','lawdesk.app_role','DELETE')"))
print('operator login', run('postgres',"set lawdesk.operator_login='op_qa'; "+script('operator-login.sql')))
c=conn('op_qa'); cur=c.cursor()
for s in ["select 1 from lawdesk.app_user limit 1","create temp table z(a int)","set role lawdesk_owner"]:
    try: cur.execute(s); print('!!!',s)
    except Exception as e: print('   ',s,'=>',e.pgcode); c.rollback() if not c.autocommit else None
