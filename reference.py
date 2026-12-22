"""Derive the portable decision digests from upstream input without Java or adapter code."""
import csv
import hashlib
import sys
from collections import defaultdict
from pathlib import Path

S=1_000_000_000
INITIAL={'001':8000,'002':4000,'003':1000,'006':8000}

def ordered(path):
    seconds=defaultdict(list)
    with open(path,'rb') as src:
        for row in src:
            t,rest=row.split(b',',1)
            account,_,_,tenant,_,_=rest.rsplit(b',',5)
            seconds[int(t)].append((tenant,account))
    start=min(seconds)
    for sec,rows in sorted(seconds.items()):
        for i,(u,a) in enumerate(rows):
            yield (sec-start)*S+(i*S)//len(rows),u,a

def score(trace,profile,offers,writer):
    sr,ur,ub=(500,1,1) if profile=='tight' else (INITIAL[trace],16,4)
    step,ustep=S//sr,S//ur
    tolerance=(sr//10-1)*step
    service=0
    tenants,accounts={},{}
    bits=bytearray()
    blocks=[0]*8
    for t,u,a in offers:
        tenant=tenants.get(u,0)
        mask=4*(service>t+tolerance)+2*(tenant>t+(ub-1)*ustep)+(accounts.get(a,0)>t)
        blocks[mask]+=1
        bits.append(mask==0)
        if mask==0:
            service=max(t,service)+step
            tenants[u]=max(t,tenant)+ustep
            accounts[a]=t+S
        if len(bits) in (1024,1000000):
            writer.writerow(['cluster'+trace,profile,len(bits),blocks[0],blocks[4],blocks[2],blocks[1],
                            hashlib.sha256(bits).hexdigest()])
    if len(bits)!=1000000:
        raise ValueError('expected one million offers')

if __name__=='__main__':
    writer=csv.writer(sys.stdout,lineterminator='\n')
    writer.writerow('trace profile offered reference serviceOnly tenantOnly accountOnly decisionSHA256'.split())
    for trace in INITIAL:
        stream=list(ordered(Path('inputs/twitter/samples/2020Mar')/('cluster'+trace)))
        for profile in ('initial','tight'):
            score(trace,profile,stream,writer)
        del stream
