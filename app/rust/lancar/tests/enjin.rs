use cuslancar::enjin::{op, p, Aksi, Enjin, Ruj, L};
use cuslancar::susun::{Item, Susun};
use cuslancar::{cari, ikon};

const NAMA: [&str; 24] = ["Telefon", "Mesej", "Pelayar", "Kamera", "Galeri", "Muzik", "Fail", "Jam", "Kalendar", "Kalkulator", "Cuaca", "Peta", "Nota", "E-mel", "Tetapan", "Gedung", "Perakam", "Radio", "Zapya", "Ünlü", "Bank", "Wang", "YouTube Music", "123 Kira"];
fn rekod() -> String { NAMA.iter().enumerate().map(|(i, n)| format!("com.a{i}/M#0\t{n}\t{}\t{}\n", if i < 16 { i + 1 } else { 0 }, i % 5 + 1)).collect() }

struct T { e: Enjin, t: f64 }
impl T {
    fn baharu() -> T { Self::saiz(393.0, 852.0) }
    fn saiz(w: f32, h: f32) -> T {
        let mut e = Enjin::baharu();
        e.saiz(w, h, [0.0, 30.0, 0.0, 16.0]);
        e.pasang_apps(&rekod());
        e.s = Susun::lalai(&e.apps, "Harian", "Kerja");
        let mut t = T { e, t: 1.0 };
        t.diam();
        t
    }
    fn langkah(&mut self) -> bool { self.t += 1.0 / 60.0; let h = self.e.bingkai(self.t); self.semak(); h }
    fn diam(&mut self) { for _ in 0..400 { if !self.langkah() { return; } } panic!("tidak pernah diam"); }
    /// Setiap bingkai: tiada nombor rosak, potong/pulih seimbang.
    fn semak(&self) {
        let mut d = 0;
        for c in self.e.k.chunks(L) {
            assert!(c.iter().all(|v| v.is_finite()), "{c:?}");
            if c[0] == op::POTONG || c[0] == op::UBAH { d += 1; }
            if c[0] == op::PULIH { d -= 1; assert!(d >= 0); }
        }
        assert_eq!(d, 0);
    }
    fn di(&self, a: impl Fn(&Aksi) -> bool) -> (f32, f32) { let h = self.e.hit.iter().rev().find(|h| a(&h.a)).expect("tiada kawasan"); (h.r.x + h.r.w / 2.0, h.r.y + h.r.h / 2.0) }
    fn ruj(&self, r: Ruj) -> (f32, f32) { let h = self.e.hit.iter().rev().find(|h| h.dari == Some(r)).expect("tiada item"); (h.r.x + h.r.w / 2.0, h.r.y + h.r.h / 2.0) }
    fn tekan(&mut self, (x, y): (f32, f32)) { self.e.sentuh(0, x, y, self.t); self.langkah(); self.langkah(); self.e.sentuh(2, x, y, self.t); self.diam(); }
    fn leret(&mut self, a: (f32, f32), b: (f32, f32)) {
        self.e.sentuh(0, a.0, a.1, self.t);
        for i in 1..=8 { self.langkah(); let k = i as f32 / 8.0; self.e.sentuh(1, a.0 + (b.0 - a.0) * k, a.1 + (b.1 - a.1) * k, self.t); }
        self.e.sentuh(2, b.0, b.1, self.t);
        self.diam();
    }
    fn seret(&mut self, a: (f32, f32), b: (f32, f32)) {
        self.e.sentuh(0, a.0, a.1, self.t);
        for _ in 0..40 { self.langkah(); }
        for i in 1..=30 { let k = i as f32 / 30.0; self.e.sentuh(1, a.0 + (b.0 - a.0) * k, a.1 + (b.1 - a.1) * k, self.t); self.langkah(); }
        for _ in 0..10 { self.langkah(); }
        self.e.sentuh(2, b.0, b.1, self.t);
        self.diam();
    }
    fn acara(&mut self, k: i32) -> Option<String> { let v: Vec<_> = self.e.keluar.drain(..).collect(); v.into_iter().rev().find(|x| x.0 == k).map(|x| x.1) }
    fn semua(&self) -> Vec<String> {
        let s = &self.e.s;
        let mut v: Vec<String> = s.dok.iter().chain(s.muka.iter().flatten()).flat_map(|i| match i { Item::App(k) => vec![k.clone()], Item::Folder(f) => f.isi.clone() }).collect();
        v.sort(); v
    }
}

#[test] fn buka_app_dan_laci() {
    let mut t = T::baharu();
    let d = t.ruj(Ruj::Dok(0));
    t.tekan(d);
    assert!(t.acara(p::LANCAR).unwrap().starts_with("com.a0/M#0\t"));
    t.leret((200.0, 650.0), (200.0, 300.0));
    let a = t.di(|a| matches!(a, Aksi::Lancar(_)));
    t.e.teks_cari("ka");
    t.diam();
    t.e.cari_enter();
    assert!(t.acara(p::LANCAR).unwrap().starts_with("com.a"), "{a:?}");
    assert!(t.e.kembali(false));
    t.diam();
    t.ruj(Ruj::Dok(1));
    assert!(!t.e.kembali(false));
}

#[test] fn jari_kedua_membatalkan() {
    // Android masih menghantar gerak dan angkat selepas batal: tiada app boleh terbuka
    let mut t = T::baharu();
    let (x, y) = t.ruj(Ruj::Dok(0));
    for (a, d) in [(0, 0.0), (3, 0.0), (1, 3.0), (1, 40.0), (2, 40.0)] { t.e.sentuh(a, x, y - d, t.t); t.langkah(); }
    t.diam();
    assert!(t.acara(p::LANCAR).is_none());
}
#[test] fn tarik_ke_bawah_buka_notifikasi_dan_laci_tutup() {
    let mut t = T::baharu();
    t.leret((200.0, 420.0), (200.0, 600.0));
    assert!(t.acara(p::NOTIFIKASI).is_some());
    t.leret((200.0, 650.0), (200.0, 300.0));
    t.leret((200.0, 200.0), (200.0, 700.0));
    t.ruj(Ruj::Dok(0));
}

#[test] fn semua_gaya_bentuk_dan_lajur() {
    for (w, h) in [(393.0, 852.0), (852.0, 393.0), (360.0, 780.0), (800.0, 360.0)] {
        for gaya in 0..3 { for laci in 0..2 { for kol in 4..7 {
            let mut t = T::saiz(w, h);
            (t.e.s.tet.gaya, t.e.s.tet.laci, t.e.s.tet.kol) = (gaya, laci, kol);
            t.diam();
            // setiap app dan dok di dalam skrin, tiada yang bertindih
            let v: Vec<_> = t.e.hit.iter().filter(|h| h.dari.is_some()).map(|h| h.r).collect();
            for (i, a) in v.iter().enumerate() {
                assert!(a.x >= 0.0 && a.y >= 30.0 && a.x + a.w <= w + 0.1 && a.y + a.h <= h - 15.9, "{w}x{h} g{gaya} k{kol} {a:?}");
                for b in &v[i + 1..] { assert!(a.x + a.w <= b.x + 0.1 || b.x + b.w <= a.x + 0.1 || a.y + a.h <= b.y + 0.1 || b.y + b.h <= a.y + 0.1, "{w}x{h} g{gaya} k{kol} {a:?} {b:?}"); }
            }
            let t0 = t.di(|a| *a == Aksi::BukaLaci);
            t.tekan(t0);
            assert!(t.e.hit.iter().any(|h| matches!(h.dari, Some(Ruj::Laci(_)))));
        } } }
    }
}

#[test] fn seret_dalam_dok_ke_muka_dan_folder() {
    let mut t = T::baharu();
    let (asal, n, d) = (t.semua(), t.e.s.muka[0].len(), t.e.s.dok.len());
    let (a, b) = (t.ruj(Ruj::Dok(0)), t.ruj(Ruj::Muka(0, 1)));
    t.seret(a, (b.0 + 36.0, b.1));
    assert_eq!((t.e.s.dok.len(), t.e.s.muka[0].len()), (d - 1, n + 1));
    assert_eq!(t.semua(), asal);
    // app di atas app = folder
    let (a, b) = (t.ruj(Ruj::Muka(0, 0)), t.ruj(Ruj::Muka(0, 3)));
    t.seret(a, b);
    let f = t.e.s.muka[0].iter().find_map(|i| match i { Item::Folder(f) => Some(f.clone()), _ => None }).expect("folder");
    assert_eq!(f.isi.len(), 2);
    assert_eq!(t.semua(), asal);
    // keluarkan satu: folder kembali menjadi app
    let q = t.di(|a| *a == Aksi::Folder(f.id));
    t.tekan(q);
    let i = t.ruj(Ruj::Isi(f.id, 0));
    t.seret(i, (330.0, 700.0));
    assert!(!t.e.s.muka[0].iter().any(|i| matches!(i, Item::Folder(_))));
    assert_eq!(t.semua(), asal);
    // ke atas = buang
    let a = t.ruj(Ruj::Muka(0, 0));
    t.seret(a, (196.0, 60.0));
    assert_eq!(t.semua().len(), asal.len() - 1);
}

#[test] fn seret_dari_laci_dan_muka_baharu() {
    let mut t = T::baharu();
    let n = t.semua().len();
    let q = t.di(|a| *a == Aksi::BukaLaci);
    t.tekan(q);
    let i = t.e.hit.iter().rev().find(|h| matches!(h.dari, Some(Ruj::Laci(i)) if i >= 16)).unwrap().r;
    t.seret((i.x + 20.0, i.y + 20.0), (330.0, 700.0));
    assert_eq!(t.semua().len(), n + 1);
    // tahan di tepi kanan: muka baharu
    let a = t.ruj(Ruj::Muka(0, 0));
    t.e.sentuh(0, a.0, a.1, t.t);
    for _ in 0..40 { t.langkah(); }
    t.e.sentuh(1, 388.0, 400.0, t.t); t.langkah(); t.e.sentuh(1, 389.0, 400.0, t.t);
    for _ in 0..45 { t.langkah(); }
    t.e.sentuh(1, 200.0, 400.0, t.t); t.langkah();
    t.e.sentuh(2, 200.0, 400.0, t.t);
    t.diam();
    assert_eq!(t.e.s.muka.len(), 2);
    assert_eq!(t.semua().len(), n + 1);
}

#[test] fn menu_dan_batal() {
    let mut t = T::baharu();
    let a = t.ruj(Ruj::Dok(1));
    t.e.sentuh(0, a.0, a.1, t.t);
    for _ in 0..40 { t.langkah(); }
    t.e.sentuh(2, a.0, a.1, t.t);
    t.diam();
    let m = t.di(|a| *a == Aksi::Menu(0));
    t.tekan(m);
    assert_eq!(t.acara(p::INFO).unwrap(), "com.a1/M#0");
    // sentuhan dibatalkan sistem di tengah seretan: susunan tidak berubah
    let asal = t.e.s.clone();
    t.e.sentuh(0, a.0, a.1, t.t);
    for _ in 0..40 { t.langkah(); }
    t.e.sentuh(1, 200.0, 500.0, t.t); t.langkah();
    t.e.sentuh(3, 200.0, 500.0, t.t);
    t.diam();
    assert_eq!(t.e.s.dok, asal.dok);
    assert_eq!(t.e.s.muka, asal.muka);
}

#[test] fn laras() {
    let mut t = T::baharu();
    t.e.sentuh(0, 200.0, 170.0, t.t);
    // tekan lama di ruang kosong: pilih titik yang tiada kawasan
    t.e.sentuh(3, 200.0, 170.0, t.t);
    let (mut x, mut y) = (0.0, 0.0);
    'c: for b in 0..80 { for a in 0..39 { let (p, q) = (a as f32 * 10.0 + 5.0, b as f32 * 10.0 + 40.0); if !t.e.hit.iter().any(|h| h.r.ada(p, q)) { (x, y) = (p, q); break 'c; } } }
    t.e.sentuh(0, x, y, t.t);
    for _ in 0..40 { t.langkah(); }
    t.e.sentuh(2, x, y, t.t);
    t.diam();
    let g = t.di(|a| *a == Aksi::Gaya(2)); t.tekan(g);
    assert_eq!(t.e.s.tet.gaya, 2);
    let g = t.di(|a| *a == Aksi::Tab(1)); t.tekan(g);
    let g = t.di(|a| *a == Aksi::Bentuk(0)); t.tekan(g);
    let g = t.di(|a| *a == Aksi::Togol(1)); t.tekan(g);
    assert!(t.e.s.tet.tema && t.e.s.tet.bentuk == 0 && t.acara(p::IKON).is_some());
    let g = t.di(|a| *a == Aksi::Tab(3)); t.tekan(g);
    let g = t.di(|a| *a == Aksi::Laci(1)); t.tekan(g);
    let g = t.di(|a| *a == Aksi::Siap); t.tekan(g);
    t.ruj(Ruj::Dok(0));
    assert_eq!(Susun::baca(&t.e.s.tulis()).unwrap(), t.e.s);
}

#[test] fn simpan_dan_rosak() {
    let mut t = T::baharu();
    let f = t.e.s.folder_baharu("Nama\tpelik\nsini", vec!["a/b#0".into(), "c/d#10".into()]);
    t.e.s.muka.push(vec![Item::Folder(f)]);
    let s = t.e.s.tulis();
    let b = Susun::baca(&s).unwrap();
    assert_eq!(b.muka.len(), 2);
    assert_eq!(b.tulis(), s);
    for i in 0..s.len() - 1 { if s.is_char_boundary(i) { assert!(Susun::baca(&s[..i]).is_none()); } }
    t.e.s.buang(|k| k.starts_with("a/"));
    assert!(matches!(&t.e.s.muka[1][0], Item::App(k) if k == "c/d#10"));
}

#[test] fn carian() {
    let a: Vec<_> = rekod().lines().filter_map(cari::App::dari).collect();
    let q = |s| cari::cari(&a, s, 0).into_iter().map(|i| NAMA[i]).collect::<Vec<_>>();
    assert_eq!(q("unlu"), ["Ünlü"]);
    assert_eq!(q("music")[0], "YouTube Music");
    assert_eq!(q("ym")[0], "YouTube Music");
    assert_eq!(q("ka")[..3], ["Kamera", "Kalendar", "Kalkulator"]);
    assert!(q("xyzzy").is_empty());
    assert_eq!(a[23].huruf(), '#');
}

#[test] fn topeng_ikon() {
    for b in 0..3 {
        let n = 96;
        let mut p = vec![-1i32; n * (n + 4)];
        ikon::topeng(&mut p, n, n + 4, b);
        assert_eq!(p[0], 0);
        assert_eq!(p[n / 2 * (n + 4) + n / 2], -1);
        assert_eq!(p[n], -1, "luar lebar tidak disentuh");
        for y in 0..n { for x in 0..n { let a = |x: usize| (p[y * (n + 4) + x] as u32 >> 24) as i32; assert!((a(x) - a(n - 1 - x)).abs() <= 2); } }
    }
}

/// Jari rawak: tiada panik, tiada app hilang kecuali dibuang, sentiasa kembali diam.
#[test] fn rawak() {
    let mut s = 7u64;
    let mut r = move |n: u64| { s ^= s << 13; s ^= s >> 7; s ^= s << 17; s % n };
    for k in 0..40 {
        let mut t = if k % 2 == 0 { T::baharu() } else { T::saiz(852.0, 393.0) };
        (t.e.s.tet.gaya, t.e.s.tet.laci) = ((k % 3) as u8, (k / 3 % 2) as u8);
        for _ in 0..60 {
            let (w, h) = if k % 2 == 0 { (393, 852) } else { (852, 393) };
            t.e.sentuh(0, r(w) as f32, r(h) as f32, t.t);
            for _ in 0..r(50) { t.langkah(); }
            for _ in 0..r(12) { t.e.sentuh(1, r(w) as f32, r(h) as f32, t.t); t.langkah(); }
            t.e.sentuh(2 + (r(8) == 0) as i32, r(w) as f32, r(h) as f32, t.t);
            for _ in 0..r(30) { t.langkah(); }
            if r(10) == 0 { t.e.pasang_apps(&rekod()); }
            if r(10) == 0 { t.e.kembali(r(2) == 0); }
            if r(20) == 0 { t.e.sorok(); t.e.masuk(); }
        }
        t.diam();
        assert_eq!(Susun::baca(&t.e.s.tulis()).unwrap().tulis(), t.e.s.tulis());
    }
}
