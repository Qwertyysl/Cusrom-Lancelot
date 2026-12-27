import re,subprocess
for r in range(14):
    subprocess.run('./satukan/target/release/satukan w3 krat > s.log 2>&1',shell=True)
    p=subprocess.run('./kompil.sh krat krat.o > k.log 2>&1',shell=True)
    L=set(open('legap.txt').read().split()); t=open('k.log').read()
    e=[x for x in re.split(r'\n(?=error)',t) if x.startswith('error')]
    need={n for x in e for n in re.findall(r'\b\w+\b',' '.join(re.findall(r'`([^`]*)`',x.split('\n  |')[0]+' '.join(x.split('\n')[:3])+' '.join(re.findall(r'(?:type|for|struct|union)[^`\n]*`[^`]*`',x)))))}&L
    print(r,'ralat',len(e),'buka',sorted(need)[:8],len(need))
    if not need: break
    open('legap.txt','w').write('\n'.join(sorted(L-need)))
