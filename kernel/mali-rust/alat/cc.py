import json,os,re,shlex,sys
S,P=sys.argv[1:3]; O=S+'/kout2'; K=S+'/kclean'
out=[]
for d,_,fs in os.walk(O+'/'+P):
    for f in fs:
        if not f.endswith('.o.cmd'): continue
        t=open(os.path.join(d,f)).read()
        m=re.match(r'cmd_\S+ := (.*)',t.split('\n')[0])
        if not m or not m.group(1).startswith('clang '): continue
        a=shlex.split(m.group(1).split(' ; ')[0]); src=a[-1]
        if not src.endswith('.c'): continue
        drop=('-flto','-fsanitize','-fno-sanitize','-fsplit-lto','-Wp,-MD','-g','-ftrivial')
        a=[x for x in a if not x.startswith(drop)]
        src=src if src.startswith('/') else os.path.join(O,src)
        out.append(dict(directory=O,file=src,arguments=a))
json.dump(out,open('all.json','w'),indent=1); print(len(out))
