"""Independent executable model and exhaustive bounded history checker for AB 0.2."""
import csv
import itertools
import sys
from collections import defaultdict
from pathlib import Path

NAMES = ("exact", "dense", "bucket", "ratebraid", "go-transition", "redis", "go-pg")
ROUNDS = 32
S = 10**9

def require(ok, detail):
    if not ok:
        raise ValueError(detail)

def read_cases(file):
    groups = defaultdict(list)
    with open(file, newline="") as src:
        rows = csv.reader(src)
        header = next(rows)
        for name, *fields in rows:
            require(len(fields) == 10, name)
            groups[name].append(tuple(map(int, fields)))
    for name, rows in groups.items():
        require(all(row[:6] == rows[0][:6] for row in rows), name)
        require(all(0 <= t <= 10**15 and min(u,a)>=0 for *_,t,u,a,_ in rows), name)
        require(all(0<r<=S and S%r==0 for r in rows[0][:6:2]), name)
        require(all(0<b<=10**6 for b in rows[0][1:6:2]), name)
        require(sorted(rows,key=lambda x:x[6]) == rows, name)
        if header[-1] == "width":
            width = rows[0][-1]
            require(1 < width <= min(len(rows), 8) and all(x[-1]==width for x in rows), name)
            require(len({x[6] for x in rows[:width]})==1, name)
    return groups

def decisions(rows, order, leak=None):
    # Signed integer nanounits, no floating-point boundary tolerance.
    balances = {}
    bits = ['?']*len(rows)
    for i in order:
        x = rows[i]
        t = x[6]
        staged = []
        for dim, key in enumerate((0,x[7],x[8])):
            rate,capacity = x[2*dim:2*dim+2]
            addr = dim,key
            at,balance = balances.get(addr,(0,capacity*S))
            staged.append((addr,min(capacity*S,balance+(t-at)*rate)))
        ok = all(b>=S for _,b in staged)
        bits[i] = '1' if ok else '0'
        for addr,b in staged:
            # leak is used exclusively to inject a partial debit in self-tests.
            if ok or (addr[0]==leak and b>=S):
                balances[addr] = t,b-S
    return ''.join(bits)

def witness(rows, bits, starts, ends):
    w = rows[0][-1]
    require(len(starts)==len(ends)==w and sorted(starts+ends)==list(range(1,2*w+1)), 'invalid timestamps')
    require(all(a<b for a,b in zip(starts,ends)), 'negative call duration')
    # Linearize the initial wave. Every suffix operation follows all responses.
    before = [(i,j) for i in range(w) for j in range(w) if ends[i]<starts[j]]
    for perm in itertools.permutations(range(w)):
        if any(perm.index(i)>perm.index(j) for i,j in before):
            continue
        if decisions(rows,perm+tuple(range(w,len(rows))))==bits:
            return perm
    return None

def self_test(vectors,races):
    for name,rows in vectors.items():
        bits = ''.join(str(r[-1]) for r in rows)
        require(decisions(rows,range(len(rows))) == bits, name)
    for blocked,dim in [('service',0),('tenant',1),('account',2)]:
        rows = vectors[blocked+'-denial']
        for wrong in {0,1,2}-{dim}:
            require(decisions(rows,range(len(rows)),wrong) != decisions(rows,range(len(rows))),
                    ('undetected leak',blocked,wrong))
    rows = races['shared-account']
    w = rows[0][-1]
    start,end = list(range(1,w+1)), list(range(w+1,2*w+1))
    possible = decisions(rows,(1,0,2,3,4,5,6,7))
    require(witness(rows,possible,start,end) is not None,'legal reordered winner')
    require(witness(rows,possible,[1,3,5,7],[2,4,6,8]) is None,'real-time precedence')
    require(witness(rows,'1'*len(rows),start,end) is None,'overspend')
    require(witness(rows,possible[:w]+'0000',start,end) is None,'lost suffix capacity')

def histories(file,names=NAMES):
    vectors,races = read_cases('vectors.csv'),read_cases('races.csv')
    self_test(vectors,races)
    required = {(a,k,0) for a in names for k in vectors}
    required |= {(a,k,r) for a in names for k in races for r in range(1,ROUNDS+1)}
    overlaps = defaultdict(int)
    with open(file, newline='') as src:
        for row in csv.DictReader(src):
            a,k,r = row['adapter'],row['case'],int(row['round'])
            required.remove((a,k,r))
            bits = row['bits']
            if r == 0:
                require(bits == ''.join(str(x[-1]) for x in vectors[k]),(a,k,bits))
                continue
            start,end = [list(map(int,row[c].split())) for c in ['invocations','responses']]
            require(witness(races[k],bits,start,end) is not None, ('nonlinearizable',row))
            overlaps[a] += int(any(s1<e2 and s2<e1 for (s1,e1),(s2,e2)
                                  in itertools.combinations(zip(start,end),2)))
    require(not required, ('missing histories',len(required)))
    for name in names:
        print(name, 'legal histories', ROUNDS*len(races), 'with recorded overlap', overlaps[name])
    for name in set(names).intersection({'go-pg','redis','ratebraid','external'}):
        require(overlaps[name]>0, ('no overlapping histories',name))

def study(file):
    with open('golden.csv',newline='') as src:
        golden={(r['trace'],r['profile'],r['offered']):r for r in csv.DictReader(src)}
    require(len(golden)==16,'golden matrix')
    records = {}
    with open(file,newline='') as src:
        for r in csv.DictReader(src):
            key = r['trace'],r['profile'],r['adapter']
            require(key not in records, ('duplicate',key))
            records[key]=r
    require(len(records)==8*len(NAMES), 'incomplete matrix')
    for trace in ('cluster001','cluster002','cluster003','cluster006'):
        for profile in ('initial','tight'):
            ref=records[trace,profile,'exact']
            for name in NAMES:
                row=records[trace,profile,name]
                require(int(row['unsafe'])==0,row)
                require(int(row['granted'])==int(row['matching'])+int(row['extra']),row)
                require(int(row['reference'])==int(row['matching'])+int(row['missed']),row)
                require(0<=int(row['repeatRefusals'])<=int(row['eligibleDenied']),row)
                expected=golden[trace,profile,row['offered']]
                require(row['reference']==expected['reference'],row)
                if name!='ratebraid':
                    require(row['decisionSHA256']==expected['decisionSHA256'],row)
                    require(all(row[k]=='0' for k in ('missed','extra','eligibleDenied')),row)
                if name=='go-pg' and row['offered']!='1000000':
                    require(row['offered']=='1024',row)
                    continue
                require(row['offered']=='1000000' and row['reference']==ref['reference'],row)
                if name!='ratebraid':
                    require(row['decisionSHA256']==ref['decisionSHA256'],row)
    with open(Path(file).with_name('repeat006.csv'),newline='') as src:
        repeats=list(csv.DictReader(src))
    require(len(repeats)==4,'expected four fresh instances')
    for r in repeats:
        require((r['trace'],r['profile'],r['adapter'],r['offered']) ==
                ('cluster006','initial','ratebraid','1000000'),r)
        require(r['reference']==golden['cluster006','initial','1000000']['reference'],r)
        require(r['unsafe']=='0' and int(r['reference'])==int(r['matching'])+int(r['missed'])
                and int(r['granted'])==int(r['matching'])+int(r['extra']),r)
    print('All',len(records),'study rows and four repeats verified')

if __name__=='__main__':
    if len(sys.argv)==3 and sys.argv[1]=='--external':
        histories(sys.argv[2], ('external',))
        sys.exit(0)
    root=Path(sys.argv[1]) if len(sys.argv)>1 else Path('.')
    histories(root/'histories.csv')
    if len(sys.argv)==1: histories(root/'histories-repeat.csv')
    study(root/'twitter-v02.csv')
