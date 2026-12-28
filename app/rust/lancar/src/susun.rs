//! Isi skrin utama dan tetapan, serta fail simpanannya.
use crate::cari::App;
use std::collections::HashMap;
use std::io::Write;
use std::path::Path;

#[derive(Clone, Debug, PartialEq)]
pub struct Folder { pub id: u32, pub nama: String, pub isi: Vec<String> }

#[derive(Clone, Debug, PartialEq)]
pub enum Item { App(String), Folder(Folder) }

#[derive(Clone, Debug, PartialEq)]
pub struct Tetapan { pub gaya: u8, pub laci: u8, pub kol: u8, pub saiz: u8, pub bentuk: u8, pub nama: bool, pub tema: bool, pub latar: bool }
impl Default for Tetapan { fn default() -> Self { Tetapan { gaya: 0, laci: 0, kol: 4, saiz: 58, bentuk: 1, nama: true, tema: false, latar: true } } }

#[derive(Clone, Debug, Default, PartialEq)]
pub struct Susun { pub muka: Vec<Vec<Item>>, pub dok: Vec<Item>, pub besar: Vec<Folder>, pub tet: Tetapan, pub guna: HashMap<String, f32>, pub id: u32 }

fn bersih(s: &str) -> String { s.replace(['\t', '\n', '\r'], " ") }

impl Susun {
    pub fn folder_baharu(&mut self, nama: &str, isi: Vec<String>) -> Folder { self.id += 1; Folder { id: self.id, nama: nama.into(), isi } }

    /// Susunan pertama kali: dok, dua folder besar dan empat app, daripada peranan yang Java kenal.
    pub fn lalai(apps: &[App], harian: &str, kerja: &str) -> Susun {
        let p = |r: u8| apps.iter().find(|a| a.peranan == r).map(|a| a.kunci.clone());
        let s = |r: &[u8]| -> Vec<String> { let mut v = Vec::new(); for k in r.iter().filter_map(|&r| p(r)) { if !v.contains(&k) { v.push(k); } } v };
        let mut o = Susun::default();
        o.dok = s(&[1, 2, 3, 4]).into_iter().map(Item::App).collect();
        let a = o.folder_baharu(harian, s(&[4, 5, 6, 7, 8, 9, 10, 11, 12]));
        let b = o.folder_baharu(kerja, s(&[2, 3, 8, 10, 13, 14]));
        o.besar = vec![a, b];
        o.muka = vec![s(&[8, 15, 5, 16, 9, 10, 13, 14]).into_iter().map(Item::App).collect()];
        o
    }

    pub fn tulis(&self) -> String {
        let t = &self.tet;
        let mut o = format!("cusrom-launcher 1\nT\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\nI\t{}\n", t.gaya, t.laci, t.kol, t.saiz, t.bentuk, t.nama as u8, t.tema as u8, t.latar as u8, self.id);
        let folder = |f: &Folder, tanda: char| { let mut s = format!("{tanda}\t{}\t{}", f.id, bersih(&f.nama)); for k in &f.isi { s.push('\t'); s.push_str(k); } s.push('\n'); s };
        let item = |i: &Item| match i { Item::App(k) => format!("A\t{k}\n"), Item::Folder(f) => folder(f, 'F') };
        for f in &self.besar { o += &folder(f, 'B'); }
        o += "D\n";
        self.dok.iter().for_each(|i| o += &item(i));
        for m in &self.muka { o += "M\n"; m.iter().for_each(|i| o += &item(i)); }
        let mut g: Vec<_> = self.guna.iter().filter(|g| *g.1 > 0.01).collect();
        g.sort_by(|a, b| a.0.cmp(b.0));
        for (k, v) in g { o += &format!("G\t{k}\t{v:.3}\n"); }
        o + "TAMAT\n"
    }

    /// None = bukan fail kita atau terpotong.
    pub fn baca(s: &str) -> Option<Susun> {
        let mut l = s.lines();
        if l.next()? != "cusrom-launcher 1" || !s.ends_with("TAMAT\n") { return None; }
        let mut o = Susun::default();
        let mut di: Option<usize> = None;       // None = dok, Some(m) = muka
        for b in l {
            let v: Vec<&str> = b.split('\t').collect();
            let n = |i: usize| v.get(i).and_then(|x| x.parse::<u32>().ok()).unwrap_or(0);
            let f = || Folder { id: n(1), nama: v.get(2).unwrap_or(&"").to_string(), isi: v.iter().skip(3).map(|x| x.to_string()).collect() };
            let mut letak = |i: Item| match di { None => o.dok.push(i), Some(m) => o.muka[m].push(i) };
            match v[0] {
                "T" => o.tet = Tetapan { gaya: n(1).min(2) as u8, laci: n(2).min(1) as u8, kol: n(3).clamp(4, 6) as u8, saiz: n(4).clamp(44, 68) as u8,
                    bentuk: n(5).min(2) as u8, nama: n(6) != 0, tema: n(7) != 0, latar: n(8) != 0 },
                "I" => o.id = n(1),
                "B" => o.besar.push(f()),
                "D" => di = None,
                "M" => { o.muka.push(Vec::new()); di = Some(o.muka.len() - 1); }
                "A" => letak(Item::App(v.get(1)?.to_string())),
                "F" => letak(Item::Folder(f())),
                "G" => { o.guna.insert(v.get(1)?.to_string(), v.get(2).and_then(|x| x.parse().ok()).filter(|x: &f32| x.is_finite()).unwrap_or(0.0)); }
                _ => {}
            }
        }
        if o.muka.is_empty() { o.muka.push(Vec::new()); }
        Some(o)
    }

    /// Tulis ke fail sementara, segerakkan, kemudian tukar nama: bateri habis di tengah jalan tidak merosakkan susunan.
    pub fn simpan(teks: &str, p: &Path) -> std::io::Result<()> {
        let s = p.with_extension("baru");
        let mut f = std::fs::File::create(&s)?;
        f.write_all(teks.as_bytes())?;
        f.sync_all()?;
        std::fs::rename(&s, p)
    }

    pub fn setiap(&mut self, mut f: impl FnMut(&mut Vec<Item>)) { f(&mut self.dok); self.muka.iter_mut().for_each(f); }

    /// Buang app daripada semua tempat (dinyahpasang).
    pub fn buang(&mut self, ya: impl Fn(&str) -> bool) {
        for f in &mut self.besar { f.isi.retain(|k| !ya(k)); }
        self.setiap(|v| {
            for i in v.iter_mut() { if let Item::Folder(f) = i { f.isi.retain(|k| !ya(k)); } }
            v.retain(|i| !matches!(i, Item::App(k) if ya(k)));
        });
        self.guna.retain(|k, _| !ya(k));
        self.kemas();
    }

    /// Folder kecil dengan satu app menjadi app semula; yang kosong hilang. Muka kosong di hujung dibuang.
    pub fn kemas(&mut self) {
        self.setiap(|v| {
            for i in v.iter_mut() { if let Item::Folder(f) = i { if f.isi.len() == 1 { *i = Item::App(f.isi[0].clone()); } } }
            v.retain(|i| !matches!(i, Item::Folder(f) if f.isi.is_empty()));
        });
        while self.muka.len() > 1 && self.muka.last().is_some_and(|m| m.is_empty()) { self.muka.pop(); }
        if self.muka.is_empty() { self.muka.push(Vec::new()); }
    }

    pub fn folder(&self, id: u32) -> Option<&Folder> {
        self.besar.iter().chain(self.dok.iter().chain(self.muka.iter().flatten()).filter_map(|i| match i { Item::Folder(f) => Some(f), _ => None })).find(|f| f.id == id)
    }
    pub fn folder_mut(&mut self, id: u32) -> Option<&mut Folder> {
        self.besar.iter_mut().chain(self.dok.iter_mut().chain(self.muka.iter_mut().flatten()).filter_map(|i| match i { Item::Folder(f) => Some(f), _ => None })).find(|f| f.id == id)
    }
}
