# qk.py: jalankan kernel dalam QEMU, baca log kernel terus dari memori
import subprocess,struct,time,os,re,socket
D=os.path.dirname(os.path.abspath(__file__))
class K:
    def __init__(s,image,sym,append='',initrd=None,dtb=None,smp=2,mem=1024,tag='a',lagi=()):
        s.t=D+'/t_'+tag; os.makedirs(s.t,exist_ok=True); s.sym={}
        for l in open(sym):
            p=l.split()
            if len(p)==3: s.sym.setdefault(p[2],int(p[0],16)); s.sym.setdefault(p[2].split('.')[0],int(p[0],16)) if p[1] in 'bBdD' else 0
        if os.path.exists(s.t+'/mon'): os.remove(s.t+'/mon')
        c=['qemu-system-aarch64','-M','virt,gic-version=3','-cpu','cortex-a55','-smp',str(smp),'-m',str(mem),'-kernel',image,'-append','nokaslr log_buf_len=16M panic=0 '+append,'-display','none','-serial','none','-monitor','unix:%s/mon,server,nowait'%s.t]
        if initrd: c+=['-initrd',initrd]
        if dtb: c+=['-dtb',dtb]
        c+=list(lagi)
        s.p=subprocess.Popen(c,stdout=-3,stderr=open(s.t+'/err','w')); s.s=None
    def cmd(s,x):
        if s.s is None:
            for _ in range(50):
                try: s.s=socket.socket(socket.AF_UNIX); s.s.connect(s.t+'/mon'); break
                except OSError: s.s=None; time.sleep(.1)
            s.s.settimeout(20); s._r()
        s.s.send((x+'\n').encode()); return s._r()
    def _r(s):
        b=b''
        while not b.endswith(b'(qemu) '): b+=s.s.recv(65536)
        return b.decode(errors='replace')
    def phys(s,a,n):
        f=s.t+'/m.bin'; s.cmd('pmemsave 0x%x 0x%x "%s"'%(a,n,f)); return open(f,'rb').read()
    def pa(s,v): return v-0xffffffc000000000+0x40000000 if v>=0xffffffc000000000 else v-s.sym["_text"]+0x40080000
    def u(s,n,sz): return int.from_bytes(s.phys(s.pa(s.sym[n]),sz),'little')
    def log(s):
        s.ms=0x40000000
        try: b=s.u('log_buf',8); L=s.u('log_buf_len',4) if 'log_buf_len' in s.sym else 1<<24; a=s.u('log_first_idx',4); z=s.u('log_next_idx',4)
        except (OSError,ValueError): return ''
        if not b or not L: return ''
        if b>=0xffffffc000000000: b=b-0xffffffc000000000+s.ms
        else: b=s.pa(b)
        d=s.phys(b,L); o=[]; p=a; n=0
        while p!=z and n<400000:
            n+=1; ts,l,tl,dl,fac,fl=struct.unpack_from('<QHHHBB',d,p)
            if l==0: p=0; continue
            o.append('[%9.4f] %s'%(ts/1e9,d[p+16:p+16+tl].decode(errors='replace'))); p+=l
        return '\n'.join(o)
    def tutup(s): s.p.kill(); s.p.wait()
