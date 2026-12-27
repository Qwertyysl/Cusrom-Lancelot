import re,signal;signal.signal(signal.SIGPIPE,signal.SIG_DFL)
t=open('k.log').read(); b=re.split(r'\n(?=error)',t); seen={}
for x in b:
    m=re.match(r'error(\[E\d+\])?: (.*)',x)
    if m: seen.setdefault((m.group(1),re.sub(r'`[^`]*`','X',m.group(2))),[]).append(x)
for k,v in seen.items():
    print('#####',len(v)); [print(x[:560]) for x in v[:2]]
