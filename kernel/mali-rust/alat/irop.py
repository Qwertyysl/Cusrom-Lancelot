# bandingkan pemalar (switch, icmp, binop) dan predikat bertanda/tak bertanda tiap fungsi, IR tanpa optimasi
exec(open('ircall.py').read())
B=r'(?:icmp (?:eq|ne|[su][lg][te])|add|sub|mul|shl|lshr|ashr|and|or|xor|sdiv|udiv|srem|urem)'
CD=set()
def ops(p):
    skip=False
    F={};cur=None;sw=False
    for l in open(p,errors='replace'):
        if l.startswith('define '): cur=re.search(r'@"?([\w.$]+)"?\(',l).group(1); F[cur]=(Counter(),Counter(),Counter(),set()); continue
        if not cur: continue
        if l.startswith('}'): cur=None; continue
        S,K,Q,A=F[cur]
        A.update(int(x)&(2**64-1) for x in re.findall(r'(?<![\w%@.])-?\d+(?![\w.])',l)); A.update(int(y)&((1<<int(w))-1) for w,y in re.findall(r'\bi(\d+) (-?\d+)',l))
        if 'cleanup.dest' in l: cd=re.match(r'\s+(%\S+) = load',l); CD.add((cur,cd.group(1))) if cd else 0
        m=re.match(r'\s+switch i\d+ (\S+),',l)
        if m: sw=True; skip=(cur,m.group(1)) in CD; continue
        if sw:
            m=re.match(r'\s+i(\d+) (-?\d+), label',l)
            if m: 
                if not skip: S[int(m.group(2))]+=1
                continue
            if ']' in l: sw=False
        m=re.search(r'= ('+B+r')((?: nuw| nsw| exact| disjoint| samesign)*) i(\d+) (\S+), (\S+)',l)
        if m:
            op,_,w,a,b=m.groups(); w=int(w)
            if op.startswith('icmp'):
                P=op[5:]
                if P not in('eq','ne'): Q[P[0]+str(w)]+=1
            elif op in('lshr','ashr','sdiv','udiv','srem','urem'): Q[op+str(w)]+=1
            for x in(a,b):
                if re.fullmatch(r'-?\d+',x) and abs(int(x))>2: K[int(x)&((1<<w)-1)]+=1
    return F
CO={u:ops(src[u]) for u in units}; RO={}
for k,v in ops('krat.ll').items(): RO.setdefault(rn(k),[]).append((ru(k),v))
ns=nq=nk=n=0
for u in units:
    for f,(S,K,Q,_a) in CO[u].items():
        r=RO.get(f)
        if not r: continue
        r=([x for x in r if x[0]==u] or r)[0][1]; n+=1
        s=(set(S)-set(r[0])-set(r[1])-{0,1,-1}, set(r[0])-set(S)-set(K)-{0,1,-1})
        q={k:(Q[k],r[2][k]) for k in set(Q)|set(r[2]) if Q[k]!=r[2][k] and not k.startswith(('u1','udiv','urem','sdiv','srem')) }
        N=lambda s:{x&0xffffffff for x in s if x<2**33 or x>2**64-2**33}
        k=(N(K)-N(r[3]), N(r[1])-N(CO[u][f][3])-{5,31,63})
        if s[0] or s[1]: ns+=1; print('SW',u,f,*s)
        if q: nq+=1; print('PR',u,f,q)
        if k[0] or k[1]: nk+=1; print('KO',u,f,sorted(k[0])[:12],'| lebih',sorted(k[1])[:12])
print(n,'fungsi; switch',ns,'predikat',nq,'pemalar',nk)
