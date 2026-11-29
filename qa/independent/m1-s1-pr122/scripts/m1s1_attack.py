from lib2 import *
import uuid
# UAT order: everything through V960 first, V901 later (out-of-order)
c=conn('postgres','postgres'); cur=c.cursor(); cur.execute("drop database if exists m1s1o"); cur.execute("create database m1s1o"); c.close()
run('postgres',script('ownership.sql'),db='m1s1o')
files=migrations(); v901=[f for f in files if '/V901__' in f][0]
o=conn('lawdesk_owner','m1s1o'); cur=o.cursor(); cur.execute("set search_path=lawdesk")
for f in files:
    if f!=v901: cur.execute(open(f).read())
print('base through V960 ok')
cur.execute("select column_name,is_nullable from information_schema.columns where table_schema='lawdesk' and table_name='judgment' order by ordinal_position"); print([r[0] for r in cur.fetchall()])
cur.execute("select column_name,is_nullable,data_type from information_schema.columns where table_schema='lawdesk' and table_name='legal_case' and is_nullable='NO' and column_default is null"); print('case req cols',cur.fetchall())

cur.execute(open(v901).read()); print('V901 applied out-of-order after V960: ok')
cur.execute("select column_name from information_schema.columns where table_schema='lawdesk' and table_name='court' and is_nullable='NO' and column_default is null"); print('court req',[r[0] for r in cur.fetchall()])
cur.execute("select count(*) from court"); print('courts',cur.fetchone())
E=lambda sql,p=None: (cur.execute(sql,p), cur.fetchall() if cur.description else None)[1]
U=str(uuid.uuid4())
case=E("insert into legal_case (reference_no,title,case_type,opened_on,created_by,updated_by) values ('QA-1','t','CIVIL','2026-01-01',%s,%s) returning id",(U,U))[0][0]
cur.execute("select pg_get_constraintdef(oid) from pg_constraint where conrelid='lawdesk.court'::regclass and contype='c'"); lv=[r[0] for r in cur.fetchall()]; print(lv[:2])
import re
level=re.search(r"'([A-Z_]+)'",' '.join(lv)).group(1)
court=E("insert into court (code,name_ar,name_en,level,created_by,updated_by) values ('C1','م','C',%s,%s,%s) returning id",(level,U,U))[0][0]
proc=E("insert into proceeding (case_id,stage,court_id,court_case_number,court_case_year,filing_date,created_by,updated_by) values (%s,'FIRST_INSTANCE',%s,'1',2026,'2026-01-02',%s,%s) returning id",(case,court,U,U))[0][0]
def newj(outcome='AGAINST'):
    p=E("insert into proceeding (case_id,stage,court_id,court_case_number,court_case_year,filing_date,created_by,updated_by) values (%s,'FIRST_INSTANCE',%s,%s,2026,'2026-01-02',%s,%s) returning id",(case,court,str(uuid.uuid4())[:6],U,U))[0][0]
    j=E("insert into judgment (proceeding_id,judgment_date,outcome,created_by,updated_by) values (%s,'2026-03-01',%s,%s,%s) returning id",(p,outcome,U,U))[0][0]
    return p,j
p1,j1=newj(); p2,j2=newj()
opp=E("insert into party (kind,name,created_by,updated_by) values ('PERSON','opp',%s,%s) returning id",(U,U))[0][0]
cp=E("insert into case_party (case_id,party_id,role,created_by) values (%s,%s,'OPPONENT',%s) returning id",(case,opp,U))[0][0]
# record for j1 written as the RUNTIME role (as the service does)
a=conn('lawdesk_app','m1s1o'); a.autocommit=True
def A(label,sql,p=None):
    c=a.cursor(); c.execute("set search_path=lawdesk")
    try:
        c.execute(sql,p); r=('OK',c.rowcount)
    except Exception as e: r=('DENY',e.pgcode,str(e).splitlines()[0][:90])
    print(f'{label:62s}',r); return r
A('app: register record j1',"insert into judgment_procedural (judgment_id,proceeding_id,case_id,procedural_status,created_by,updated_by) values (%s,%s,%s,'PREPARING_APPEAL',%s,%s)",(j1,p1,case,U,U))
A('app: add litigant (opposing)',"insert into judgment_litigant (judgment_id,case_id,kind,case_party_id,party_role,label,created_by) values (%s,%s,'OPPOSING',%s,'OPPONENT','opp',%s)",(j1,case,cp,U))
A('app: add CITRA litigant',"insert into judgment_litigant (judgment_id,case_id,kind,label,created_by) values (%s,%s,'CITRA','auth',%s)",(j1,case,U))
A('app: second CITRA litigant (must fail)',"insert into judgment_litigant (judgment_id,case_id,kind,label,created_by) values (%s,%s,'CITRA','auth2',%s)",(j1,case,U))
A('app: litigant for case_party of another case',"insert into judgment_litigant (judgment_id,case_id,kind,case_party_id,party_role,label,created_by) values (%s,%s,'OPPOSING',%s,'OPPONENT','x',%s)",(j2,case,cp,U))
A('app: record for j2 with wrong case_id',"insert into judgment_procedural (judgment_id,proceeding_id,case_id,procedural_status,created_by,updated_by) values (%s,%s,%s,'PREPARING_APPEAL',%s,%s)",(j2,p2,str(uuid.uuid4()),U,U))
A('app: status outside allowed list',"update judgment_procedural set procedural_status='FINAL' where judgment_id=%s",(j1,))
A('app: citra_decision APPROVED',"update judgment_procedural set citra_decision='ACCEPT' where judgment_id=%s",(j1,))
A('app: legal_basis_status APPROVED on draft',"insert into judgment_party_deadline (judgment_id,case_id,litigant_id,appeal_type,start_on,start_basis,legal_basis_status,created_by,updated_by) select %s,%s,id,'APPEAL','2026-03-01','JUDGMENT_DATE','APPROVED',%s,%s from judgment_litigant where judgment_id=%s limit 1",(j1,case,U,U,j1))
lit=E("select id from judgment_litigant where judgment_id=%s and kind='CITRA'",(j1,))[0][0]
A('app: draft insert ok',"insert into judgment_party_deadline (judgment_id,case_id,litigant_id,appeal_type,start_on,start_basis,created_by,updated_by) values (%s,%s,%s,'APPEAL','2026-03-01','JUDGMENT_DATE',%s,%s)",(j1,case,lit,U,U))
A('app: second live draft same litigant (must fail)',"insert into judgment_party_deadline (judgment_id,case_id,litigant_id,appeal_type,start_on,start_basis,created_by,updated_by) values (%s,%s,%s,'APPEAL','2026-03-02','NOTIFICATION',%s,%s)",(j1,case,lit,U,U))
A('app: draft start_on in the far past/future',"update judgment_party_deadline set start_on='1900-01-01' where litigant_id=%s",(lit,))
A('app: void without reason (must fail)',"update judgment_party_deadline set status='VOID' where litigant_id=%s",(lit,))
A('app: add history row',"insert into judgment_status_history (judgment_id,to_status,changed_by) values (%s,'PREPARING_APPEAL',%s)",(j1,U))
A('app: UPDATE history (append-only)',"update judgment_status_history set to_status='X'")
A('app: DELETE history',"delete from judgment_status_history")
A('app: DELETE record',"delete from judgment_procedural")
A('app: DELETE litigant',"delete from judgment_litigant")
A('app: DELETE draft',"delete from judgment_party_deadline")
A('app: TRUNCATE history',"truncate judgment_status_history")
A('app: TRUNCATE record',"truncate judgment_procedural cascade")
print('--- freeze trigger on j1 (has record) vs j2 (no record)')
for nm,col,val in [('date',"judgment_date","'2026-03-02'"),('outcome',"outcome","'IN_FAVOUR'"),('final',"final","true"),('pointer',"appeal_deadline_id","null"),('proceeding_id',"proceeding_id",f"'{p2}'"),('id',"id",f"'{uuid.uuid4()}'")]:
    A(f'app: j1 {nm}',f"update judgment set {col}={val} where id=%s",(j1,))
A('app: j1 summary/status/notified_on (not frozen)',"update judgment set summary='s',judgment_status='NOTIFIED',notified_on='2026-03-05',appealable=true,version=version+1 where id=%s",(j1,))
A('app: j1 DELETE judgment',"delete from judgment where id=%s",(j1,))
A('app: j2 date change (no record yet)',"update judgment set judgment_date='2026-03-02' where id=%s",(j2,))
A('app: j2 delete judgment (no record)',"delete from judgment where id=%s",(j2,))
print('--- bypass attempts')
A('app: SET session_replication_role=replica',"set session_replication_role=replica")
A('app: ALTER TABLE judgment DISABLE TRIGGER',"alter table judgment disable trigger post_judgment_guard")
A('app: DROP TRIGGER',"drop trigger post_judgment_guard on judgment")
A('app: CREATE OR REPLACE guard fn',"create or replace function lawdesk.post_judgment_guard() returns trigger language plpgsql as $$ begin return new; end $$")
A('app: delete the record via DELETE ... USING',"delete from judgment_procedural p using judgment j where j.id=p.judgment_id")
print('--- as OWNER (migration job / future writers)')
o2=conn('lawdesk_owner','m1s1o'); oc=o2.cursor(); oc.execute("set search_path=lawdesk")
try: oc.execute("update judgment set judgment_date='2026-03-09' where id=%s",(j1,)); print('owner: j1 date change OK  (guard has NO owner exception)')
except Exception as e: print('owner: j1 date change DENIED',str(e).splitlines()[0][:80])
