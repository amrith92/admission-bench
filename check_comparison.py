"""Validate a five-round comparison, including all adverse results."""
import csv
import sys
from pathlib import Path
from statistics import median
from audit import histories, require

def read(path):
    with open(path,newline="") as f:
        return list(csv.DictReader(f))

def combine(files, target, rounds=False):
    with open(target,"w",newline="") as f:
        w=csv.writer(f,lineterminator="\n")
        for i,path in enumerate(files,1):
            rows=read(path)
            if i==1:
                keys=list(rows[0])
                w.writerow((["round"] if rounds else [])+keys)
            for row in rows:
                require(list(row)==keys,path)
                w.writerow(([i] if rounds else [])+list(row.values()))

def compare(path, variants):
    names=['ratebraid-'+v for v in variants]
    prefix='storage-' if path.resolve()==Path.cwd() else ''
    histories(path/(prefix+'histories.csv'),names)
    golden={(x['trace'],x['profile']): x for x in read('golden.csv') if x['offered']=='1000000'}
    synthetic=['churn','flash','hot-route','returning','stock']
    cases=list(golden)+[(k,'synthetic') for k in synthetic]
    scores=read(path/(prefix+'matrix.csv'))
    timings=read(path/(prefix+'contention.csv'))
    paced=read(path/(prefix+'paced.csv'))
    ref={}
    for r in scores+paced:
        require(int(r['unsafe'])==0 and int(r['reference'])==int(r['matching'])+int(r['missed'])
                and int(r['granted'])==int(r['matching'])+int(r['extra']),r)
        k=r['trace'],r.get('profile','synthetic')
        require(r['offered']==('1000000' if k in golden else '100000'),r)
        require(ref.setdefault(k,r['reference'])==r['reference'],r)
        if k in golden:
            require(r['reference']==golden[k]['reference'],r)
            same=r['decisionSHA256']==golden[k]['decisionSHA256']
            require(same==(r['missed']==r['extra']=='0'),r)
    def group(rows,keys,expected):
        groups={}
        for r in rows:
            key=tuple(r[k] for k in keys)
            groups.setdefault(key,[]).append(r)
        require(set(groups)==expected,'missing or unexpected runs')
        for key,rs in groups.items():
            require(sorted(int(r['round']) for r in rs)==[1,2,3,4,5],key)
        return groups
    print('Replay medians, missed range, repeat refusals, bytes')
    for key,rs in group(scores,['adapter','trace','profile'],{(n,*c) for n in names for c in cases}).items():
        m=[int(r['missed']) for r in rs]
        print(*key,median(m),min(m),max(m),median(int(r['repeatRefusals']) for r in rs),median(int(r['bytes']) for r in rs))
    print('Closed loop medians, ops/s, p50 ns, p99 ns, p99.9 ns, grants')
    for key,rs in group(timings,['adapter','workers','shape'],{(n,str(w),s) for n in names
                         for w in (1,4,8) for s in ('spread','hot-tenant','hot-account')}).items():
        for r in rs:
            require(int(r['offered'])==100000 and 0<int(r['granted'])<=100000 and
                    (r['shape']!='hot-account' or r['granted']=='1'),r)
        print(*key,*(median(float(r[k]) for r in rs) for k in ['opsPerSec','p50Ns','p99Ns','p999Ns','granted']))
    print('Paced medians, p99 ns, p99.9 ns, late starts')
    for key,rs in group(paced,['adapter','trace'],{(n,s) for n in names[:2] for s in synthetic}).items():
        print(*key,*(median(int(r[k]) for r in rs) for k in ['p99Ns','p999Ns','lateStarts']))
    print('Verified',len(scores),'logical runs,',len(timings),'contention runs,',len(paced),'paced runs')

if __name__=='__main__':
    p=Path(sys.argv[1]) if len(sys.argv)>1 else Path('.')
    variants=['direct','shared']
    variants+=['sized','sliced','shared-sliced']
    if '--combine' in sys.argv:
        require(p.resolve()!=Path.cwd(),'choose an output subdirectory')
        combine([p/(v+'.csv') for v in variants],p/'matrix.csv')
        combine([p/f'paced-{i}.csv' for i in range(1,6)],p/'paced.csv',True)
    compare(p,variants)
