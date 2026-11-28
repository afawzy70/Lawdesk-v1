import psycopg2, glob, re, os, sys
R='/home/aiagent/workspaces/lawdesk-m1pre'
PORT=int(os.environ.get('PGP','55481'))
def conn(user='postgres', db='lawdesk', ac=True):
    c=psycopg2.connect(host='127.0.0.1',port=PORT,user=user,dbname=db); c.autocommit=ac; return c
def run(user, sql, db='lawdesk', params=None):
    c=conn(user,db)
    try:
        cur=c.cursor(); cur.execute(sql,params)
        return ('OK', cur.fetchall() if cur.description else cur.statusmessage)
    except Exception as e:
        return ('DENY', getattr(e,'pgcode',None), str(e).splitlines()[0][:160])
    finally: c.close()
def script(name): return open(f'{R}/deploy/postgres/{name}').read()
def migrations(upto=None):
    fs=glob.glob(f'{R}/backend/src/main/resources/db/migration/V*.sql')
    key=lambda f:int(re.match(r'V(\d+)',os.path.basename(f)).group(1))
    return sorted([f for f in fs if upto is None or key(f)<=upto], key=key)
def apply_migs(user, files):
    c=conn(user); cur=c.cursor(); cur.execute("set search_path=lawdesk")
    for f in files:
        try: cur.execute(open(f).read())
        except Exception as e: print('MIGFAIL',os.path.basename(f),str(e).splitlines()[0]); raise
    c.close()
