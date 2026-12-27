import re,glob,os,json,subprocess
from collections import Counter
sh=lambda n:n[11:] if n.startswith('mali_kbase_') else n
def baca(p):
    F={}; cur=None
    for l in open(p,errors='replace'):
        if l.startswith('define '):
            m=re.search(r'@"?([\w.$]+)"?\(',l); cur=m.group(1); F[cur]=Counter()
        elif cur and l.startswith('}'): cur=None
        elif cur and re.search(r'\b(call|invoke|callbr)\b',l):
            if ' asm ' in l: F[cur]['<asm>']+=1; continue
            z=re.sub(r'\b(dereferenceable|dereferenceable_or_null|captures|range|align|memory|initializes|sret|byval)\([^@%]*?\)(?=\s)','',l); z=re.sub(r'\b(range)\(.*?\)','',z)
            z=z[re.search(r'\b(call|invoke)\b',z).end():]
            m=re.search(r'([@%])"?([\w.$]+)"?\(',z)
            if not m: F[cur]['<?>']+=1; continue
            if m.group(1)=='%': F[cur]['<penunjuk>']+=1; continue
            if m.group(2).startswith('llvm.'): continue
            F[cur][m.group(2)]+=1
    return F
units=re.findall(r'cfg\(unit_(\w+)\)',open('krat/cusrom_mali.rs').read())
src={sh(os.path.basename(p)[:-3]):p for p in glob.glob('cir/*.ll')}
C={u:baca(src[u]) for u in units}
R0=baca('krat.ll'); raw=[k for k in R0]+[x for v in R0.values() for x in v]
raw=sorted({x for x in raw if x.startswith('_R')}); dem=dict(zip(raw,subprocess.run(['/usr/lib/llvm-18/bin/llvm-cxxfilt']+raw,capture_output=True,text=True).stdout.split('\n')))
def rn(n):
    if n.startswith('_R'):
        d=re.sub(r'<.*','',dem[n]) if not dem[n].startswith('<') else dem[n]
        p=d.split('::'); return p[-1] if len(p)>1 else d
    if n.startswith('cmr_'):
        for u in sorted(units,key=len,reverse=True):
            if n[4:].startswith(u+'_'): return n[5+len(u):]
    if n.startswith(('cmt_','cmh_')): return n[4:]
    return n
def ru(n):
    if n.startswith('_R'): 
        p=dem[n].split('::'); return p[1] if len(p)>2 else None
    if n.startswith('cmr_'):
        for u in sorted(units,key=len,reverse=True):
            if n[4:].startswith(u+'_'): return u
R={}
for k,v in R0.items():
    c=Counter()
    for a,b in v.items(): c[rn(a)]+=b
    R.setdefault(rn(k),[]).append((ru(k),c))
