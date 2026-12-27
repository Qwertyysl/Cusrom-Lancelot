exec(open('ircall.py').read())
HD=[p for p in glob.glob('/tmp/claude-0/s/113542240247/scratchpad/kclean/drivers/gpu/mediatek/gpu_mali/mali_valhall/mali-r32p1/drivers/gpu/arm/midgard/**/*.h',recursive=True) if '/csf/' not in p and '/tests/' not in p and '/rust/' not in p and ('/platform/' not in p or 'mt6768' in p)]
abai=set('<?> as_ptr offset is_null wrapping_add wrapping_sub wrapping_mul wrapping_neg is_some is_none offset_from unwrap wrapping_offset printk cmp_warn cmp_warn_once __warn_printk cmp_might_sleep might_fault __range_ok __uaccess_mask_ptr uaccess_enable_not_uao uaccess_disable_not_uao cmp_get_user cmp_put_user cmp_bug elemen panggil bagi baki ke salah memcpy memset memmove __memcpy __memset <asm>'.split())
P={'cmp_writel':'__raw_writel','cmp_readl':'__raw_readl','cmp_current':'get_current','__udelay':'__const_udelay','cmp_static_key_on':'arch_static_branch'}
def peta(c):
    r=Counter()
    for k,v in c.items(): r[P.get(k,k)]+=v
    return r
SRC=set(re.findall(r'(?m)^(?:[\w\s\*]*?)\b(\w+)\s*\([^;{}]*\)\s*\{','\n'.join(open(p,errors='replace').read() for p in [x['file'] for x in json.load(open('all.json'))]+HD)))
same=0;D=[];no=[]
for u in units:
    for n,c in C[u].items():
        r=R.get(n)
        if not r: 
            no.append((u,n)); continue
        rr=[x for x in r if x[0]==u] or r
        c2=Counter({re.sub(r'\.\d+$','',k):v for k,v in c.items() if k and k not in abai}); r2=Counter({k:v for k,v in peta(rr[0][1]).items() if k and k not in abai})
        if c2==r2: same+=1
        else: D.append((u,n,dict(c2-r2),dict(r2-c2)))
print('sama tepat',same,'beza',len(D),'tiada dlm Rust',len(set(n for _,n in no)))
a=Counter();b=Counter()
for d in D: a.update(d[2]); b.update(d[3])
print('KURANG',a.most_common(90)); print('LEBIH',b.most_common(60))
json.dump(D,open('ir.json','w'))

for d in D: print(*d)
N={}
for u,n in no: N.setdefault(n,[]).append(u)
print('TIADA',{n:len(v) for n,v in N.items() if n in SRC})
