from lib2 import *
import uuid
db='m1s1o'
o=conn('lawdesk_owner',db); cur=o.cursor(); cur.execute("set search_path=lawdesk")
cur.execute("select id from judgment j where exists(select 1 from judgment_procedural where judgment_id=j.id)"); j1=cur.fetchone()[0]
cur.execute("select case_id from proceeding p join judgment j on j.proceeding_id=p.id where j.id=%s",(j1,)); case=cur.fetchone()[0]
U=str(uuid.uuid4())
cur.execute("insert into deadline (case_id,source_type,action,calc_status,created_by,updated_by) values (%s,'JUDGMENT','x','MANUAL',%s,%s) returning id",(case,U,U)) if False else None
try:
    cur.execute("insert into deadline (case_id,source_type,source_id,action,calc_status,due_on,created_by,updated_by) values (%s,'JUDGMENT',%s,'APPEAL','MANUAL','2026-04-01',%s,%s) returning id",(case,j1,U,U)); d=cur.fetchone()[0]
except Exception as e: print('deadline insert err',str(e).splitlines()[0][:150]); d=None
a=conn('lawdesk_app',db); a.autocommit=True; ac=a.cursor(); ac.execute("set search_path=lawdesk")
if d:
    try: ac.execute("update judgment set appeal_deadline_id=%s where id=%s",(d,j1)); print('app: j1 pointer non-null change => OK (!)')
    except Exception as e: print('app: j1 pointer non-null change => DENY',e.pgcode,str(e).splitlines()[0][:70])
    try: ac.execute("delete from deadline where id=%s",(d,)); print('app: delete the deadline => OK')
    except Exception as e: print('app: delete the deadline => DENY',e.pgcode,str(e).splitlines()[0][:70])
# privilege audit + verify
for name,sql in [('audit.sql',script('audit.sql')),('verify-ownership(edf815f)',open('verify-edf.sql').read().replace('BEGIN TRANSACTION READ ONLY;','').replace('ROLLBACK;',''))]:
    c=conn('postgres',db); k=c.cursor()
    try:
        k.execute(sql); r=k.fetchall() if k.description else 'notice only'
        print(name,'=>',[x for x in r if not x[1]] or 'PASS') if k.description else print(name,'=> PASS (no exception)')
    except Exception as e: print(name,'=> FINDING',str(e).splitlines()[0][:200])
k=conn('postgres',db).cursor()
k.execute("select c.relname,pg_get_userbyid(c.relowner),has_table_privilege('lawdesk_app',c.oid,'select,insert,update,delete'),has_table_privilege('lawdesk_app',c.oid,'truncate,references,trigger') from pg_class c where relnamespace='lawdesk'::regnamespace and relname in ('judgment_procedural','judgment_litigant','judgment_party_deadline','judgment_status_history')")
for r in k.fetchall(): print(r)
k.execute("select has_sequence_privilege('lawdesk_app',c.oid,'usage') from pg_class c where relname='judgment_status_history_id_seq'"); print('history seq usage',k.fetchall())
