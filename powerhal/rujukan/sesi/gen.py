import random,sys
r=random.Random(int(sys.argv[1])); n=int(sys.argv[2]); t=10**12; ids=[]; nx=0; closed=set()
def tids(): return ' '.join(str(100+r.randrange(12)) for _ in [0]*r.randint(1,4))
DUP=len(sys.argv)>3
def dtids(): return tids() if DUP and r.random()<.3 else ' '.join(map(str,r.sample(range(100,112),r.randint(1,4))))
out=[]
for i in range(n):
    t+=r.choice([0,1,10**5,10**6,8*10**6,16*10**6,40*10**6,r.randrange(3*10**8)])
    if r.random()<.6: out.append(f"{t} wait")
    k=r.random()
    if not ids or (k<.05 and len(ids)<6):
        nx+=1; ids.append(nx); out.append(f"{t} create {r.randrange(1,9)} {r.choice([1000,10050])} {r.choice([0,8333333,11111111,16666666,33333333])} {r.randrange(6)} {dtids()}"); continue
    s=r.choice(ids) if r.random()<.97 or not closed else r.choice(sorted(closed))
    if k<.06: out.append(f"{t} dead {100+r.randrange(12)}") if r.random()<.02 else None
    elif k<.08: 
        out.append(f"{t} close {s}"); 
        if s in ids: ids.remove(s); closed.add(s)
    elif k<.13: out.append(f"{t} pause {s}")
    elif k<.19: out.append(f"{t} resume {s}")
    elif k<.25: out.append(f"{t} target {s} {r.choice([0,-5,4000000,8333333,16666666,125001,r.randrange(125001,10**8)])}")
    elif k<.30: out.append(f"{t} threads {s} {dtids() if r.random()<.9 else ''}".rstrip())
    elif k<.45: out.append(f"{t} hint {s} {r.randrange(0,10)}")
    elif k<.50: out.append(f"{t} mode {s} {r.randrange(0,4)} {r.randrange(2)}")
    else:
        c=r.choice([1,1,1,2,5,12]); m=r.choice([5*10**6,9*10**6,17*10**6,40*10**6,10**9])
        out.append(f"{t} report {s} "+' '.join(str(r.randrange(m)) for _ in range(c if r.random()<.97 else 0)))
print('\n'.join(x.rstrip() for x in out))
