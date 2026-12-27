import subprocess,sys,re
L='/usr/lib/llvm-18/bin/'; o=sys.argv[1]
sec={}
for l in subprocess.run([L+'llvm-readelf','-SW',o],capture_output=True,text=True).stdout.split('\n'):
    m=re.match(r'\s*\[\s*(\d+)\]\s+(\S+)\s+(\S+)\s+\S+\s+\S+\s+\S+\s+\S+\s+([A-Z]*)',l)
    if m: sec[m.group(1)]=(m.group(2),'X' in m.group(4))
sym={}
for l in subprocess.run([L+'llvm-readelf','-sW',o],capture_output=True,text=True).stdout.split('\n'):
    p=l.split()
    if len(p)>=7 and p[0].endswith(':'): sym[p[7] if len(p)>7 else '']=(p[3],p[6])
n=b=0; und=set()
for l in subprocess.run([L+'llvm-readelf','-rW',o],capture_output=True,text=True).stdout.split('\n'):
    if l.startswith('Relocation section'): cur=l.split("'")[1]; continue
    p=l.split()
    if len(p)<5 or not p[2].startswith('R_'): continue
    if 'debug' in cur or 'eh_frame' in cur: continue
    if p[2] in('R_AARCH64_CALL26','R_AARCH64_JUMP26'): continue
    n+=1; t,x=sym.get(p[4],('?','?'))
    s=sec.get(p[4]) or sec.get(x)
    if (p[4].startswith('.text')) or (s and s[1]): b+=1; print('LANGGAR',cur,p[2],p[4])
    if x=='UND': und.add(p[4])
    if t=='?' and not p[4].startswith('.'): print('tak kenal',p[4])
print('relokasi alamat',n,'langgar',b,'luar',len(und),'bukan cmt:',sorted(u for u in und if not u.startswith('cmt_')))
