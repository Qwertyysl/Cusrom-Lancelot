//! satukan <w> <keluar>: gabung keluaran c2rust (satu fail per .c) menjadi satu krat.
use proc_macro2::{Ident, Span};
use quote::{quote, ToTokens};
use std::collections::{BTreeMap, BTreeSet, HashMap, HashSet};
use syn::visit::Visit;
use syn::visit_mut::{self, VisitMut};
use syn::*;

type R<T> = std::result::Result<T, Box<dyn std::error::Error>>;
struct Unit { name: String, types: BTreeMap<String, Item>, ext: BTreeMap<String, ForeignItem>, body: Vec<Item> }

fn has_attr(a: &[Attribute], n: &str) -> bool {
    a.iter().any(|x| x.path().is_ident(n) || x.to_token_stream().to_string().contains(n))
}
fn is_anon(s: &str) -> bool { s.starts_with("C2RustUnnamed") }
struct Ids(Vec<String>);
impl<'a> Visit<'a> for Ids { fn visit_ident(&mut self, i: &'a Ident) { self.0.push(i.to_string()) } }
fn ids_ty(t: &Type) -> Vec<String> { let mut v = Ids(vec![]); v.visit_type(t); v.0 }
struct Ren<'a>(&'a HashMap<String, String>);
impl VisitMut for Ren<'_> {
    fn visit_ident_mut(&mut self, i: &mut Ident) {
        if let Some(n) = self.0.get(&i.to_string()) { *i = Ident::new(n, i.span()) }
    }
}
fn fields(i: &Item) -> Vec<(String, Type)> {
    let f = match i { Item::Struct(s) => match &s.fields { Fields::Named(n) => &n.named, _ => return vec![] }, Item::Union(u) => &u.fields.named, _ => return vec![] };
    f.iter().map(|x| (x.ident.as_ref().unwrap().to_string(), x.ty.clone())).collect()
}

/// kemasan: laluan pendek, rentetan C, buang alamat yang tidak digunakan
struct Kemas { file: Option<String> }
fn str_bytes(e: &Expr) -> Option<LitByteStr> {
    // b"..\0" as *const u8 as *const c_char
    if let Expr::Cast(c) = e { if let Expr::Cast(d) = &*c.expr { if let Expr::Lit(l) = &*d.expr {
        if let Lit::ByteStr(b) = &l.lit { let t = c.ty.to_token_stream().to_string(); if t.contains("c_char") && t.contains("const") { return Some(b.clone()) } }
    } } }
    None
}
impl VisitMut for Kemas {
    fn visit_path_mut(&mut self, p: &mut Path) {
        visit_mut::visit_path_mut(self, p);
        if p.segments.len() == 3 && p.segments[0].ident == "core" && p.segments[1].ident == "ffi" {
            let l = p.segments[2].clone(); p.leading_colon = None; p.segments = std::iter::once(l).collect();
        } else if p.leading_colon.is_some() && p.segments[0].ident == "core" { p.leading_colon = None }
        else if p.segments.len() == 2 && p.segments[0].ident == "libc" { *p = parse_quote!(isize) }
    }
    fn visit_expr_mut(&mut self, e: &mut Expr) {
        visit_mut::visit_expr_mut(self, e);
        if let Some(b) = str_bytes(e) {
            let v = b.value();
            if v.last() == Some(&0) && !v[..v.len() - 1].contains(&0) {
                if v.ends_with(b".c\0") && v.starts_with(b"drivers/gpu/") {
                    self.file = Some(String::from_utf8_lossy(&v[..v.len() - 1]).into_owned());
                    *e = parse_quote!(FAIL.as_ptr());
                } else { let l = LitCStr::new(&std::ffi::CString::new(&v[..v.len() - 1]).unwrap(), Span::call_site()); *e = parse_quote!(#l.as_ptr()); }
            }
        }
    }
    fn visit_block_mut(&mut self, b: &mut Block) {
        visit_mut::visit_block_mut(self, b);
        b.stmts.retain(|s| !matches!(s, Stmt::Expr(Expr::RawAddr(_), Some(_))));
    }
}

/// medan bit -> kaedah biasa (tanpa krat luar)
fn bitfields(s: &mut ItemStruct) -> Vec<Item> {
    let mut out = vec![];
    s.attrs.retain_mut(|a| { if a.path().is_ident("derive") { let t = a.to_token_stream().to_string(); if t.contains("BitfieldStruct") { *a = parse_quote!(#[derive(Copy, Clone)]) } } true });
    let name = s.ident.clone();
    let Fields::Named(n) = &mut s.fields else { return out };
    for f in n.named.iter_mut() {
        let fid = f.ident.clone().unwrap(); let mut ms: Vec<ImplItemFn> = vec![];
        for a in f.attrs.iter().filter(|a| a.path().is_ident("bitfield")) {
            let (mut nm, mut ty, mut bits) = (String::new(), String::new(), String::new());
            let _ = a.parse_nested_meta(|m| {
                if let Ok(v) = m.value() { let l: LitStr = v.parse()?; let k = m.path.get_ident().unwrap().to_string();
                    match k.as_str() { "name" => nm = l.value(), "ty" => ty = l.value(), "bits" => bits = l.value(), _ => {} } } Ok(()) });
            if nm.is_empty() { continue }
            let (lo, hi) = bits.split_once("..=").unwrap(); let (lo, hi): (usize, usize) = (lo.parse().unwrap(), hi.parse().unwrap());
            let mut ty: Type = parse_str(&ty).unwrap(); Kemas { file: None }.visit_type_mut(&mut ty);
            let set = Ident::new(&format!("set_{nm}"), Span::call_site()); let get: Ident = parse_str(&nm).unwrap_or_else(|_| Ident::new_raw(&nm, Span::call_site()));
            let boolean = ty.to_token_stream().to_string().contains("bool");
            let conv: Expr = if boolean { parse_quote!(bit_baca(&self.#fid, #lo, #hi) != 0) } else { parse_quote!(bit_baca(&self.#fid, #lo, #hi) as #ty) };
            ms.push(parse_quote!(#[inline(always)] pub fn #get(&self) -> #ty { #conv }));
            ms.push(parse_quote!(#[inline(always)] pub fn #set(&mut self, v: #ty) { bit_tulis(&mut self.#fid, #lo, #hi, v as u64) }));
        }
        f.attrs.retain(|a| !a.path().is_ident("bitfield"));
        if !ms.is_empty() { out.push(parse_quote!(impl #name { #(#ms)* })) }
    }
    out
}

/// alamat fungsi yang diambil -> tampalan C (jadual CFI)
struct Alamat<'a> { unit: &'a str, local: &'a HashSet<String>, all: &'a HashMap<String, Signature>, need: BTreeMap<String, (String, String, Signature)> }
impl VisitMut for Alamat<'_> {
    fn visit_expr_cast_mut(&mut self, c: &mut ExprCast) {
        let bare = matches!(&*c.ty, Type::BareFn(_));
        if let (true, Expr::Path(p)) = (bare, &mut *c.expr) { if let Some(i) = p.path.get_ident() {
            let n = i.to_string();
            let (sym, target) = if self.local.contains(&n) { (format!("cmt_{}_{n}", self.unit), format!("cmr_{}_{n}", self.unit)) } else { (format!("cmt_{n}"), n.clone()) };
            if let Some(s) = self.all.get(&n) {
                let id = Ident::new(&sym, i.span()); self.need.insert(sym, (n, target, s.clone())); p.path = id.into(); return;
            }
            eprintln!("ALAMAT TAK DIKENALI {} {n}", self.unit);
        } }
        visit_mut::visit_expr_cast_mut(self, c);
    }
}
/// `x as bool_0` (c2rust menulisnya untuk `a |= b`) dan offsetof dengan indeks pemboleh ubah
struct Betul<'a>(&'a BTreeMap<String, Item>);
impl VisitMut for Betul<'_> {
    fn visit_expr_mut(&mut self, e: &mut Expr) {
        visit_mut::visit_expr_mut(self, e);
        if let Expr::Cast(c) = e { if c.ty.to_token_stream().to_string() == "bool_0" { let x = &c.expr; *e = parse_quote!(ke_bool(#x)); return } }
        if let Expr::Index(x) = e { let (b, i) = (&x.expr, &x.index); *e = parse_quote!((*elemen(&raw const #b, #i))); return }
        if let Expr::MethodCall(m) = e { if m.method == "wrapping_div" { m.method = Ident::new("bagi", Span::call_site()) } else if m.method == "wrapping_rem" { m.method = Ident::new("baki", Span::call_site()) } }
        if let Expr::MethodCall(m) = e { if m.method == "expect" { let r = &m.receiver; *e = parse_quote!(panggil(#r)); return } }
        if let Expr::Macro(m) = e { if m.mac.path.segments.last().unwrap().ident == "offset_of" {
            let s = m.mac.tokens.to_string(); let (ty, f) = s.split_once(',').unwrap(); let ty = ty.trim();
            if let Some((f, ix)) = f.trim().split_once('[') {
                let (f, ix) = (f.trim(), ix.trim_end().strip_suffix(']').unwrap());
                let Type::Array(el) = fields(&self.0[ty]).into_iter().find(|x| x.0 == f).unwrap().1 else { panic!("bukan tatasusunan") };
                let (el, ty, f, ix): (_, Type, Ident, Expr) = (el.elem, parse_str(ty).unwrap(), parse_str(f).unwrap(), parse_str(ix).unwrap());
                *e = parse_quote!((core::mem::offset_of!(#ty, #f) + (#ix) * core::mem::size_of::<#el>()));
            } else { let k = &m.mac.tokens; *e = parse_quote!(core::mem::offset_of!(#k)); }
        } }
    }
}

/// nama dalam makro (offset_of!)
struct Teks(Vec<String>);
impl Teks { fn of(i: &Item) -> Vec<String> { let mut t = Teks(vec![]); t.visit_item(i); t.0 } }
impl<'a> Visit<'a> for Teks { fn visit_macro(&mut self, m: &'a Macro) { for x in m.tokens.clone() { if let proc_macro2::TokenTree::Ident(i) = x { self.0.push(i.to_string()) } } } }

fn main() -> R<()> {
    let a: Vec<String> = std::env::args().collect(); let (w, out) = (&a[1], &a[2]);
    let skip: HashSet<&str> = ["mali_kbase_strings", "mali_power_gpu_frequency_trace", "mali_kbase_hwcnt_types", "mali_kbase_hwcnt_gpu"].into();
    let mut units = vec![]; let mut inl: BTreeSet<String> = BTreeSet::new();
    let mut dirs: Vec<_> = std::fs::read_dir(w)?.filter_map(|e| e.ok()?.file_name().into_string().ok()).filter(|n| n.starts_with("rs_")).collect(); dirs.sort();
    for d in dirs {
        let n = d[3..].to_string(); if skip.contains(&n[..]) || n == "cusrom_mali_glue" { continue }
        let j: serde_json::Value = serde_json::from_str(&std::fs::read_to_string(format!("{w}/{n}.inl.json"))?)?;
        inl.extend(j.as_object().unwrap().keys().cloned());
        let src = std::fs::read_to_string(format!("{w}/{d}/src/{n}.rs"))?;
        let f = parse_file(&src).map_err(|e| format!("{n}: {e}"))?;
        let mut u = Unit { name: n.trim_start_matches("mali_kbase_").to_string(), types: Default::default(), ext: Default::default(), body: vec![] };
        for it in f.items { match it {
            Item::ForeignMod(m) => for x in m.items { let k = match &x { ForeignItem::Fn(f) => f.sig.ident.to_string(), ForeignItem::Static(s) => s.ident.to_string(), ForeignItem::Type(t) => { let id = &t.ident; u.types.entry(id.to_string()).or_insert(parse_quote!(#[repr(C)] pub struct #id { _legap: [u8; 0] })); continue } _ => continue }; u.ext.insert(k, x); },
            Item::Struct(ref s) => { u.types.insert(s.ident.to_string(), it); }
            Item::Union(ref s) => { u.types.insert(s.ident.to_string(), it); }
            Item::Type(ref s) => { u.types.insert(s.ident.to_string(), it); }
            Item::Const(ref s) => { u.types.insert(s.ident.to_string(), it); }
            Item::Use(_) => {}
            Item::Static(ref s) if s.ident == "INIT_ARRAY" || s.ident == "current_stack_pointer" => {}
            Item::Static(ref s) if s.ident.to_string().starts_with("cmp_keep_") => {}
            it => u.body.push(it),
        } }
        units.push(u);
    }
    // nama struct tanpa nama
    for u in units.iter_mut() {
        let mut m: HashMap<String, String> = HashMap::new(); let mut used: HashSet<String> = u.types.keys().cloned().collect();
        let mut q: Vec<(String, String)> = u.types.keys().filter(|k| !is_anon(k)).map(|k| (k.clone(), k.clone())).collect();
        let mut give = |m: &mut HashMap<String, String>, x: &str, want: String| { let mut n = want.clone(); let mut k = 1; while !used.insert(n.clone()) { k += 1; n = format!("{want}{k}") } m.insert(x.to_string(), n.clone()); n };
        while let Some((k, nm)) = q.pop() {
            let l: Vec<(String, Type)> = match &u.types[&k] { Item::Type(t) => vec![(String::new(), (*t.ty).clone())], x => fields(x) };
            for (f, t) in l { for i in ids_ty(&t) { if is_anon(&i) && !m.contains_key(&i) {
                let f = f.trim_start_matches("r#").replace("c2rust_unnamed", "anon"); let n = give(&mut m, &i, if f.is_empty() { format!("{nm}_t") } else { format!("{nm}_{f}") }); q.push((i, n));
            } } }
        }
        let ks: Vec<String> = u.types.keys().cloned().collect();
        for k in &ks { if let Item::Const(c) = &u.types[k] { for i in ids_ty(&c.ty) { if is_anon(&i) && !m.contains_key(&i) { give(&mut m, &i, format!("enum_{k}")); } } } }
        for b in &u.body { if let Item::Static(s) = b { for i in ids_ty(&s.ty) { if is_anon(&i) && !m.contains_key(&i) { give(&mut m, &i, format!("{}_t", s.ident)); } } } }
        for k in &ks { if is_anon(k) && !m.contains_key(k) { give(&mut m, k, format!("{}_{}", u.name, k.replace("C2RustUnnamed", "anon"))); } }
        if u.types.contains_key("pid_type_0") { m.insert("pid_type_0".into(), "pid_type".into()); }
        u.types.remove("atomic64_t"); // sama dengan atomic_long_t (long == s64 pada arm64)
        u.types.insert("atomic_long_t".into(), parse_quote!(#[derive(Copy, Clone)] #[repr(C)] pub struct atomic_long_t { pub counter: c_long }));
        u.types.insert("atomic64_t".into(), parse_quote!(pub type atomic64_t = atomic_long_t;));
        let mut r = Ren(&m);
        for x in u.types.values_mut() { r.visit_item_mut(x) } for x in u.body.iter_mut() { r.visit_item_mut(x) } for x in u.ext.values_mut() { r.visit_foreign_item_mut(x) }
        let t = std::mem::take(&mut u.types); u.types = t.into_iter().map(|(k, v)| (m.get(&k).cloned().unwrap_or(k), v)).collect();
    }
    // kemasan
    let mut files = HashMap::new();
    for u in units.iter_mut() { let mut k = Kemas { file: None };
        for x in u.types.values_mut() { k.visit_item_mut(x) } for x in u.body.iter_mut() { k.visit_item_mut(x) } for x in u.ext.values_mut() { k.visit_foreign_item_mut(x) }
        files.insert(u.name.clone(), k.file);
    }
    // jenis dikongsi
    let mut types: BTreeMap<String, Item> = BTreeMap::new(); let mut clash = 0;
    let opaque = |i: &Item| fields(i).first().map_or(false, |f| f.0 == "_legap");
    for u in &units { for (k, v) in &u.types { match types.get(k) {
        None => { types.insert(k.clone(), v.clone()); }
        Some(o) if opaque(o) => { types.insert(k.clone(), v.clone()); }
        Some(o) => if !opaque(v) && o.to_token_stream().to_string() != v.to_token_stream().to_string() { clash += 1; if clash < 12 { eprintln!("BEZA JENIS {k} ({})\n  {}\n  {}", u.name, &o.to_token_stream().to_string().chars().take(300).collect::<String>(), &v.to_token_stream().to_string().chars().take(300).collect::<String>()) } }
    } } }
    // enum yang diisytihar awal (`enum x;`) dilihat c2rust sebagai struct legap
    let en: Vec<String> = types.values().filter_map(|i| if let Item::Const(c) = i { Some(c.ty.to_token_stream().to_string()) } else { None }).collect();
    for e in en { if types.get(&e).map_or(false, |t| opaque(t)) { let id = Ident::new(&e, Span::call_site()); eprintln!("ENUM {e}"); types.insert(e, parse_quote!(pub type #id = c_uint;)); } }
    eprintln!("jenis {} percanggahan {clash}", types.len());
    // luar
    let mut ext: BTreeMap<String, ForeignItem> = BTreeMap::new(); let mut c2 = 0;
    for u in &units { for (k, v) in &u.ext { if let Some(o) = ext.get(k) { if o.to_token_stream().to_string() != v.to_token_stream().to_string() { c2 += 1; if c2 < 12 { eprintln!("BEZA LUAR {k} ({})\n  {}\n  {}", u.name, o.to_token_stream(), v.to_token_stream()) } } } else { ext.insert(k.clone(), v.clone()); } } }
    eprintln!("luar {} percanggahan {c2}", ext.len());
    // penghala statik -> nilai awal terus
    for u in units.iter_mut() {
        let Some(p) = u.body.iter().position(|i| matches!(i, Item::Fn(f) if f.sig.ident == "run_static_initializers")) else { continue };
        let Item::Fn(f) = u.body.remove(p) else { unreachable!() };
        for s in f.block.stmts { if let Stmt::Expr(Expr::Assign(x), _) = s { let n = x.left.to_token_stream().to_string();
            for i in u.body.iter_mut() { if let Item::Static(st) = i { if st.ident == n { st.expr = x.right.clone() } } } } else { eprintln!("PENGHALA {}: {}", u.name, s.to_token_stream().to_string().chars().take(200).collect::<String>()) } }
    }
    // fungsi header yang sama dalam beberapa unit
    let mut seen: BTreeMap<String, BTreeMap<String, usize>> = BTreeMap::new();
    let local = |f: &ItemFn| !has_attr(&f.attrs, "no_mangle") && !has_attr(&f.attrs, "export_name");
    for u in &units { for i in &u.body { if let Item::Fn(f) = i { if local(f) { *seen.entry(f.sig.ident.to_string()).or_default().entry(f.to_token_stream().to_string()).or_default() += 1 } } } }
    let mut head: BTreeMap<String, ItemFn> = BTreeMap::new();
    for (k, v) in &seen { if v.len() == 1 && *v.values().next().unwrap() > 1 { head.insert(k.clone(), parse_str(v.keys().next().unwrap())?); } else if v.len() > 1 && v.values().any(|x| *x > 1) { eprintln!("HEADER BERBEZA {k} {:?}", v.values().collect::<Vec<_>>()) } }
    for u in units.iter_mut() { u.body.retain(|i| !matches!(i, Item::Fn(f) if local(f) && head.contains_key(&f.sig.ident.to_string()))) }
    let mut hu = Unit { name: "kepala".into(), types: Default::default(), ext: Default::default(), body: head.into_values().map(Item::Fn).collect() };
    for i in hu.body.iter_mut() { if let Item::Fn(f) = i { f.vis = parse_quote!(pub) } }
    for i in &hu.body { if let Item::Fn(f) = i { ext.remove(&f.sig.ident.to_string()); } }
    for u in units.iter_mut().chain(std::iter::once(&mut hu)) { let mut b = Betul(&types); for i in u.body.iter_mut() { b.visit_item_mut(i);
        if let Item::Static(s) = i { if let (Type::Array(a), Expr::Array(x)) = (&*s.ty, &mut *s.expr) { if a.elem.to_token_stream().to_string() == "size_t" { for e in x.elems.iter_mut() { let o = e.clone(); *e = parse_quote!((#o) as size_t); } } }
            let e = &s.expr; s.expr = parse_quote!(unsafe { #e }); } } }
    // pemboleh ubah yang didaftarkan oleh makro kernel dalam fail C sokongan
    for (u, n) in [("core_linux", "kbase_platform_driver"), ("gpuprops", "override_l2_size"), ("gpuprops", "override_l2_hash"), ("gpuprops", "l2_hash_values"), ("gpuprops", "num_override_l2_hash_values"), ("timeline", "kbase_unprivileged_global_profiling"), ("timeline", "kbase_global_unprivileged_profiling_ops")] {
        let mut ok = false; for x in units.iter_mut().filter(|x| x.name == u) { for i in x.body.iter_mut() { if let Item::Static(s) = i { if s.ident == n { let e = format!("cmr_{u}_{n}"); s.attrs.push(parse_quote!(#[export_name = #e])); ok = true } } } }
        assert!(ok, "{u} {n}"); }
    // alamat fungsi
    let mut sig: HashMap<String, Signature> = ext.iter().filter_map(|(k, v)| if let ForeignItem::Fn(f) = v { Some((k.clone(), f.sig.clone())) } else { None }).collect();
    for i in &hu.body { if let Item::Fn(f) = i { sig.insert(f.sig.ident.to_string(), f.sig.clone()); } }
    let headset: HashSet<String> = hu.body.iter().filter_map(|i| if let Item::Fn(f) = i { Some(f.sig.ident.to_string()) } else { None }).collect();
    units.push(hu); let mut need = BTreeMap::new();
    for u in units.iter_mut() {
        let mut s = sig.clone(); let mut loc = HashSet::new();
        for i in &u.body { if let Item::Fn(f) = i { let n = f.sig.ident.to_string(); s.insert(n.clone(), f.sig.clone()); if local(f) { loc.insert(n); } } }
        if u.name != "kepala" { for h in &headset { if !loc.contains(h) { s.insert(h.clone(), sig[h].clone()); } } }
        let mut al = Alamat { unit: &u.name, local: &loc, all: &s, need: Default::default() };
        for i in u.body.iter_mut() { al.visit_item_mut(i) }
        let nd = al.need;
        for i in u.body.iter_mut() { if let Item::Fn(f) = i { let n = f.sig.ident.to_string(); let t = format!("cmr_{}_{n}", u.name); if loc.contains(&n) && nd.values().any(|x| x.1 == t) { f.attrs.push(parse_quote!(#[export_name = #t])); } } }
        for (k, v) in nd { need.insert(k, (u.name.clone(), v)); }
    }
    let mut jt = serde_json::Map::new();
    for (k, (u, (n, t, s))) in &need { let mut s = s.clone(); s.ident = Ident::new(k, Span::call_site()); s.abi = None; s.unsafety = None; s.constness = None;
        for a in s.inputs.iter_mut() { if let FnArg::Typed(p) = a { if let Pat::Ident(i) = &mut *p.pat { i.mutability = None } } }
        ext.insert(k.clone(), ForeignItem::Fn(ForeignItemFn { attrs: vec![], vis: parse_quote!(pub), sig: s, semi_token: Default::default() }));
        jt.insert(k.clone(), serde_json::json!({"unit": u, "statik": t.starts_with("cmr_"), "nama": n, "sasaran": t, "inline": inl.contains(n)})); }
    let _ = std::fs::remove_dir_all(out); std::fs::create_dir_all(out)?;
    std::fs::write(format!("{out}/cfi.json"), serde_json::to_string_pretty(&jt)?)?;
    // legap + capaian
    let lg: HashSet<String> = std::fs::read_to_string("legap.txt").unwrap_or_default().split_whitespace().map(String::from).collect();
    let mut opq: BTreeSet<String> = types.iter().filter(|(k, v)| opaque(v) || lg.contains(*k)).map(|x| x.0.clone()).collect();
    let mut seen: BTreeSet<String> = BTreeSet::new(); let mut q: Vec<String> = vec![];
    for u in &units { for i in &u.body { let mut v = Ids(vec![]); v.visit_item(i); for m in Teks::of(i) { v.0.push(m) } q.extend(v.0) } }
    let used: HashSet<String> = q.iter().cloned().collect(); ext.retain(|k, _| used.contains(k));
    for v in ext.values() { let mut x = Ids(vec![]); x.visit_foreign_item(v); q.extend(x.0) }
    while let Some(k) = q.pop() { if seen.contains(&k) { continue } if let Some(i) = types.get(&k) { if !opq.contains(&k) { let mut v = Ids(vec![]); v.visit_item(i); q.extend(v.0) } seen.insert(k); } }
    types.retain(|k, _| seen.contains(k)); opq.retain(|k| seen.contains(k)); for k in &opq { types.remove(k); }
    eprintln!("dicapai {} legap {} luar {}", types.len(), opq.len(), ext.len());
    // tulis
    let show = |items: Vec<Item>| prettyplease::unparse(&File { shebang: None, attrs: vec![], items });
    let mut ti = vec![parse_quote!(use core::ffi::*;)];
    ti.push(parse_quote!(extern "C" { fn cmp_bug(file: *const c_char, line: c_int) -> !; }));
    ti.push(parse_quote!(/// `t[i]` dengan semakan had: indeks salah menjadi BUG() kernel
        #[inline(always)] #[track_caller] pub unsafe fn elemen<T, const N: usize>(t: *const [T; N], i: usize) -> *mut T { if i >= N { salah(core::panic::Location::caller()) } t.cast::<T>().cast_mut().add(i) }));
    ti.push(parse_quote!(/// penunjuk fungsi NULL menjadi BUG() kernel
        #[inline(always)] #[track_caller] pub unsafe fn panggil<T>(f: Option<T>) -> T { match f { Some(f) => f, None => salah(core::panic::Location::caller()) } }));
    ti.push(parse_quote!(#[cold] #[inline(never)] unsafe fn salah(l: &core::panic::Location) -> ! { cmp_bug(l.file_as_c_str().as_ptr(), l.line() as c_int) }));
    ti.push(parse_quote!(/// bahagi seperti arahan ARM64: x / 0 = 0, x % 0 = x (Rust akan panik)
        pub trait Bagi { fn bagi(self, d: Self) -> Self; fn baki(self, d: Self) -> Self; }));
    for t in ["u8", "u16", "u32", "u64", "usize"] { let t = Ident::new(t, Span::call_site()); ti.push(parse_quote!(impl Bagi for #t { #[inline(always)] fn bagi(self, d: Self) -> Self { if d == 0 { 0 } else { self / d } } #[inline(always)] fn baki(self, d: Self) -> Self { if d == 0 { self } else { self % d } } })); }
    ti.push(parse_quote!(pub trait KeBool { fn ke(self) -> bool; }));
    ti.push(parse_quote!(impl KeBool for bool { #[inline(always)] fn ke(self) -> bool { self } }));
    for t in ["c_int", "c_uint", "c_long", "c_ulong", "c_uchar"] { let t = Ident::new(t, Span::call_site()); ti.push(parse_quote!(impl KeBool for #t { #[inline(always)] fn ke(self) -> bool { self != 0 } })); }
    ti.push(parse_quote!(#[inline(always)] pub fn ke_bool<T: KeBool>(x: T) -> bool { x.ke() }));
    ti.push(parse_quote!(#[inline(always)] pub fn bit_baca(b: &[u8], lo: usize, hi: usize) -> u64 { let mut v = 0u64; let mut i = lo; while i <= hi { v |= ((unsafe { *b.get_unchecked(i / 8) } >> (i % 8) & 1) as u64) << (i - lo); i += 1; } v }));
    ti.push(parse_quote!(#[inline(always)] pub fn bit_tulis(b: &mut [u8], lo: usize, hi: usize, v: u64) { let mut i = lo; while i <= hi { let m = 1u8 << (i % 8); let p = unsafe { b.get_unchecked_mut(i / 8) }; if v >> (i - lo) & 1 != 0 { *p |= m } else { *p &= !m } i += 1; } }));
    let of: Vec<ForeignItem> = opq.iter().map(|k| { let k = Ident::new(k, Span::call_site()); parse_quote!(pub type #k;) }).collect();
    ti.push(Item::ForeignMod(parse_quote!(extern "C" { #(#of)* })));
    for (_, mut v) in types { let ex = if let Item::Struct(s) = &mut v { bitfields(s) } else { vec![] }; ti.push(v); ti.extend(ex); }
    std::fs::write(format!("{out}/jenis.rs"), show(ti))?;
    let mut used_h = BTreeSet::new();
    let ei: Vec<ForeignItem> = ext.into_iter().map(|(k, mut v)| { if let ForeignItem::Fn(f) = &mut v { f.vis = parse_quote!(pub); if inl.contains(&k) { let l = format!("cmh_{k}"); f.attrs.push(parse_quote!(#[link_name = #l])); used_h.insert(k); } } else if let ForeignItem::Static(s) = &mut v { s.vis = parse_quote!(pub) } v }).collect();
    std::fs::write(format!("{out}/bantu.json"), serde_json::to_string_pretty(&used_h)?)?;
    let m: ItemForeignMod = parse_quote!(extern "C" { #(#ei)* });
    std::fs::write(format!("{out}/luar.rs"), show(vec![parse_quote!(use super::jenis::*;), parse_quote!(use core::ffi::*;), Item::ForeignMod(m)]))?;
    let mut lib = String::from("#![no_std]\n#![feature(extern_types)]\n#![allow(dead_code, non_camel_case_types, non_snake_case, non_upper_case_globals, static_mut_refs, unused_mut, unused_assignments, unused_variables, unused_imports, unused_unsafe, unused_parens, unsafe_op_in_unsafe_fn, unreachable_code, path_statements, clashing_extern_declarations, improper_ctypes, improper_ctypes_definitions, unnecessary_transmutes, dangerous_implicit_autorefs, unpredictable_function_pointer_comparisons, unused_must_use, unused_labels, unused_doc_comments)]\npub mod jenis;\npub mod luar;\n");
    for u in units { let id = &u.name; let mut v: Vec<Item> = vec![parse_quote!(use super::jenis::*;), parse_quote!(use super::luar::*;), parse_quote!(use core::arch::asm;), parse_quote!(use core::ffi::*;)];
        if id != "kepala" { v.push(parse_quote!(use super::kepala::*;)) }
        if let Some(Some(f)) = files.get(id) { let l = LitCStr::new(&std::ffi::CString::new(&f[f.find("midgard/").unwrap() + 8..])?, Span::call_site()); v.push(parse_quote!(const FAIL: &CStr = #l;)); } else { v.push(parse_quote!(const FAIL: &CStr = c"";)) }
        v.extend(u.body); std::fs::write(format!("{out}/{id}.rs"), show(v))?;
        if id == "kepala" { lib += "pub mod kepala;\n" } else { lib += &format!("#[cfg(unit_{id})]\npub mod {id};\n") } }
    std::fs::write(format!("{out}/cusrom_mali.rs"), lib)?;
    let _ = quote!(); Ok(())
}
