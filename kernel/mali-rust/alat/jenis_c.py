# kumpul prototaip C dan susun atur struct daripada unit yang telah dibersihkan
import json,os,sys,glob,re
import clang.cindex as ci
from concurrent.futures import ProcessPoolExecutor
ci.Config.set_library_file('/usr/lib/llvm-18/lib/libclang-18.so.1')
CK=ci.CursorKind; W=sys.argv[1]
need=set(json.load(open('krat/bantu.json')))|{v['nama'] for v in json.load(open('krat/cfi.json')).values()}
jen=set(re.findall(r'pub (?:struct|union) (\w+)',open('krat/jenis.rs').read()))
def lay(t,pre,out,depth=0):
    for f in t.get_fields():
        n='' if '(' in f.spelling else f.spelling; ft=f.type.get_canonical()
        if f.is_bitfield(): out.append((pre+n,-1-f.get_field_offsetof(),f.get_bitfield_width())); continue
        d=ft.get_declaration()
        anon=ft.kind==ci.TypeKind.RECORD and (d.is_anonymous() or not d.spelling or 'unnamed' in d.spelling or 'anonymous' in d.spelling)
        if n or not n: out.append((n,f.get_field_offsetof(),ft.get_size()))
        if anon: out.append((pre+n+'{',f.get_field_offsetof(),0)); lay(ft,'',out,depth+1); out.append(('}',0,0))
def f(n):
    db=json.load(open(f'{W}/db_{n}/compile_commands.json'))[0]
    tu=ci.Index.create().parse(f'{W}/{n}.c',args=[x for x in db['arguments'][1:] if x not in('-c',f'{W}/{n}.c') and not x.endswith('.c')],options=0)
    fn={};st={}
    for c in tu.cursor.get_children():
        if c.kind==CK.FUNCTION_DECL and c.spelling in need:
            fn[c.spelling]=[c.result_type.spelling,[a.type.spelling for a in c.get_arguments()],c.type.is_function_variadic(),c.storage_class==ci.StorageClass.STATIC]
        elif c.kind in(CK.STRUCT_DECL,CK.UNION_DECL) and c.is_definition() and c.spelling in jen:
            o=[];lay(c.type,'',o); st[c.spelling]=['struct' if c.kind==CK.STRUCT_DECL else 'union',c.type.get_size(),c.type.get_align(),o]
        elif c.kind==CK.TYPEDEF_DECL and c.spelling in jen:
            t=c.underlying_typedef_type.get_canonical()
            if t.kind==ci.TypeKind.RECORD: o=[];lay(t,'',o); st[c.spelling]=['',t.get_size(),t.get_align(),o]
    return n,fn,st
if __name__=='__main__':
    ns=[d.split('db_')[1] for d in sorted(glob.glob(W+'/db_*'))]
    F={};T={};bz=0
    with ProcessPoolExecutor(4) as p:
        for n,fn,st in p.map(f,ns):
            for k,v in fn.items(): F.setdefault(k,{})[n]=v
            for k,v in st.items():
                if k in T and T[k]!=v: bz+=1
                T[k]=v
    json.dump(F,open('fn.json','w')); json.dump(T,open('st.json','w'))
    print('fungsi',len(F),'dari',len(need),'struct',len(T),'dari',len(jen),'beza',bz); print('tiada:',sorted(need-set(F))[:20])
