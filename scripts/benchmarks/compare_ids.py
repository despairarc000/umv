"""Compare full-row and compact ordered-ID results; use a new temporary directory, never a vault."""
import base64, sqlite3, os, pathlib, tempfile, sys
def dec(s): return base64.urlsafe_b64decode(s+'='*(-len(s)%4)).decode()
scratch = tempfile.TemporaryDirectory(prefix="umv-bench-")
r=pathlib.Path(scratch.name)
present=r/'fixture-media';present.write_bytes(b'xyz'); absent=r/'not-present'
paths=[None,str(present),str(present),str(present),str(absent)]
sizes=[None,3,None,4,3]
db=sqlite3.connect(':memory:')
db.execute('CREATE TABLE media (id INTEGER PRIMARY KEY,identity TEXT NOT NULL UNIQUE,title TEXT NOT NULL,source TEXT NOT NULL,kind TEXT NOT NULL,url TEXT,file TEXT,added INTEGER NOT NULL,favorite INTEGER NOT NULL DEFAULT 0,viewed INTEGER NOT NULL DEFAULT 0,mime TEXT,byte_size INTEGER)')
db.execute('CREATE INDEX media_added ON media(added)');db.execute('CREATE INDEX media_file ON media(file)')
db.executemany('INSERT INTO media VALUES (?,?,?,?,?,?,?,?,?,?,?,?)',[(i+1,f'fixture:{i}',('100%_' if i%7==0 else 'normal')+str(i),'remote' if i%3 else 'local',['IMAGE','VIDEO','LINK'][i%3],f'https://example.test/{i}',paths[i%5],i//4,i%2,int(i%3>0),'fixture',sizes[i%5]) for i in range(10000)])
def availability(path,n):
    if path is None: return 'BOOKMARK'
    return 'OFFLINE' if os.path.isfile(path) and os.access(path,os.R_OK) and os.path.getsize(path)>0 and (n is None or os.path.getsize(path)==n) else 'MISSING'
checks=0
print("SQLite",sqlite3.sqlite_version,"fixture",db.execute("select count(*) from media").fetchone()[0],"rows")
for line in sys.stdin.read().splitlines():
    name,old,new,args,fs,allow,oldfs=line.split('\t')
    old=dec(old);new=dec(new); args=[dec(x) for x in args.split(',') if x]; allowed=set(allow.split(','))
    oldrows=list(db.execute(old,args)); newrows=list(db.execute(new,args))
    oldids=[row[0] for row in oldrows if oldfs=='false' or availability(row[5],row[10]) in allowed]
    newids=[row[0] for row in newrows if fs=='false' or availability(row[1],row[2]) in allowed]
    assert oldids==newids,(name,len(oldids),len(newids))
    if name in ('all-NEWEST','avail-1-null-NEWEST','avail-2-null-NEWEST'):
        print(name,'matches',len(oldids),'sqlite projection cells',len(oldrows)*12,'->',sum(map(len,newrows)))
        if name=='all-NEWEST':
            for sql in [old,new]: print(' ',db.execute('EXPLAIN QUERY PLAN '+sql,args).fetchall())
    checks+=1
assert checks == 102, f'Expected all 102 SQL plans; got {checks}'
print('All',checks,'ordered ID list comparisons identical, including missing/wrong-sized paths, sparse and contradictory filters.')
