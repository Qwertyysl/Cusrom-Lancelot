//! Enjin launcher: keadaan, sentuhan dan setiap bingkai. Unit dp. Java hanya melukis `Enjin::k` dan menjalankan peristiwa.
use crate::cari::{self, App};
use crate::pegas::{Laju, Pegas, Skrol};
use crate::susun::{Folder, Item, Susun};
use std::collections::{HashMap, VecDeque};

/// Satu arahan lukis: [op, rujukan, x, y, w, h, jejari/saiz, alfa, warna, tambahan]
pub const L: usize = 10;
pub mod op {
    pub const KOTAK: f32 = 0.0; pub const IKON: f32 = 1.0; pub const TEKS: f32 = 2.0; pub const GLIF: f32 = 3.0; pub const POTONG: f32 = 4.0;
    pub const PULIH: f32 = 5.0; pub const UBAH: f32 = 6.0; pub const MEDAN: f32 = 7.0; pub const SENI: f32 = 8.0;
}
/// Teks tetap (Java: susunan R.string yang sama). 1000 + i = nama app, 100000 + id = nama folder.
pub mod t {
    pub const JAM: u32 = 1; pub const TARIKH: u32 = 2; pub const PENGGERA: u32 = 3; pub const PERATUS: u32 = 4; pub const BATERI: u32 = 5; pub const LAGU: u32 = 6;
    pub const ARTIS: u32 = 7; pub const CARI: u32 = 10; pub const KUMPULAN: u32 = 20; pub const LARAS: u32 = 30; pub const SIAP: u32 = 31; pub const TAB: u32 = 32;
    pub const GAYA: u32 = 36; pub const SAIZ: u32 = 39; pub const NAMA: u32 = 40; pub const TEMA: u32 = 41; pub const SEBARIS: u32 = 42; pub const LATAR: u32 = 43;
    pub const LACI: u32 = 44; pub const KOL: u32 = 46; pub const BENTUK: u32 = 49; pub const INFO: u32 = 50; pub const ALIH: u32 = 51; pub const NYAH: u32 = 52;
    pub const SEMUA: u32 = 53; pub const TIADA: u32 = 54; pub const Q: u32 = 11; pub const HURUF: u32 = 1_000_000; pub const KERTAS: u32 = 56; pub const TUKAR_NAMA: u32 = 57; pub const CADANG: u32 = 58; pub const WEB: u32 = 60;
    pub const TUTUP: u32 = 61; pub const SEBELUM: u32 = 62; pub const MAIN: u32 = 63; pub const JEDA: u32 = 64; pub const SETERUS: u32 = 65; pub const BUKA_LACI: u32 = 66; pub const PEK: u32 = 67; pub const NAMA_PEK: u32 = 68;
    pub const APP: u32 = 1000; pub const FOLDER: u32 = 100_000;
}
pub mod g {
    pub const CARI: u32 = 0; pub const TUTUP: u32 = 1; pub const BATERI: u32 = 2; pub const SEBELUM: u32 = 3; pub const MAIN: u32 = 4; pub const JEDA: u32 = 5;
    pub const SETERUS: u32 = 6; pub const INFO: u32 = 7; pub const BUANG: u32 = 8; pub const SUNTING: u32 = 9; pub const MUZIK: u32 = 10; pub const PENGGERA: u32 = 11;
    pub const TURUN: u32 = 12; pub const ALIH: u32 = 13; pub const PALET: u32 = 14;
}
/// Indeks palet; Java memilih warnanya daripada tema sistem.
mod w {
    pub const RUMAH: f32 = 0.0; pub const KAD: f32 = 1.0; pub const ATAS_KAD: f32 = 2.0; pub const MUKA: f32 = 3.0; pub const BEKAS: f32 = 4.0; pub const TEKS: f32 = 5.0;
    pub const TEKS2: f32 = 6.0; pub const UTAMA: f32 = 7.0; pub const ATAS_UTAMA: f32 = 8.0; pub const AKSEN: f32 = 9.0; // 10: ikon di atas AKSEN (kad muzik tanpa gambar), dilukis oleh Java
   
    pub const MUDA: f32 = 11.0; pub const ATAS_MUDA: f32 = 12.0; pub const TABIR: f32 = 13.0; pub const FOLDER: f32 = 14.0; pub const PUTIH: f32 = 15.0; pub const TUTUP: f32 = 16.0;
}
/// Peristiwa kepada Java: kod dan hujah.
pub mod p {
    pub const LANCAR: i32 = 1; pub const INFO: i32 = 2; pub const NYAH: i32 = 3; pub const NOTIFIKASI: i32 = 4; pub const GETAR: i32 = 7; pub const MEDIA: i32 = 8;
    pub const PAPAN_KEKUNCI: i32 = 9; pub const JAM: i32 = 10; pub const NAMA_FOLDER: i32 = 11; pub const KERTAS: i32 = 12; pub const WEB: i32 = 13; pub const TARIKH: i32 = 14;
    pub const IKON: i32 = 15; pub const LAGU: i32 = 16; pub const BAR: i32 = 17; pub const PEK: i32 = 18;
}

#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct R { pub x: f32, pub y: f32, pub w: f32, pub h: f32 }
impl R {
    pub const fn b(x: f32, y: f32, w: f32, h: f32) -> R { R { x, y, w, h } }
    pub fn ada(&self, x: f32, y: f32) -> bool { x >= self.x && x < self.x + self.w && y >= self.y && y < self.y + self.h }
    fn cx(&self) -> f32 { self.x + self.w / 2.0 }
    fn cy(&self) -> f32 { self.y + self.h / 2.0 }
    fn dalam(&self, d: f32) -> R { R::b(self.x + d, self.y + d, self.w - 2.0 * d, self.h - 2.0 * d) }
}
fn camp(a: f32, b: f32, p: f32) -> f32 { a + (b - a) * p }

#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Aksi {
    Kosong, Lancar(usize), Folder(u32), Kumpulan(u8), BukaLaci, TutupLaci, Siap, Tab(u8), Gaya(u8), Laci(u8), Kol(u8), Bentuk(u8), Togol(u8), Saiz, Cip(u8),
    Media(u8), Menu(u8), TutupMenu, TutupFolder, NamaFolder(u32), Jam, Tarikh, Kertas, Web, Medan, Huruf, Lagu, Pek,
}

#[derive(Clone, Copy, Debug)]
pub struct Hit { pub r: R, pub a: Aksi, pub teks: u32, pub dari: Option<Ruj> }

/// Tempat satu item: dok, muka tersimpan, folder besar, dalam folder, atau laci.
#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Ruj { Dok(usize), Muka(usize, usize), Besar(usize), Isi(u32, usize), Laci(usize) }

struct Pandang { p: usize, isi: Vec<Ruj> }

#[derive(Clone, Debug)]
struct Tata {
    lebar: bool, ikon: f32, sh: f32, kol: usize, kol0: usize, grid0: R, grid: R, dok: R, dok_n: usize, titik: f32, panel: R, kad: R, kad2: R, cari: Option<R>, bawah0: bool,
}

#[derive(Clone, Copy, Debug, PartialEq)]
enum Buka { Tiada, Folder(u32), Kumpulan(u8) }

#[derive(Clone, Copy, Debug, PartialEq)]
enum Mod { Tiada, Tekan, Muka, TarikLaci, Skrol, SkrolFolder, Seret, Saiz, Turun, Huruf, Habis }

struct Seret { item: Item, asal: Option<(Ruj, Item)>, x: f32, y: f32, tepi: f64, sasar: Sasar, ambil: Pegas }
#[derive(Clone, Copy, Debug, PartialEq)]
enum Sasar { Tiada, Buang, Dok(usize), Muka(usize, usize), Gabung(Ruj) }

struct Menu { r: R, isi: Vec<(u32, u32, u8)>, app: Option<usize>, dari: Option<Ruj>, folder: Option<u32> }

struct Tempat { muka: i32, x: Pegas, y: Pegas, bingkai: u32 }

pub struct Enjin {
    pub k: Vec<f32>, pub hit: Vec<Hit>, pub keluar: VecDeque<(i32, String)>, pub apps: Vec<App>, pub s: Susun, pub kotor: bool,
    indeks: HashMap<String, usize>, lw: f32, lh: f32, inset: [f32; 4], a: f32, kini: f64, bingkai: u32, kira: HashMap<u64, u32>,
    hal: Pegas, laci: Pegas, laras: Pegas, fol: Pegas, menu_p: Pegas, turun: Pegas,
    buka: Buka, asal_folder: R, menu: Option<Menu>, tab: u8, cip: u8, q: String, hasil: Vec<usize>, kumpul: Vec<Vec<usize>>,
    skrol: Skrol, skrol_f: Skrol, mode: Mod, x0: f32, y0: f32, x: f32, y: f32, t0: f64, laju: Laju, mula: f32, kena: Option<Hit>, seret: Option<Seret>,
    tempat: HashMap<u64, Tempat>, tanpa_gerak: bool, pub media: bool, pub main: bool, pub bateri: f32, pub penggera: bool, masuk: Pegas, pub ime: f32, rehat: bool, bar: bool,
}

const DP_GERAK: f32 = 9.0;
const LAMA: f64 = 0.42;

impl Default for Enjin { fn default() -> Self { Self::baharu() } }

impl Enjin {
    pub fn baharu() -> Enjin {
        let p = |w, z, h| Pegas::baharu(0.0, w, z, h);
        Enjin { k: Vec::with_capacity(4096), hit: Vec::with_capacity(128), keluar: VecDeque::new(), apps: Vec::new(), s: Susun { muka: vec![vec![]], ..Default::default() }, kotor: false,
            indeks: HashMap::new(), lw: 0.0, lh: 0.0, inset: [0.0; 4], a: 1.0, kini: 0.0, bingkai: 0, kira: HashMap::new(),
            hal: p(17.0, 0.95, 0.001), laci: p(17.0, 0.95, 0.001), laras: p(16.0, 0.9, 0.001), fol: p(17.0, 0.84, 0.001), menu_p: p(24.0, 0.85, 0.002), turun: p(20.0, 1.0, 0.002),
            buka: Buka::Tiada, asal_folder: R::default(), menu: None, tab: 0, cip: 0, q: String::new(), hasil: Vec::new(), kumpul: vec![Vec::new(); 6],
            skrol: Skrol::default(), skrol_f: Skrol::default(), mode: Mod::Tiada, x0: 0.0, y0: 0.0, x: 0.0, y: 0.0, t0: 0.0, laju: Laju::default(), mula: 0.0, kena: None, seret: None,
            tempat: HashMap::new(), tanpa_gerak: false, media: false, main: false, bateri: 0.0, penggera: false, masuk: Pegas::baharu(1.0, 13.0, 0.9, 0.002), ime: 0.0, rehat: true, bar: false }
    }

    // ------------------------------------------------------------ data
    pub fn saiz(&mut self, w: f32, h: f32, inset: [f32; 4]) {
        if (self.lw > self.lh) != (w > h) { self.tempat.clear(); self.batal_seret(); self.menu = None; self.menu_p.pasang(0.0); }
        (self.lw, self.lh, self.inset) = (w, h, inset);
    }
    pub fn tanpa_gerak(&mut self, ya: bool) { self.tanpa_gerak = ya; }

    pub fn pasang_apps(&mut self, rekod: &str) {
        self.batal_seret();
        self.apps = rekod.lines().filter_map(App::dari).collect();
        for a in &mut self.apps { a.guna = self.s.guna.get(&a.kunci).copied().unwrap_or(0.0); }
        self.indeks = self.apps.iter().enumerate().map(|(i, a)| (a.kunci.clone(), i)).collect();
        self.menu = None;
        self.cari_semula();
    }
    pub fn cari_semula(&mut self) {
        self.hasil = cari::cari(&self.apps, &self.q, if self.q.is_empty() { self.cip } else { 0 });
        self.kumpul[0] = cari::kerap(&self.apps, 8);
        for k in 1..6 { self.kumpul[k] = cari::cari(&self.apps, "", k as u8); }
    }
    pub fn teks_cari(&mut self, q: &str) { if self.q != q { self.q = q.into(); self.skrol.kosong(); self.cari_semula(); } }
    /// Enter dalam carian: buka hasil pertama, atau web.
    pub fn cari_enter(&mut self) { match self.hasil.first() { Some(&i) if !self.q.trim().is_empty() => self.lancar(i), _ if !self.q.trim().is_empty() => self.web(), _ => {} } }
    fn web(&mut self) { let q = self.q.clone(); self.keluar.push_back((p::WEB, q)); }
    pub fn nama_folder(&mut self, id: u32, nama: &str) { if let Some(f) = self.s.folder_mut(id) { f.nama = nama.trim().chars().take(40).collect(); self.kotor = true; } }

    fn app(&self, k: &str) -> Option<usize> { self.indeks.get(k).copied() }
    fn isi_folder(&self, f: &Folder) -> Vec<(usize, usize)> { f.isi.iter().enumerate().filter_map(|(n, k)| self.app(k).map(|i| (n, i))).collect() }
    fn item(&self, r: Ruj) -> Option<Item> {
        match r {
            Ruj::Dok(i) => self.s.dok.get(i).cloned(), Ruj::Muka(p, i) => self.s.muka.get(p)?.get(i).cloned(), Ruj::Besar(i) => self.s.besar.get(i).cloned().map(Item::Folder),
            Ruj::Isi(f, i) => self.s.folder(f)?.isi.get(i).cloned().map(Item::App), Ruj::Laci(i) => self.apps.get(i).map(|a| Item::App(a.kunci.clone())),
        }
    }
    fn nampak(&self, i: &Item) -> bool { match i { Item::App(k) => self.indeks.contains_key(k), Item::Folder(f) => f.isi.iter().any(|k| self.indeks.contains_key(k)) } }

    /// Butang Kembali atau Home. true = ada sesuatu yang ditutup.
    pub fn kembali(&mut self, home: bool) -> bool {
        let ada = self.menu.is_some() || self.buka != Buka::Tiada || self.laci.ke > 0.0 || self.laras.ke > 0.0;
        self.tutup_menu();
        if home || self.buka == Buka::Tiada { if self.laci.ke > 0.0 { self.tutup_laci(); } self.laras.ke = 0.0; }
        self.tutup_folder();
        if home { self.batal_seret(); if !ada { self.hal.ke = 0.0; } }
        ada
    }
    /// Skrin utama tidak kelihatan: tutup semuanya serta-merta, kecuali laras.
    pub fn sorok(&mut self) {
        self.batal_seret();
        self.lepas();
        self.menu = None;
        self.buka = Buka::Tiada;
        self.fol.pasang(0.0); self.menu_p.pasang(0.0); self.laci.pasang(0.0); self.turun.pasang(0.0);
        let h = self.hal.ke; self.hal.pasang(h);
        self.papan(false);
    }
    /// Skrin utama kelihatan semula: ikon masuk dengan lembut.
    pub fn masuk(&mut self) { if !self.tanpa_gerak { self.masuk.x = 0.0; self.masuk.ke = 1.0; } }

    fn tutup_menu(&mut self) { if self.menu.is_some() { self.menu_p.ke = 0.0; } }
    fn tutup_folder(&mut self) { if self.buka != Buka::Tiada { self.fol.ke = 0.0; } }
    fn tutup_laci(&mut self) { self.laci.ke = 0.0; self.papan(false); }
    fn buka_laci(&mut self) { if self.laci.x < 0.01 { self.q.clear(); self.cip = 0; self.skrol.kosong(); self.cari_semula(); self.keluar.push_back((p::PAPAN_KEKUNCI, "kosong".into())); } self.laci.ke = 1.0; }
    fn papan(&mut self, ya: bool) { self.keluar.push_back((p::PAPAN_KEKUNCI, if ya { "1" } else { "0" }.into())); }
    fn getar(&mut self) { self.keluar.push_back((p::GETAR, String::new())); }
    fn lancar(&mut self, i: usize) {
        let Some(k) = self.apps.get(i).map(|a| a.kunci.clone()) else { return };
        // yang lama luput perlahan-lahan, jadi "kerap guna" ikut tabiat terkini
        for a in &mut self.apps { a.guna *= 0.98; }
        self.apps[i].guna += 1.0;
        for a in &self.apps { if a.guna > 0.01 { self.s.guna.insert(a.kunci.clone(), a.guna); } }
        self.kumpul[0] = cari::kerap(&self.apps, 8);
        self.kotor = true;
        let r = self.kena.map(|h| h.r).unwrap_or(R::b(self.lw / 2.0 - 30.0, self.lh / 2.0 - 30.0, 60.0, 60.0));
        self.keluar.push_back((p::LANCAR, format!("{k}\t{}\t{}\t{}\t{}", r.x, r.y, r.w, r.h)));
    }

    // ------------------------------------------------------------ susun atur
    fn tata(&self) -> Tata {
        let (t, [ki, at, ka, ba]) = (&self.s.tet, self.inset);
        let (w, h) = (self.lw, self.lh);
        let nama = if t.nama { 22.0 } else { 0.0 };
        if w > h {
            let ikon = (t.saiz as f32).min(58.0);
            let (dw, px) = (ikon + 26.0, ki + 24.0);
            let dok = R::b(w - ka - 16.0 - dw, at + 12.0, dw, h - at - ba - 24.0);
            let gx = px + 262.0 + 18.0;
            let gw = dok.x - 18.0 - gx;
            let sh = ikon + nama + 14.0;
            let grid = R::b(gx, at + 16.0, gw, h - at - ba - 52.0);
            let kol = ((gw / (ikon + 26.0)) as usize).max(3);
            let panel = R::b(px, at + 16.0, 262.0, h - at - ba - 32.0);
            let kad = R::b(px, panel.y + panel.h - 138.0, 262.0, 138.0);
            let cari = (t.gaya == 1).then(|| R::b(px, panel.y + panel.h - 48.0, 262.0, 48.0));
            return Tata { lebar: true, ikon, sh, kol, kol0: kol, grid0: grid, grid, dok, dok_n: t.kol as usize, titik: h - ba - 20.0, panel, kad, kad2: kad, cari, bawah0: false };
        }
        let (kol, gx, gw) = (t.kol as usize, ki + 16.0, w - ki - ka - 32.0);
        let ikon = (t.saiz as f32).min(gw / kol as f32 * 0.82);
        let sh = ikon + nama + 18.0;
        let mut dasar = h - ba - 14.0;
        let cari = (t.gaya == 1).then(|| R::b(gx + 2.0, dasar - 48.0, gw - 4.0, 48.0));
        if t.gaya == 1 { dasar -= 48.0 + if t.latar { 14.0 } else { 2.0 }; }
        let dok = R::b(gx, dasar - ikon - 26.0, gw, ikon + 26.0);
        let titik = dok.y - 16.0;
        let sisa = |y: f32| R::b(gx, y, gw, titik - 14.0 - y);
        let sep = (gw - 14.0) / 2.0;
        let y0 = at + 26.0;
        let (kad, kad2, g0) = match t.gaya {
            0 => (R::b(gx, y0 + 124.0, sep, 146.0), R::b(gx + sep + 14.0, y0 + 124.0, sep, 146.0), y0 + 124.0 + 146.0 + 38.0),
            1 => (R::default(), R::default(), y0 + 84.0),
            _ => (R::b(gx, y0 + 138.0, sep, 146.0), R::b(gx + sep + 14.0, y0 + 138.0, sep, 146.0), y0 + 138.0 + 146.0 + 38.0),
        };
        Tata { lebar: false, ikon, sh, kol, kol0: kol, grid0: sisa(g0), grid: sisa(y0), dok, dok_n: kol, titik, panel: R::b(gx, y0, gw, 124.0), kad, kad2, cari, bawah0: t.gaya == 1 }
    }
    fn baris(g: &R, sh: f32) -> usize { (((g.h + 16.0) / sh) as usize).max(1) }

    fn pandang(&self, t: &Tata) -> Vec<Pandang> {
        let (c0, c) = (t.kol0 * Self::baris(&t.grid0, t.sh), t.kol * Self::baris(&t.grid, t.sh));
        let mut o: Vec<Pandang> = Vec::new();
        for (p, m) in self.s.muka.iter().enumerate() {
            let mut kini = Pandang { p, isi: Vec::new() };
            // landskap tiada ruang untuk folder besar, jadi ia menjadi folder biasa di awal muka pertama
            if p == 0 && (t.lebar || self.s.tet.gaya == 1) { for (i, f) in self.s.besar.iter().enumerate() { if self.besar_guna(i) && f.isi.iter().any(|k| self.indeks.contains_key(k)) { kini.isi.push(Ruj::Besar(i)); } } }
            for (i, it) in m.iter().enumerate() {
                if !self.nampak(it) { continue; }
                if kini.isi.len() >= if o.is_empty() { c0 } else { c } { o.push(std::mem::replace(&mut kini, Pandang { p, isi: Vec::new() })); }
                kini.isi.push(Ruj::Muka(p, i));
            }
            o.push(kini);
        }
        o
    }
    /// Harian menunjukkan satu folder besar, Papan dua; Satu tangan memakai kedua-duanya sebagai folder biasa.
    fn besar_guna(&self, i: usize) -> bool { self.s.tet.gaya != 0 || i == 0 }

    fn petak(&self, t: &Tata, v: usize, n: usize, jumlah: usize) -> (f32, f32) {
        let (g, kol) = if v == 0 { (&t.grid0, t.kol0) } else { (&t.grid, t.kol) };
        let sw = g.w / kol as f32;
        let mut y = g.y + (n / kol) as f32 * t.sh;
        if t.bawah0 { y += g.h - jumlah.div_ceil(kol).max(1) as f32 * t.sh + 10.0; }
        if t.lebar { y += ((g.h - Self::baris(g, t.sh) as f32 * t.sh) / 2.0).max(0.0); }
        (g.x + (n % kol) as f32 * sw + (sw - t.ikon) / 2.0, y)
    }
    fn petak_dok(&self, t: &Tata, n: usize, jumlah: usize) -> (f32, f32, f32) {
        let j = jumlah.max(1) as f32;
        if t.lebar {
            let lang = ((t.dok.h - 20.0) / j).min(t.ikon + 26.0);
            let s = t.ikon.min(lang - 8.0);
            (t.dok.cx() - s / 2.0, t.dok.cy() - lang * j / 2.0 + lang * (n as f32 + 0.5) - s / 2.0, s)
        } else {
            let sw = (t.dok.w - 16.0) / j.max(4.0_f32.min(t.dok_n as f32));
            (t.dok.cx() - sw * j / 2.0 + sw * (n as f32 + 0.5) - t.ikon / 2.0, t.dok.cy() - t.ikon / 2.0, t.ikon)
        }
    }

    // ------------------------------------------------------------ sentuhan
    pub fn sentuh(&mut self, aksi: i32, x: f32, y: f32, kini: f64) {
        match aksi {
            0 => self.turun(x, y, kini),
            1 => { self.laju.tambah(kini, x, y); let (dx, dy) = (x - self.x, y - self.y); (self.x, self.y) = (x, y); self.gerak(dx, dy, kini); }
            2 => { let (vx, vy) = self.laju.kira(kini); (self.x, self.y) = (x, y); self.angkat(vx, vy); self.lepas(); }
            _ => { if self.mode == Mod::Seret { self.batal_seret(); } else if self.mode != Mod::Tekan { self.angkat(0.0, 0.0); } self.lepas(); }
        }
    }
    fn lepas(&mut self) { self.mode = Mod::Tiada; self.skrol.pegang = false; self.skrol_f.pegang = false; self.turun.ke = 0.0; }

    fn turun(&mut self, x: f32, y: f32, kini: f64) {
        self.laju.kosong();
        self.laju.tambah(kini, x, y);
        (self.x0, self.y0, self.x, self.y, self.t0, self.mode) = (x, y, x, y, kini, Mod::Tekan);
        self.kena = self.hit.iter().rev().find(|h| h.r.ada(x, y)).copied();
        // menyentuh tatalan yang sedang bergerak menghentikannya, bukan membuka app
        let bergerak = if self.buka != Buka::Tiada { !self.skrol_f.diam() } else { self.laci.x > 0.5 && !self.skrol.diam() };
        if bergerak || (self.laci.x < 0.5 && (self.hal.x - self.hal.ke).abs() > 0.08) { self.kena = None; }
        match self.kena.map(|h| h.a) {
            Some(Aksi::Saiz) => { self.mode = Mod::Saiz; self.geser(x); }
            Some(Aksi::Huruf) => { self.mode = Mod::Huruf; self.huruf(y); }
            _ => {}
        }
        if self.kena.is_some() { self.turun.ke = 1.0; }
        self.skrol.pegang = self.laci.x > 0.5 && self.buka == Buka::Tiada;
        self.skrol_f.pegang = self.buka != Buka::Tiada;
    }

    fn gerak(&mut self, dx: f32, dy: f32, kini: f64) {
        if self.mode == Mod::Tekan && (self.x - self.x0).hypot(self.y - self.y0) > DP_GERAK { self.pilih_gerak(); }
        match self.mode {
            Mod::Muka => {
                let n = self.bil_muka() as f32 - 1.0;
                let luar = self.hal.x < 0.0 || self.hal.x > n;
                self.hal.x -= dx / self.lw * if luar { 0.35 } else { 1.0 };
                self.hal.ke = self.hal.x; self.hal.v = 0.0;
            }
            Mod::TarikLaci => { self.laci.pasang((self.laci.x - dy / (self.lh * 0.82)).clamp(0.0, 1.0)); }
            Mod::Skrol => {
                if self.skrol.x <= 0.0 && dy > 0.0 && self.skrol.v == 0.0 && self.mula <= 0.0 { self.mode = Mod::TarikLaci; self.papan(false); self.gerak(0.0, dy, kini); return; }
                self.skrol.tarik(-dy);
            }
            Mod::SkrolFolder => self.skrol_f.tarik(-dy),
            Mod::Seret => { let (x, y) = (self.x, self.y); if let Some(s) = &mut self.seret { s.x = x; s.y = y; } self.sasar(kini); }
            Mod::Saiz => { let x = self.x; self.geser(x); }
            Mod::Huruf => { let y = self.y; self.huruf(y); }
            _ => {}
        }
    }

    fn pilih_gerak(&mut self) {
        let (dx, dy) = (self.x - self.x0, self.y - self.y0);
        let tegak = dy.abs() > dx.abs();
        if self.menu.is_some() {
            // jari yang bergerak selepas tekan lama membawa app itu keluar daripada menunya
            let dari = self.menu.as_ref().and_then(|m| m.dari);
            if self.kena.is_none() && self.kini - self.t0 > LAMA && self.menu_p.ke == 1.0 { if let Some(r) = dari { self.menu_p.ke = 0.0; self.mula_seret(r); return; } }
            self.mode = Mod::Habis;
            return;
        }
        self.kena = None;
        self.mode = if self.buka != Buka::Tiada { if tegak { Mod::SkrolFolder } else { Mod::Habis } }
            else if self.laras.ke > 0.0 { Mod::Habis }
            else if self.laci.x > 0.5 { if tegak { self.mula = self.skrol.x; Mod::Skrol } else { Mod::Habis } }
            else if tegak && dy < 0.0 { self.buka_laci(); let x = self.laci.x; self.laci.pasang(x); Mod::TarikLaci }
            else if tegak { self.keluar.push_back((p::NOTIFIKASI, String::new())); Mod::Turun }
            else { Mod::Muka };
    }

    fn angkat(&mut self, vx: f32, vy: f32) {
        match self.mode {
            Mod::Tekan => if let Some(h) = self.kena { if h.r.ada(self.x, self.y) { self.jalan(h); } },
            Mod::Muka => {
                let n = self.bil_muka() as f32 - 1.0;
                let vp = -vx / self.lw;
                let d = self.hal.x.round();
                let arah = if vp.abs() > 0.45 { if vp > 0.0 { self.hal.x.floor() + 1.0 } else { self.hal.x.ceil() - 1.0 } } else { d };
                self.hal.ke = arah.clamp(0.0, n);
                self.hal.v = vp.clamp(-9.0, 9.0);
            }
            Mod::TarikLaci => {
                let v = -vy / (self.lh * 0.82);
                let buka = if v.abs() > 0.5 { v > 0.0 } else { self.laci.x > 0.4 };
                self.laci.v = v.clamp(-9.0, 9.0);
                if buka { self.laci.ke = 1.0; } else { self.tutup_laci(); }
            }
            Mod::Skrol => self.skrol.v = -vy,
            Mod::SkrolFolder => self.skrol_f.v = -vy,
            Mod::Seret => self.letak(),
            _ => {}
        }
    }

    fn bil_muka(&self) -> usize { self.pandang(&self.tata()).len() }
    fn geser(&mut self, x: f32) {
        let Some(h) = self.kena else { return };
        let v = 44.0 + ((x - h.r.x - 12.0) / (h.r.w - 24.0)).clamp(0.0, 1.0) * 24.0;
        if self.s.tet.saiz != v.round() as u8 { self.s.tet.saiz = v.round() as u8; self.kotor = true; }
    }
    fn huruf(&mut self, y: f32) {
        let Some(h) = self.kena else { return };
        let hs = self.huruf_ada();
        if hs.is_empty() { return; }
        let i = (((y - h.r.y) / h.r.h * hs.len() as f32).max(0.0) as usize).min(hs.len() - 1);
        let t = self.laci_tata();
        if let Some(n) = self.hasil.iter().position(|&a| self.apps[a].huruf() == hs[i]) {
            let ke = ((n / t.1) as f32 * t.2 + self.cadang_h(&t)).min(self.skrol.maks);
            if self.skrol.x != ke { self.skrol.x = ke; self.skrol.v = 0.0; self.getar(); }
        }
    }
    fn huruf_ada(&self) -> Vec<char> { let mut v: Vec<char> = self.hasil.iter().map(|&i| self.apps[i].huruf()).collect(); v.dedup(); v }

    fn jalan(&mut self, h: Hit) {
        match h.a {
            Aksi::Lancar(i) => { self.lancar(i); }
            Aksi::Folder(id) => { self.asal_folder = h.r; self.buka = Buka::Folder(id); self.skrol_f.kosong(); self.fol.ke = 1.0; }
            Aksi::Kumpulan(k) => { self.asal_folder = h.r; self.buka = Buka::Kumpulan(k); self.skrol_f.kosong(); self.fol.ke = 1.0; }
            Aksi::BukaLaci => self.buka_laci(),
            Aksi::TutupLaci => self.tutup_laci(),
            Aksi::Siap => self.laras.ke = 0.0,
            Aksi::Tab(n) => self.tab = n,
            Aksi::Gaya(n) => { self.s.tet.gaya = n; self.hal.ke = 0.0; self.kotor = true; }
            Aksi::Laci(n) => { self.s.tet.laci = n; self.kotor = true; }
            Aksi::Kol(n) => { self.s.tet.kol = n; self.kotor = true; }
            Aksi::Bentuk(n) => { self.s.tet.bentuk = n; self.kotor = true; self.keluar.push_back((p::IKON, String::new())); }
            Aksi::Togol(n) => {
                let t = &mut self.s.tet;
                match n { 0 => t.nama = !t.nama, 1 => t.tema = !t.tema, _ => t.latar = !t.latar }
                if n == 1 { self.keluar.push_back((p::IKON, String::new())); }
                self.kotor = true;
            }
            Aksi::Cip(k) => { self.cip = k; self.skrol.kosong(); self.cari_semula(); }
            Aksi::Media(n) => self.keluar.push_back((p::MEDIA, n.to_string())),
            Aksi::Menu(n) => self.pilih_menu(n),
            Aksi::TutupMenu => self.tutup_menu(),
            Aksi::TutupFolder => self.tutup_folder(),
            Aksi::NamaFolder(id) => self.keluar.push_back((p::NAMA_FOLDER, id.to_string())),
            Aksi::Jam => self.keluar.push_back((p::JAM, String::new())),
            Aksi::Tarikh => self.keluar.push_back((p::TARIKH, String::new())),
            Aksi::Kertas => self.keluar.push_back((p::KERTAS, String::new())),
            Aksi::Pek => self.keluar.push_back((p::PEK, String::new())),
            Aksi::Lagu => self.keluar.push_back((p::LAGU, String::new())),
            Aksi::Web => self.web(),
            Aksi::Medan => self.papan(true),
            Aksi::Saiz | Aksi::Huruf | Aksi::Kosong => {}
        }
    }

    /// Jari kekal di tempatnya: menu app, atau laras skrin utama di atas kertas dinding.
    fn tekan_lama(&mut self) {
        if self.menu.is_some() || self.laras.ke > 0.0 { return; }
        let Some(h) = self.kena else {
            if self.laci.x < 0.01 && self.buka == Buka::Tiada { self.getar(); self.laras.ke = 1.0; self.mode = Mod::Habis; }
            return;
        };
        let (app, folder) = match h.a { Aksi::Lancar(i) => (Some(i), None), Aksi::Folder(f) => (None, Some(f)), _ => { if h.a == Aksi::Kosong { self.kena = None; self.tekan_lama(); } return; } };
        self.getar();
        self.kena = None;
        let mut isi = Vec::new();
        if folder.is_some() { isi.push((g::SUNTING, t::TUKAR_NAMA, 3)); } else { isi.push((g::INFO, t::INFO, 0)); }
        let tetap = matches!(h.dari, Some(Ruj::Laci(_) | Ruj::Besar(_)) | None);
        if !tetap { isi.push((g::ALIH, t::ALIH, 1)); }
        if app.is_some() { isi.push((g::BUANG, t::NYAH, 2)); }
        self.menu = Some(Menu { r: h.r, isi, app, folder, dari: h.dari });
        self.menu_p.pasang(0.0);
        self.menu_p.ke = 1.0;
    }

    fn pilih_menu(&mut self, n: u8) {
        self.tutup_menu();
        let Some(m) = &self.menu else { return };
        let kunci = m.app.and_then(|i| self.apps.get(i)).map(|a| a.kunci.clone()).unwrap_or_default();
        match n {
            0 => self.keluar.push_back((p::INFO, kunci)),
            1 => if let Some(r) = m.dari { self.cabut(r); self.s.kemas(); self.kotor = true; self.tutup_folder_kosong(); },
            2 => self.keluar.push_back((p::NYAH, kunci)),
            _ => if let Some(f) = m.folder { self.keluar.push_back((p::NAMA_FOLDER, f.to_string())) },
        }
    }
    fn tutup_folder_kosong(&mut self) { if let Buka::Folder(id) = self.buka { if self.s.folder(id).is_none_or(|f| f.isi.is_empty()) { self.tutup_folder(); } } }

    // ------------------------------------------------------------ seret dan letak
    fn cabut(&mut self, r: Ruj) -> Option<Item> {
        match r {
            Ruj::Dok(i) if i < self.s.dok.len() => Some(self.s.dok.remove(i)),
            Ruj::Muka(p, i) if self.s.muka.get(p).is_some_and(|m| i < m.len()) => Some(self.s.muka[p].remove(i)),
            Ruj::Isi(f, i) => { let f = self.s.folder_mut(f)?; (i < f.isi.len()).then(|| Item::App(f.isi.remove(i))) }
            _ => None,
        }
    }
    fn mula_seret(&mut self, r: Ruj) {
        let Some(item) = self.item(r) else { return };
        let baru = matches!(r, Ruj::Laci(_));
        if !baru && self.cabut(r).is_none() { self.mode = Mod::Habis; return; }     // folder besar kekal di tempatnya
        let mut ambil = Pegas::baharu(0.0, 26.0, 0.7, 0.002);
        ambil.ke = 1.0;
        self.seret = Some(Seret { asal: (!baru).then(|| (r, item.clone())), item, x: self.x, y: self.y, tepi: 0.0, sasar: Sasar::Tiada, ambil });
        self.mode = Mod::Seret;
        self.tutup_folder();
        if self.laci.ke > 0.0 { self.tutup_laci(); }
        self.sasar(self.kini);
    }
    fn batal_seret(&mut self) {
        let Some(s) = self.seret.take() else { return };
        if let Some((r, item)) = s.asal { self.kembalikan(r, item); }
        self.mode = Mod::Habis;
    }
    fn kembalikan(&mut self, r: Ruj, item: Item) {
        match (r, item) {
            (Ruj::Dok(i), it) => { let i = i.min(self.s.dok.len()); self.s.dok.insert(i, it); }
            (Ruj::Muka(p, i), it) => { while self.s.muka.len() <= p { self.s.muka.push(Vec::new()); } let i = i.min(self.s.muka[p].len()); self.s.muka[p].insert(i, it); }
            (Ruj::Isi(f, i), Item::App(k)) => match self.s.folder_mut(f) { Some(f) => { let i = i.min(f.isi.len()); f.isi.insert(i, k); } None => self.s.muka[0].push(Item::App(k)) },
            _ => {}
        }
    }

    fn sasar(&mut self, kini: f64) {
        let Some(s) = &self.seret else { return };
        let (x, y, app, dulu) = (s.x, s.y, matches!(s.item, Item::App(_)), s.sasar);
        let t = self.tata();
        let ada = s.asal.is_some();
        let v = self.pandang(&t);
        let m = (self.hal.ke.max(0.0) as usize).min(v.len() - 1);
        let sasar = if y < self.inset[1] + 64.0 && ada && (x - self.lw / 2.0).abs() < 110.0 { Sasar::Buang }
        else if t.dok.dalam(-8.0).ada(x, y) {
            let d: Vec<usize> = (0..self.s.dok.len()).filter(|&i| self.nampak(&self.s.dok[i])).collect();
            let gabung = d.iter().enumerate().find(|(n, _)| { let (px, py, sz) = self.petak_dok(&t, *n, d.len()); (x - px - sz / 2.0).hypot(y - py - sz / 2.0) < sz * 0.26 }).map(|e| *e.1);
            if app && d.len() >= t.dok_n { gabung.map_or(Sasar::Tiada, |i| Sasar::Gabung(Ruj::Dok(i))) }
            else if d.len() >= t.dok_n { Sasar::Tiada }
            else {
                let n = (0..d.len()).filter(|&n| { let (px, py, sz) = self.petak_dok(&t, n, d.len()); if t.lebar { y > py + sz / 2.0 } else { x > px + sz / 2.0 } }).count();
                Sasar::Dok(n)
            }
        } else if let Some(i) = [t.kad, t.kad2].iter().position(|k| app && !t.lebar && m == 0 && self.s.tet.gaya != 1 && k.ada(x, y)).filter(|&i| i < self.s.besar.len() && self.besar_guna(i)) {
            Sasar::Gabung(Ruj::Besar(i))
        } else {
            let (isi, g) = (&v[m].isi, if m == 0 { &t.grid0 } else { &t.grid });
            let dekat = isi.iter().enumerate().find(|(n, _)| { let (px, py) = self.petak(&t, m, *n, isi.len()); (x - px - t.ikon / 2.0).hypot(y - py - t.ikon / 2.0) < t.ikon * 0.34 });
            match dekat {
                Some((_, &r)) if app => Sasar::Gabung(r),
                _ => {
                    let kol = if m == 0 { t.kol0 } else { t.kol };
                    let y0 = self.petak(&t, m, 0, isi.len() + 1).1 - 9.0;
                    let k = (((x - g.x) / (g.w / kol as f32)).max(0.0) as usize).min(kol - 1);
                    let b = ((y - y0) / t.sh).max(0.0) as usize;
                    Sasar::Muka(m, (b * kol + k).min(isi.len()))
                }
            }
        };
        let tepi = if x < 22.0 { -1.0 } else if x > self.lw - if t.lebar { 0.0 } else { 22.0 } { 1.0 } else { 0.0 };
        let mut flip = 0.0;
        if let Some(s) = &mut self.seret {
            s.sasar = sasar;
            if tepi == 0.0 { s.tepi = 0.0; } else if s.tepi == 0.0 { s.tepi = kini; } else if kini - s.tepi > 0.55 { s.tepi = kini + 0.2; flip = tepi; }
        }
        if sasar != dulu && dulu != Sasar::Tiada { self.getar(); }
        if flip != 0.0 {
            let ke = m as f32 + flip;
            if ke >= 0.0 {
                if ke as usize >= v.len() { if v[m].isi.is_empty() { return; } self.s.muka.push(Vec::new()); }
                self.hal.ke = ke;
                self.getar();
            }
        }
    }

    fn letak(&mut self) {
        self.sasar(self.kini);
        let t = self.tata();
        let v = self.pandang(&t);
        let Some(s) = self.seret.take() else { return };
        match s.sasar {
            Sasar::Buang => {}
            Sasar::Tiada => { if let Some((r, i)) = s.asal { self.kembalikan(r, i); } }
            Sasar::Dok(n) => {
                let d: Vec<usize> = (0..self.s.dok.len()).filter(|&i| self.nampak(&self.s.dok[i])).collect();
                let i = d.get(n).copied().unwrap_or(self.s.dok.len());
                self.s.dok.insert(i, s.item);
            }
            Sasar::Muka(m, n) => {
                let m = m.min(v.len() - 1);
                let p = v[m].p;
                // kedudukan selepas folder besar (landskap) bermaksud awal muka
                let i = match v[m].isi.get(n) { Some(Ruj::Muka(_, i)) => *i, Some(_) => 0, None => match v[m].isi.last() { Some(Ruj::Muka(_, i)) => i + 1, _ => 0 } };
                let i = i.min(self.s.muka[p].len());
                self.s.muka[p].insert(i, s.item);
            }
            Sasar::Gabung(r) => self.gabung(r, s.item, s.asal),
        }
        self.s.kemas();
        self.kotor = true;
        let n = self.bil_muka() as f32 - 1.0;
        if self.hal.ke > n { self.hal.ke = n; }
        self.getar();
    }

    fn gabung(&mut self, r: Ruj, item: Item, asal: Option<(Ruj, Item)>) {
        let Item::App(k) = item else { if let Some((r, i)) = asal { self.kembalikan(r, i); } return };
        if let Ruj::Besar(i) = r { if let Some(f) = self.s.besar.get_mut(i) { if !f.isi.contains(&k) { f.isi.push(k); } } return; }
        match self.item(r) {
            Some(Item::Folder(f)) => if let Some(f) = self.s.folder_mut(f.id) { if !f.isi.contains(&k) { f.isi.push(k); } },
            Some(Item::App(b)) if b != k => {
                let f = Item::Folder(self.s.folder_baharu("", vec![b, k]));
                match r { Ruj::Dok(i) => self.s.dok[i] = f, Ruj::Muka(p, i) => self.s.muka[p][i] = f, _ => {} }
            }
            _ => {}
        }
    }
}

#[path = "lukis.rs"]
mod lukis;
