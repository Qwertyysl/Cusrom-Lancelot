import json,re,glob,os,sys
S,M,OUT=sys.argv[1:4]
F=json.load(open('fn.json'));T=json.load(open('st.json'));B=json.load(open('krat/bantu.json'));C=json.load(open('krat/cfi.json'))
short=lambda n:n[len('mali_kbase_'):] if n.startswith('mali_kbase_') else n
src={short(os.path.basename(x['file'])[:-2]):x['file'] for x in json.load(open('all.json'))}
units=re.findall(r'cfg\(unit_(\w+)\)',open('krat/cusrom_mali.rs').read())
inc=[]
for u in units:
    d=os.path.dirname(os.path.relpath(src[u],M)); dep=0
    for l in open(src[u]):
        if re.match(r'\s*#\s*if',l): dep+=1
        if re.match(r'\s*#\s*endif',l): dep-=1
        m=re.match(r'\s*#\s*include\s*([<"])([^>"]+)[>"]',l)
        if m and dep==0:
            h=m.group(2)
            if m.group(1)=='"' and os.path.exists(os.path.join(M,d,h)): h=os.path.normpath(os.path.join(d,h))
            if h not in inc and 'mipe_gen_header' not in h and 'mali_kbase_mipe_proto' not in h and not h.endswith('states.h'): inc.append(h)
inc.append('mali_power_gpu_frequency_trace.h')
ty=lambda t:t if not re.search(r'\(\*|\[',t) else '__typeof__(%s)'%t
def proto(name,f,attr=''):
    r,a=f[0],f[1]; return '%s%s %s(%s)'%(attr,ty(r),name,', '.join('%s a%d'%(ty(x),i) for i,x in enumerate(a)) or 'void')
def body(name,f): return '{ %s%s(%s); }'%('' if f[0]=='void' else 'return ',name,', '.join('a%d'%i for i in range(len(f[1]))))
o=['''/* SPDX-License-Identifier: GPL-2.0 */
/*
 * C side of the Rust Mali driver (cusrom_mali_penuh). Generated, do not edit.
 *
 * cmh_*: kernel functions that only exist as inline code or macros in the headers
 * cmt_*: addresses handed to the kernel as callbacks; the symbol is the CFI jump table
 *        entry, so an indirect call from the kernel passes its CFI check
 * cmp_*: barriers, WARN and register access
 */
#define CUSROM_MALI_SOKONGAN 1''']
o+=['#include <%s>'%h for h in inc]
o+=['#include "cusrom_mali_unit.h"','','#pragma clang diagnostic ignored "-Wmissing-prototypes"','#pragma clang diagnostic ignored "-Wvisibility"','']
tags=sorted({m for v in F.values() for x in v.values() for t in [x[0]]+x[1] for m in re.findall(r'struct (\w+)',t)})
o+=['struct %s;'%t for t in tags]+['']
o+=['''int cmp_warn(int cond, const char *file, int line)
{
	if (unlikely(cond)) {
		pr_warn("mali: WARN at %s:%d\\n", file, line);
		WARN_ON(1);
	}
	return cond;
}

int cmp_warn_once(int cond, const char *file, int line)
{
	static bool once;

	if (unlikely(cond) && !once) {
		once = true;
		return cmp_warn(cond, file, line);
	}
	return cond;
}

void __noreturn cmp_bug(const char *file, int line)
{
	pr_emerg("mali: BUG at %s:%d\\n", file, line);
	BUG();
}

void cmp_mb(void) { mb(); }
void cmp_rmb(void) { rmb(); }
void cmp_wmb(void) { wmb(); }
void cmp_smp_mb(void) { smp_mb(); }
void cmp_smp_rmb(void) { smp_rmb(); }
void cmp_smp_wmb(void) { smp_wmb(); }
void cmp_might_sleep(void) { might_sleep(); }
int cmp_cond_resched(void) { return cond_resched(); }
struct task_struct *cmp_current(void) { return current; }
int cmp_static_key_on(struct static_key *k) { return static_key_enabled(k); }
unsigned int cmp_readl(const volatile void __iomem *a) { return readl(a); }
void cmp_writel(unsigned int v, volatile void __iomem *a) { writel(v, a); }
unsigned int cmp_load_acquire(const unsigned int *p) { return smp_load_acquire(p); }
void cmp_store_release(unsigned int *p, unsigned int v) { smp_store_release(p, v); }

int cmp_get_user(void *to, const void __user *from, unsigned long n)
{
	if (copy_from_user(to, from, n)) {
		memset(to, 0, n);
		return -EFAULT;
	}
	return 0;
}

int cmp_put_user(void __user *to, const void *from, unsigned long n)
{
	return copy_to_user(to, from, n) ? -EFAULT : 0;
}
''']
smc=open(M+'/mali_kbase_smc.c').read(); i=smc.index('#ifndef __asmeq'); j=smc.index('u64 kbase_invoke_smc_fid(')
s=smc[i:j].replace('static noinline u64 invoke_smc_fid','u64 invoke_smc_fid'); o+=['#ifdef CUSROM_MALI_UNIT_smc',s.strip(),'#endif','']
o.append('/* inline kernel functions */')
for n in B:
    f=next(iter(F[n].values())); o.append(proto('cmh_'+n,f)+' '+body({'static_key_false':'static_key_enabled','static_key_true':'static_key_enabled'}.get(n,'('+n+')'),f))
o+=['','/* callbacks */','#define CFI_ENTRY __attribute__((cfi_canonical_jump_table))']
long={short(k):k for v in F.values() for k in v}
for k,v in sorted(C.items(),key=lambda x:(x[1]['unit'] if x[1]['statik'] else '',x[0])):
    n=v['nama']; f=F[n].get(long.get(v['unit'],''),next(iter(F[n].values())))
    g=v['statik'] and v['unit']!='kepala'
    if g: o.append('#ifdef CUSROM_MALI_UNIT_'+v['unit'])
    if v['statik']: o.append('extern '+proto(v['sasaran'],f)+';'); tgt=v['sasaran']
    else:
        tgt='('+n+')'
        if not v['inline']: o.append('extern '+proto(n,f)+';')
    o.append(proto('CFI_ENTRY '+k,f).replace('CFI_ENTRY '+k,k) if 0 else 'CFI_ENTRY '+proto(k,f)+' '+body(tgt,f))
    if g: o.append('#endif')
o+=['','/* exported symbols */']
for u in units:
    e=re.findall(r'(?m)^(EXPORT_SYMBOL(?:_GPL)?\(\w+\));',re.sub(r'/\*.*?\*/','',open(src[u]).read(),flags=re.S))
    if u in('hwcnt_types','hwcnt_gpu') or not e: continue
    defined=set(re.findall(r'fn (\w+)',open('krat/%s.rs'%u).read()))|set(re.findall(r'static mut (\w+)',open('krat/%s.rs'%u).read()))
    e=[x for x in e if re.search(r'\((\w+)\)',x).group(1) in defined]
    if e: o+=['#ifdef CUSROM_MALI_UNIT_'+u]+[x+';' for x in e]+['#endif']
cl=open(src['core_linux']).read(); tr=cl[cl.index('#define CREATE_TRACE_POINTS'):]; tr=tr[:tr.index('#ifdef CONFIG_MALI_GATOR_SUPPORT')]
ver=cl[cl.index('MODULE_LICENSE('):cl.index('#define CREATE_TRACE_POINTS')]
o+=['','#ifdef CUSROM_MALI_UNIT_gpuprops','extern u8 cmr_gpuprops_override_l2_size, cmr_gpuprops_override_l2_hash;','extern u32 cmr_gpuprops_l2_hash_values[ASN_HASH_COUNT];','extern int cmr_gpuprops_num_override_l2_hash_values;',
'module_param_named(override_l2_size, cmr_gpuprops_override_l2_size, byte, 0000);','module_param_named(override_l2_hash, cmr_gpuprops_override_l2_hash, byte, 0000);',
'module_param_array_named(l2_hash_values, cmr_gpuprops_l2_hash_values, uint, &cmr_gpuprops_num_override_l2_hash_values, 0000);','#endif',
'#ifdef CUSROM_MALI_UNIT_pm_driver','extern bool corestack_driver_control;','module_param(corestack_driver_control, bool, 0444);','#endif',
'#ifdef CUSROM_MALI_UNIT_timeline','extern const struct kernel_param_ops cmr_timeline_kbase_global_unprivileged_profiling_ops;','extern int cmr_timeline_kbase_unprivileged_global_profiling;',
'module_param_cb(kbase_unprivileged_global_profiling, &cmr_timeline_kbase_global_unprivileged_profiling_ops, &cmr_timeline_kbase_unprivileged_global_profiling, 0600);','#endif',
'#ifdef CUSROM_MALI_UNIT_core_linux','extern struct platform_driver cmr_core_linux_kbase_platform_driver;','module_platform_driver(cmr_core_linux_kbase_platform_driver);',ver.strip(),tr.strip(),'#endif','']
open(OUT+'/cusrom_mali_sokongan.c','w').write('\n'.join(o)+'\n')
# semakan susun atur
R=open('krat/jenis.rs').read()
# c2rust menyimpan bitfield sebagai [u8; N] dan hilang penjajaran asalnya
nal=0
for k,(tag,sz,al,L) in T.items():
    if any(x[1]<0 for x in L):
        R,c=re.subn(r'#\[repr\(C\)\]\npub (struct|union) %s \{'%k,r'#[repr(C, align(%d))]\npub \1 %s {'%(al,k),R); nal+=c
open('krat/jenis.rs','w').write(R); print('align bitfield',nal)
defs={m.group(2):m for m in re.finditer(r'pub (struct|union) (\w+) \{(.*?)\n\}',R,re.S)}
ci=['/* layout of every struct the Rust driver mirrors; a mismatch stops the build */','#include "cusrom_mali_sokongan.h"' if 0 else '']; ri=['//! Susun atur struct mesti sama dengan C (separuh lagi dalam cusrom_mali_susun.c).','use super::jenis::*;','use core::mem::{align_of, offset_of, size_of};']
ntag=nof=0
KW=set('type ref in move use match final priv override async box where loop fn self mod impl try abstract virtual yield dyn as crate pub trait unsafe let mut become macro do gen'.split())
def walk(L,i,cp,rp,stop,base,oc,orr,name):
    global nof
    an=0
    while i<len(L):
        n,off,sz=L[i]
        if n=='}': return i+1
        sub=i+1<len(L) and L[i+1][0].endswith('{')
        if off<0:
            if not n: an+=1
            i+=1; continue
        if n:
            r=n+'_0' if n in KW else n
        else: r='c2rust_unnamed'+('_%d'%(an-1) if an else ''); an+=1
        if off%8==0:
            if n: oc.append((cp+n,(base+off)//8))
            orr.append((rp+r,(base+off)//8)); nof+=1
        i+=1
        if sub: i=walk(L,i+1,cp+(n+'.' if n else ''),rp+r+'.',True,base+off,oc,orr,name)
    return i
loc=set()
for u in src: loc|=set(re.findall(r'(?m)^(?:struct|union)\s+(\w+)\s*\{',open(src[u]).read()))|set(re.findall(r'(?m)^\}\s*(\w+);',open(src[u]).read()))
for k,(tag,sz,al,L) in sorted(T.items()):
    d=defs.get(k)
    if not d or '_legap' in d.group(3): continue
    if sz<0: continue
    oc=[];orr=[];walk([tuple(x) for x in L],0,'','',False,0,oc,orr,k); ntag+=1
    cn=(tag+' '+k).strip()
    if k not in loc: ci.append('_Static_assert(sizeof(%s) == %d, "%s");'%(cn,sz,k))
    if k not in loc: ci+=['_Static_assert(offsetof(%s, %s) == %d, "%s.%s");'%(cn,a,b,k,a) for a,b in oc]
    ri.append('const _: () = assert!(size_of::<%s>() == %d && align_of::<%s>() == %d);'%(k,sz,k,al))
    ri+=['const _: () = assert!(offset_of!(%s, %s) == %d);'%(k,a,b) for a,b in orr]
json.dump(inc,open('inc.json','w'))
open(OUT+'/cusrom_mali_susun.c','w').write('/* SPDX-License-Identifier: GPL-2.0 */\n'+'\n'.join('#include <%s>'%h for h in inc)+'\n'+'\n'.join(ci)+'\n')
open('krat/susun.rs','w').write('\n'.join(ri)+'\n')
l=open('krat/cusrom_mali.rs').read()
if 'mod susun' not in l: open('krat/cusrom_mali.rs','w').write(l+'mod susun;\n')
open(OUT+'/cusrom_mali_unit.h','w').write('/* driver files built from Rust, unless CUSROM_MALI_C on the make command line names them */\n'+''.join('#ifndef CUSROM_MALI_C_%s\n#define CUSROM_MALI_UNIT_%s 1\n#endif\n'%(u,u) for u in units))
bn={u:os.path.basename(src[u])[:-2] for u in units}
open(OUT+'/cusrom_mali_unit.mk','w').write('''# Whole driver in Rust (test builds only). CUSROM_MALI_PENUHC is the rustc wrapper;
# CUSROM_MALI_C="mem js" keeps those files in C, to find the one that misbehaves.
cusrom_mali_semua := \\
'''+' \\\n'.join('\t%s:%s'%(u,bn[u]) for u in units)+'''

cusrom_mali_unit := $(foreach u,$(cusrom_mali_semua),$(if $(filter $(firstword $(subst :, ,$(u))),$(CUSROM_MALI_C)),,$(u)))
cusrom_mali_ganti := $(foreach u,$(cusrom_mali_unit),$(lastword $(subst :, ,$(u))).o)
mali_kbase-y := $(foreach o,$(mali_kbase-y) $(mali_kbase-m),$(if $(filter $(notdir $(o)),$(cusrom_mali_ganti)),,$(o)))
obj-y := $(foreach o,$(obj-y),$(if $(filter $(notdir $(o)),$(cusrom_mali_ganti)),,$(o)))
mali_kbase-y += rust/cusrom_mali_penuh.o rust/cusrom_mali_sokongan.o rust/cusrom_mali_susun.o
cusrom_mali_cfg := $(foreach u,$(cusrom_mali_unit),--cfg unit_$(firstword $(subst :, ,$(u))))
cusrom_mali_def := $(foreach u,$(CUSROM_MALI_C),-DCUSROM_MALI_C_$(u))
CFLAGS_cusrom_mali_sokongan.o += $(cusrom_mali_def) -I$(src)/rust
CFLAGS_cusrom_mali_susun.o += -I$(src)/rust

quiet_cmd_cusrom_mali_penuh = RUSTC   $@
      cmd_cusrom_mali_penuh = $(CUSROM_MALI_PENUHC) $(cusrom_mali_cfg) -o $@ $<

$(obj)/rust/cusrom_mali_penuh.o: $(src)/rust/cusrom_mali.rs $(wildcard $(src)/rust/*.rs) FORCE
	$(call if_changed,cusrom_mali_penuh)
''')
print('unit',len(units),'cmh',len(B),'cmt',len(C),'struct',ntag,'offset',nof,'tiada C:',[k for k in defs if k not in T and '_legap' not in defs[k].group(3)][:0])

# SPDX krat: setiap fail Rust ialah terjemahan fail C Arm/MediaTek
for u in units+['kepala','jenis','luar','susun','cusrom_mali']:
    p='krat/%s.rs'%u; b=open(p).read()
    if b.startswith('// SPDX'): continue
    s=os.path.relpath(src[u],M) if u in src else 'the midgard headers'
    y=re.search(r'COPYRIGHT ([\d-]+) ARM',open(src[u]).read()) if u in src else None
    c='// (C) COPYRIGHT %s ARM Limited. All rights reserved.\n'%y.group(1) if y else ('// (C) COPYRIGHT 2010-2021 ARM Limited. All rights reserved.\n' if u not in src else '// Copyright (C) MediaTek Inc.\n')
    open(p,'w').write('// SPDX-License-Identifier: GPL-2.0\n'+c+'// Rust translation of %s (Mali r32p1). Generated by kernel/mali-rust/alat, do not edit.\n'%s+b)
