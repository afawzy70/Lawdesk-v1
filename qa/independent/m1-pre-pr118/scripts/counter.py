from lib import *
A='lawdesk_app'
t=[
"select year,last_number from lawdesk.case_reference_counter",
"update lawdesk.case_reference_counter set last_number=last_number+1 where year=2026",
"update lawdesk.case_reference_counter set last_number=last_number+2 where year=2026",
"update lawdesk.case_reference_counter set last_number=1 where year=2026",
"update lawdesk.case_reference_counter set last_number=last_number-1 where year=2026",
"update lawdesk.case_reference_counter set year=2030 where year=2026",
"delete from lawdesk.case_reference_counter where year=2026",
"insert into lawdesk.case_reference_counter(year,last_number) values (2027,1)",
"insert into lawdesk.case_reference_counter(year,last_number) values (2028,500)",
"insert into lawdesk.case_reference_counter(year,last_number) values (2026,1) on conflict (year) do update set last_number=1",
"insert into lawdesk.case_reference_counter(year,last_number) values (2026,1) on conflict (year) do update set last_number=case_reference_counter.last_number+1",
"merge into lawdesk.case_reference_counter c using (select 2026 y) s on c.year=s.y when matched then update set last_number=last_number+50",
"truncate lawdesk.case_reference_counter",
"update lawdesk.case_reference_counter set last_number=last_number+1 where year=2026 returning last_number",
"with x as (update lawdesk.case_reference_counter set last_number=last_number+1 where year=2026 returning 1) select * from x",
]
for s in t:
    r=run(A,s); print('!!!' if r[0]=='OK' else '   ', s[:100],'=>',r[1:] if r[0]=='DENY' else r[1])
print('OWNER repair:', run('lawdesk_owner',"set search_path=lawdesk; update case_reference_counter set last_number=1 where year=2026"))
print('postgres delete:', run('postgres',"delete from lawdesk.case_reference_counter where year=2028"))
