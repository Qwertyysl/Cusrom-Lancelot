# simbol-rom.py <Image> <keluar>: nama daripada jadual kallsyms (4.19, .align 8 = 256 bait) dalam Image keluaran
import struct,sys,re
d=open(sys.argv[1],'rb').read(); A=lambda x:(x+255)&~255
z=[m.start() for m in re.finditer(re.escape(b''.join(bytes([c,0]) for c in b'0123456789')),d)][0]
for s in range(z&~255,z-4096,-256):
    p=s; T=[]
    for _ in range(256): e=d.index(b'\0',p); T.append(d[p:e]); p=e+1
    if T[48:58]==[bytes([c]) for c in b'0123456789']: break
else: sys.exit('token')
m=s
while 1:   # penanda (u64 menaik dari 0) berakhir sebelum s
    m-=256
    v=struct.unpack_from('<2Q',d,m)
    if v[0]==0 and 256<v[1]<20000: break
k=len([x for x in struct.unpack_from('<%dQ'%((s-m)//8),d,m) if x])+1
for p in range(m-256,0,-256):
    n,=struct.unpack_from('<Q',d,p)
    if (k-1)*256<n<=k*256: break
c=p+256; f=open(sys.argv[2],'w')
for _ in range(n): l=d[c]; x=b''.join(T[i] for i in d[c+1:c+1+l]).decode(); f.write('0 %s %s\n'%(x[0],x[1:])); c+=1+l
print(sys.argv[1],n,'simbol; hujung tepat',A(c)==m)
