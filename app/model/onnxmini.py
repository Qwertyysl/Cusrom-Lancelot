import struct,collections
def var(b,o):
    r=s=0
    while 1:
        v=b[o];o+=1;r|=(v&127)<<s;s+=7
        if v<128:return r,o
def msg(b):
    o=0;out=[]
    while o<len(b):
        k,o=var(b,o);f,w=k>>3,k&7
        if w==0:v,o=var(b,o)
        elif w==2:
            n,o=var(b,o);v=b[o:o+n];o+=n
        elif w==5:v=b[o:o+4];o+=4
        elif w==1:v=b[o:o+8];o+=8
        out.append((f,w,v))
    return out
def ints(m,f):
    r=[]
    for a,w,v in m:
        if a==f:
            if w==0:r.append(v)
            else:
                o=0
                while o<len(v):x,o=var(v,o);r.append(x)
    return [x-(1<<64) if x>>63 else x for x in r]
def tensor(b):
    m=msg(b);d=ints(m,1);t=ints(m,2)[0];n=next((v.decode() for f,w,v in m if f==8),'');raw=next((v for f,w,v in m if f==9),None)
    if raw is None:
        fl=[v for f,w,v in m if f==4]; raw=b''.join(fl) if fl else struct.pack(f'<{len(ints(m,7))}q',*ints(m,7))
    return n,d,t,raw
def attr(b):
    m=msg(b);n=next(v.decode() for f,w,v in m if f==1);T=ints(m,20)[0] if ints(m,20) else 0
    if ints(m,8):return n,ints(m,8)
    for f,w,v in m:
        if f==5:return n,tensor(v)
        if f==4:return n,v.decode()
        if f==3 and w==0:return n,ints(m,3)[0]
        if f==2 and w==5:return n,struct.unpack('<f',v)[0]
    return n,ints(m,8)
def load(p):
    g=next(v for f,w,v in msg(open(p,'rb').read()) if f==7);G=msg(g);N=[]
    for f,w,v in G:
        if f==1:
            m=msg(v);N.append((next(x.decode() for a,_,x in m if a==4),[x.decode() for a,_,x in m if a==1],[x.decode() for a,_,x in m if a==2],dict(attr(x) for a,_,x in m if a==5)))
    I={t[0]:t[1:] for t in (tensor(v) for f,w,v in G if f==5)}
    outs=[next(x.decode() for a,_,x in msg(v) if a==1) for f,w,v in G if f==12]
    ins=[next(x.decode() for a,_,x in msg(v) if a==1) for f,w,v in G if f==11]
    return N,I,ins,outs
if __name__=='__main__':
    N,I,i,o=load('u2netp.onnx');print(collections.Counter(n[0] for n in N),[x for x in i if x not in I],o,len(I))
    print(collections.Counter(str({k:v for k,v in n[3].items()}) for n in N if n[0]=='Conv'))
    for n in N[:6]:print(n[:3],{k:str(v)[:60] for k,v in n[3].items()})
    for n in N:
        if n[0] in('Resize','Upsample','MaxPool'):print(n[0],n[1],{k:str(v)[:40] for k,v in n[3].items()});break
    print([ (n[0],n[1],n[2]) for n in N[-12:]])
