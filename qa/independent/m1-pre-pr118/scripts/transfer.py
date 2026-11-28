from lib import *
run('lawdesk_app',"create table flyway_schema_history(installed_rank int primary key, version text, description text, success bool)")
run('lawdesk_app',"insert into flyway_schema_history values (1,'845','x',true)")
print(run('postgres',"select * from case_reference_counter limit 3"))
print('seed counter', run('lawdesk_app',"insert into case_reference_counter(year,last_number) values (2026,5) on conflict do nothing"))
for n in ['roles.sql','ownership.sql']:
    print(n, run('postgres', script(n)))
run('postgres',"alter role lawdesk_app password 'x'; alter role lawdesk_owner password 'y'")
print('migrate V900 as owner', run('lawdesk_owner', "set search_path=lawdesk; "+open(migrations()[-1]).read()))
print('ownership2', run('postgres', script('ownership.sql')))
print('audit', run('postgres', script('audit.sql')))
