import json,os,re,subprocess,sys,bisect
import clang.cindex as ci
ci.Config.set_library_file('/usr/lib/llvm-18/lib/libclang-18.so.1')
CK=ci.CursorKind
def bersih(ent,out,K):
    src=ent['file']; base=os.path.basename(src)[:-2]
    t=open(src).read()
    t=re.sub(r'(?m)^#define CREATE_TRACE_POINTS$','',t)
    if base=='mali_kbase_smc':  # arahan smc kekal dalam C
        i=t.index('static noinline u64 invoke_smc_fid('); j=t.index('u64 kbase_invoke_smc_fid(')
        t=t[:i]+'extern u64 invoke_smc_fid(u64 function_id, u64 arg0, u64 arg1, u64 arg2);\n'+t[j:]
    if base=='mali_kbase_js':  # offsetof dengan indeks pemboleh ubah
        o='list_entry(kbdev->js_data.ctx_list_pullable[js][i].next,\n\t\t\t\tstruct kbase_context,\n\t\t\t\tjctx.sched_info.ctx.ctx_list_entry[js])'
        assert t.count(o)==1; t=t.replace(o,'list_entry(kbdev->js_data.ctx_list_pullable[js][i].next - js,\n\t\t\t\tstruct kbase_context,\n\t\t\t\tjctx.sched_info.ctx.ctx_list_entry[0])')
        o='list_for_each_entry_safe(kctx, n,\n\t\t\t\t &kbdev->js_data.ctx_list_unpullable[js][prio],\n\t\t\t\t jctx.sched_info.ctx.ctx_list_entry[js]) {'
        assert t.count(o)==2; t=t.replace(o,'for (cm_p = kbdev->js_data.ctx_list_unpullable[js][prio].next, cm_n = cm_p->next; cm_p != &kbdev->js_data.ctx_list_unpullable[js][prio]; cm_p = cm_n, cm_n = cm_p->next) {\n kctx = list_entry(cm_p - js, struct kbase_context, jctx.sched_info.ctx.ctx_list_entry[0]);')
        import re as _r
        t,k=_r.subn(r'struct kbase_context \*kctx, \*n;',r'struct kbase_context *kctx; struct list_head *cm_p, *cm_n;',t); assert k==1,k
    if base=='mali_kbase_mem_linux':  # c2rust membuang hujung julat `case A ... B` tanpa amaran
        o='case PFN_DOWN(BASE_MEM_COOKIE_BASE) ...\n\t     PFN_DOWN(BASE_MEM_FIRST_FREE_ADDRESS) - 1: {'
        assert t.count(o)==1
        t=t.replace(o,' '.join('case PFN_DOWN(BASE_MEM_COOKIE_BASE) + %d:'%k for k in range(64))+' BUILD_BUG_ON(PFN_DOWN(BASE_MEM_FIRST_FREE_ADDRESS) - PFN_DOWN(BASE_MEM_COOKIE_BASE) != 64); {')
    # prelude selepas setiap blok #include (makro kernel ditakrif semula setiap kali)
    depth=0; inc=False; hold=False; body=['#line 1 "%s"\n'%src]; pre=os.path.abspath('prelude.h'); cont=False
    L=t.splitlines(True)
    for n,l in enumerate(L,1):
        body.append(l)
        if re.match(r'\s*#\s*if',l): depth+=1
        elif re.match(r'\s*#\s*endif',l): depth-=1
        elif re.match(r'\s*#\s*include',l): hold=True
        nx=L[n] if n<len(L) else ''
        if hold and depth==0 and not re.match(r'\s*#\s*include',nx):
            body.append('#include "%s"\n#line %d "%s"\n'%(pre,n+1,src)); hold=False
    c=out+'/'+base+'.pre.c'
    open(c,'w').write(''.join(body))
    a=[x for x in ent['arguments'][1:]]
    i=a.index('-o'); del a[i:i+2]; a=[x for x in a if x not in('-c',src) and x!=ent['arguments'][-1]]
    a+=['-iquote',os.path.dirname(src)]
    pp=out+'/'+base+'.pp.i'
    r=subprocess.run(['/usr/lib/llvm-18/bin/clang',*a,'-E',c,'-o',pp],cwd=ent['directory'],capture_output=True,text=True)
    if r.returncode: raise SystemExit(r.stderr[:2000])
    s=open(pp,'rb').read()
    marks=[];off=0
    for l in s.split(b'\n'):
        m=re.match(rb'# (\d+) "([^"]*)"',l)
        if m: marks.append((off,m.group(2).decode()))
        off+=len(l)+1
    mo=[m[0] for m in marks]
    fileof=lambda o: marks[max(0,bisect.bisect_right(mo,o)-1)][1]
    keep=[x for x in a if x.startswith(('-std','--target','-f','-m')) and not x.startswith('-fmacro')]
    ix=ci.Index.create()
    tu=ix.parse(pp,args=keep+['-x','cpp-output'],options=0)
    errs=[str(d) for d in tu.diagnostics if d.severity>=3]
    if errs: print('RALAT',base,errs[:5])
    driver=lambda f: '/midgard/' in f or f.endswith(base+'.pre.c')
    cuts=[];inl={}
    for cur in tu.cursor.get_children():
        b,e=cur.extent.start.offset,cur.extent.end.offset
        f=fileof(b)
        if cur.kind==CK.FUNCTION_DECL and cur.is_definition() and (not driver(f) or (f.endswith('.h') and re.search(rb'__builtin_types_compatible_p|\basm\b|__asm__|__label__',s[b:e]))):
            body=[x for x in cur.get_children() if x.kind==CK.COMPOUND_STMT]
            if not body: continue
            bb=body[-1].extent.start.offset
            h=s[b:bb].decode()
            h=re.sub(r'\b(static|inline|__inline__|__inline|extern)\b','',h)
            h=re.sub(r'__attribute__\(\((__?always_inline__|always_inline|__?gnu_inline__|gnu_inline|no_instrument_function|__?unused__|unused|cold|noinline|hot|__noinline__)\)\)','',h)
            h=re.sub(r'(?m)^#.*$','',h); h=' '.join(h.split())
            cuts.append((b,e,'extern '+h+';'))
            inl[cur.spelling]=h
        elif cur.kind.name in('UNEXPOSED_DECL','ASM_STMT') and s[b:b+3] in(b'asm',b'__a'):
            cuts.append((b,e,''))
    for b,e,x in sorted(cuts,reverse=True):
        nl=s[b:e].count(b'\n'); s=s[:b]+x.encode()+s[e:]
    s=re.sub(rb'(?m)^#.*$',b'',s)
    if re.search(rb'\bcase\b[^:;{}"]*\.\.\.',s): raise SystemExit('julat case dalam '+base)
    ci_=out+'/'+base+'.c'
    open(ci_,'wb').write(s)
    json.dump(inl,open(out+'/'+base+'.inl.json','w'))
    d=out+'/db_'+base; os.makedirs(d,exist_ok=True)
    json.dump([dict(directory=out,file=ci_,arguments=['clang',*keep,'-w','-x','c','-c',ci_])],open(d+'/compile_commands.json','w'))
    return d
if __name__=='__main__':
    out=os.path.abspath(sys.argv[1]); os.makedirs(out,exist_ok=True); want=sys.argv[2:]
    for e in json.load(open('all.json')):
        b=os.path.basename(e['file'])[:-2]
        if not want or b in want: print(b,bersih(e,out,None))
