from lib import *
c=conn('postgres','postgres'); cur=c.cursor(); cur.execute("drop database if exists lawdesk2"); cur.execute("create database lawdesk2"); c.close()
print(run('postgres',script('ownership.sql'),db='lawdesk2'))
