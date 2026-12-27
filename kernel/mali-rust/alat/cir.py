import json,subprocess,os
from concurrent.futures import ThreadPoolExecutor
P='/tmp/claude-0/s/113542240247/scratchpad/port/'
def f(x):
    n=os.path.basename(x['file'])[:-2]
    if n=='cusrom_mali_glue': return None
    g=list(x['arguments']); i=g.index('-o'); g=g[:i]+[a for a in g[i+2:] if a not in(x['file'],'-c') and not a.endswith('/'+n+'.c')]
    g[0]='/usr/lib/llvm-18/bin/clang'
    g+=['-w','-fno-lto','-fno-discard-value-names','-fno-sanitize=cfi','-fno-data-sections','-S','-emit-llvm','-Xclang','-disable-llvm-passes','-o',P+'cir/'+n+'.ll',x['file']]
    r=subprocess.run(g,cwd=x['directory'],capture_output=True,text=True); return (n,r.returncode,r.stderr[:300]) if r.returncode else None
a=json.load(open(P+'all.json'))
with ThreadPoolExecutor(4) as e: b=[y for y in e.map(f,a) if y]
print(len(a)-len(b),'ok',b[:4])
