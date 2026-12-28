# but kernel keluaran (tiada simbol): baca log terus daripada RAM
import subprocess,sys,time,socket,re,os
v=sys.argv[1]; L=sorted({x.split('.')[0] for x in open('hitam.txt').read().split()}); s=f'/tmp/claude-0/s/113542240247/scratchpad/port/q/mon.{v}'; r=f'ram.{v}'
p=subprocess.Popen(['qemu-system-aarch64','-M','virt,gic-version=3','-cpu','cortex-a55','-smp','2','-m','1024','-kernel','Image.'+v,'-initrd','rd.gz','-dtb','bersih.dtb','-append','nokaslr log_buf_len=16M panic=0 norandmaps printk.devkmsg=on loglevel=3 rdinit=/init initcall_blacklist='+','.join(L),'-display','none','-serial','none','-monitor',f'unix:{s},server,nowait'],stderr=open('qe.'+v,'w'))
time.sleep(22); c=socket.socket(socket.AF_UNIX); c.connect(s); time.sleep(.5); c.recv(9999); c.sendall(f'pmemsave 0x40000000 0x40000000 "{os.getcwd()}/{r}"\n'.encode()); time.sleep(.5)
n=-1
while True:
    time.sleep(1); m=os.path.getsize(r) if os.path.exists(r) else 0
    if m==1<<30: break
    if m==n: print('henti',m); break
    n=m
p.kill(); d=open(r,'rb').read(); os.remove(r)
I=[m.start() for m in re.finditer(rb'Booting Linux on physical CPU',d)]; print(v,'mula log',len(I),'T: di',len(re.findall(rb'T: END',d)))
i=max((i for i in I if b'Linux version 4.19' in d[i:i+600]),default=I[0])
t=[x.decode() for x in re.findall(rb'[ -~\t]{8,}',d[i:i+3000000])]
open('log.'+v,'w').write('\n'.join(t)); print(v,len(t),'baris'); 
for x in t[:2]: print('  ',x[:160])
for x in t:
    if re.search(r'Kernel panic|BUG|Unable to handle|Oops|CFI fail|mali0 |T: END|Run /init|WARNING: CPU|T: ',x): print('  ',x[:150])
