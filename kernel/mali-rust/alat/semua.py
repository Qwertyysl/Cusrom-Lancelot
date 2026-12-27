import json,os,sys
from concurrent.futures import ProcessPoolExecutor
from bersih import bersih
w=os.path.abspath(sys.argv[1])
def f(e):
    try: bersih(e,w,None); return None
    except BaseException as x: return os.path.basename(e['file'])+': '+str(x)[:300]
with ProcessPoolExecutor(4) as p: r=[x for x in p.map(f,json.load(open('all.json'))) if x]
print(len(r),r[:5])
