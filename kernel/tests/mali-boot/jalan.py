# jalan.py <c|rust> [saat maksimum] [append]: but kernel ujian, simpan log penuh dan baris T:
import sys,time,re,os; from qk import K
v=sys.argv[1]; T=os.environ.get('T',''); lim=int(sys.argv[2]) if len(sys.argv)>2 else 100; L=open('hitam.txt').read().split()
k=K('Image.'+v,'sym.'+v,'norandmaps printk.devkmsg=on loglevel=3 rdinit=/init initcall_blacklist='+','.join(L)+' '+(sys.argv[3] if len(sys.argv)>3 else ''),initrd=os.environ.get('RD','rd.gz'),dtb='mali.dtb',tag=v+T,smp=int(os.environ.get('SMP','2')),lagi=os.environ.get('QX','').split())
t=time.time(); log=''; same=0
while time.time()-t<lim:
    time.sleep(3)
    try: n=k.log()
    except Exception as e: print('baca',e); break
    same=same+1 if n==log and n else 0; log=n
    if 'T: END' in n or 'end Kernel panic' in n: break
    if same>=12: print('SENYAP'); break
if k.p.poll() is None and same>=12: print(k.cmd('info registers -a').count('PC='))
k.tutup(); open('log.'+v+T,'w').write(log); R=[re.sub(r'^\[ *[\d.]+\] ','',l) for l in log.split('\n')]
open('t.'+v+T,'w').write('\n'.join(l for l in R if l.startswith('T: ')))
bad=[l for l in log.split('\n') if re.search(r'WARNING:|WARN at|BUG|Unable to handle|Internal error|Kernel panic|CFI failure|rcu.*stall|blocked for|model:|scheduling while|sleeping function|Oops',l)]
open('w.'+v+T,'w').write('\n'.join(sorted({re.sub(r'\d+','N',re.sub(r'^\[ *[\d.]+\] ','',re.sub(r'(cmh_|cmt_|cmr_[a-z_]*?_)?(?=kbase)','',b,count=1))) for b in bad})))
print(v,'%.0fs'%(time.time()-t),'baris',len(R),'T',sum(l.startswith('T: ') for l in R),'tamat','T: END' in log,'masalah',len(bad)); print('\n'.join(b[:170] for b in bad[:12]))
