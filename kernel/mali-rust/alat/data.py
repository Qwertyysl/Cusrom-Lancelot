# banding setiap objek data C lwn Rust: saiz, bait, sasaran relokasi
import glob,os,re,subprocess,sys
from elftools.elf.elffile import ELFFile
from elftools.elf.relocation import RelocationSection
class O:
    def __init__(s,p):
        s.e=ELFFile(open(p,'rb')); s.sec=list(s.e.iter_sections()); st=s.e.get_section_by_name('.symtab'); s.sy=list(st.iter_symbols()); s.rel={}
        s.dat={}
        for i,x in enumerate(s.sec):
            if isinstance(x,RelocationSection):
                d=s.rel.setdefault(x['sh_info'],{})
                for r in x.iter_relocations(): d[r['r_offset']]=(r['r_info_type'],s.sy[r['r_info_sym']],r['r_addend'])
    def bytes(s,i):
        if i not in s.dat: x=s.sec[i]; s.dat[i]=b'\0'*x['sh_size'] if x['sh_type']=='SHT_NOBITS' else x.data()
        return s.dat[i]
    def data(s):
        for y in s.sy:
            i=y['st_shndx']
            if y['st_info']['type']=='STT_OBJECT' and isinstance(i,int): yield y,i
def norm(n):
    if n.startswith('_R'): n=dem.get(n,n)
    n=re.sub(r'\.\d+$','',n); return n.split('.')[-1] if '.' in n and not n.startswith('.') else n
def isi(o,i,off,sz,depth=0):
    b=bytearray(o.bytes(i)[off:off+sz]); R=[]
    for k,(t,y,a) in sorted(o.rel.get(i,{}).items()):
        if off<=k<off+sz:
            ln=4 if t in(258,261) else 8
            b[k-off:k-off+ln]=b'\0'*ln; R.append((k-off,sasar(o,y,a,depth)))
    return bytes(b),R
def sasar(o,y,a,depth):
    i=y['st_shndx']; n=y.name
    if not isinstance(i,int): return ('S',nama(n),a)
    x=o.sec[i]
    if y['st_info']['type']=='STT_SECTION' or n.startswith(('.L','anon.','alloc_','.Lanon')) or not n:
        off=y['st_value']+a
        for z,j in o.data():
            if j==i and z['st_value']<=off<z['st_value']+z['st_size'] and not z.name.startswith(('.L','anon','alloc_')): return ('S',nama(z.name),off-z['st_value'])
        if x['sh_flags']&4:
            for z in o.sy:
                if z['st_shndx']==i and z['st_info']['type']=='STT_FUNC' and z['st_value']==off: return ('S',nama(z.name),0)
        b=o.bytes(i); 
        if x['sh_flags']&0x20 or 'str' in x.name or depth>2: return ('T',b[off:b.index(b'\0',off)])
        e=b.find(b'\0',off); return ('T',b[off:e])
    return ('S',nama(n),a)
def nama(n):
    n=norm(n)
    for p in('cmt_','cmr_','cmh_','cmp_'):
        if n.startswith(p): n=n[4:]
    for u in U:
        if n.startswith(u+'_') and n[len(u)+1:] in CN.get(u,()): return n[len(u)+1:]
    return n.split('::')[-1]
sh=lambda n:n[11:] if n.startswith('mali_kbase_') else n
r=O('krat.o'); raw=[y.name for y in r.sy if y.name.startswith('_R')]
dem=dict(zip(raw,subprocess.run(['/usr/lib/llvm-18/bin/llvm-cxxfilt']+raw,capture_output=True,text=True).stdout.split('\n')))
units=re.findall(r'cfg\(unit_(\w+)\)',open('krat/cusrom_mali.rs').read()); src={sh(os.path.basename(p)[:-2]):p for p in glob.glob('cobj/*.o')}
C={u:O(src[u]) for u in set(units)}; U=sorted(C,key=len,reverse=True); CN={u:{norm(y.name) for y in o.sy if y.name} for u,o in C.items()}
R={}
for y,i in r.data():
    n=y.name; d=dem.get(n,n); u=None
    m=re.match(r'\w+(?:\[\w+\])?::(\w+)::(.*)',d)
    if m: u,n=m.group(1),m.group(2).split('::')[-1]
    elif n.startswith('cmr_'):
        for k in U:
            if n[4:].startswith(k+'_') and n[5+len(k):] in CN[k]: u,n=k,n[5+len(k):]; break
    R.setdefault((u,n),[]).append((y,i))
ok=0; miss=[]; bad=[]
skip=re.compile(r'^(__(ksym|kstr|crc|param|UNIQUE|tracepoint|tpstr|bpf|event|exitcall|initcall|func__|FUNCTION__|warned|already|key)|___?tp|_entry|descriptor|print_fmt|event_|trace_event|str__|__compound|__print|symbols|str$)')
for u,o in C.items():
    for y,i in o.data():
        n=norm(y.name)
        sec=o.sec[i].name
        if skip.match(n) or sec.startswith(('___ksym','__ksym','__param','.modinfo','__tracep','_ftrace','__jump','__bug','.discard','__verbose')): continue
        c=R.get((u,n)) or R.get((None,n))
        if not c: miss.append((u,n,y['st_size'],sec)); continue
        a=isi(o,i,y['st_value'],y['st_size']); g=0
        for z,j in c:
            b=isi(r,j,z['st_value'],z['st_size'])
            if a==b: g=1; break
        if g: ok+=1
        else: bad.append((u,n,y['st_size'],[z['st_size'] for z,j in c],a,b))
print('sama',ok,'beza',len(bad),'tiada',len(miss))
for x in bad[:40]:
    a,b=x[4],x[5]; d=[k for k in range(min(len(a[0]),len(b[0]))) if a[0][k]!=b[0][k]][:4]; q=[(p,s) for p,s in zip(a[1],b[1]) if p!=s][:2]
    print('BEZA',x[:4],'bait',d,'rel',len(a[1]),len(b[1]),q)
for x in miss: print('TIADA',x)
