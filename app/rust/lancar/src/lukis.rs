//! Satu bingkai: langkah semua pegas, kemudian senarai arahan lukis dan kawasan sentuhan (yang terakhir di atas).
use super::*;
use std::hash::{DefaultHasher, Hash, Hasher};

const KIRI: f32 = 0.0;
const TENGAH: f32 = 1.0;
const KANAN: f32 = 2.0;
const TEBAL: f32 = 4.0;
const NIPIS: f32 = 8.0;
const BAYANG: f32 = 16.0;

fn had(x: f32) -> f32 { x.clamp(0.0, 1.0) }

impl Enjin {
    /// true = masih bergerak, minta bingkai seterusnya.
    pub fn bingkai(&mut self, kini: f64) -> bool {
        // selepas berehat, masa lama sejak bingkai terakhir bukan masa animasi
        let dt = (kini - self.kini).clamp(0.0, if self.rehat { 1.0 / 60.0 } else { 0.05 }) as f32;
        self.kini = kini;
        self.bingkai = self.bingkai.wrapping_add(1);
        if self.mode == Mod::Tekan && kini - self.t0 > LAMA && (self.kena.is_some() || self.menu.is_none()) { self.tekan_lama(); if self.mode == Mod::Tekan { self.kena = None; } }
        if self.mode == Mod::Seret { self.sasar(kini); }
        let cepat = self.tanpa_gerak;
        let jari = matches!(self.mode, Mod::Muka | Mod::TarikLaci);
        let mut hidup = matches!(self.mode, Mod::Tekan | Mod::Seret);
        let mut langkah = |p: &mut Pegas| { if cepat { let k = p.ke; p.pasang(k); } else { p.langkah(dt); } hidup |= !p.diam(); };
        if !jari { langkah(&mut self.hal); langkah(&mut self.laci); }
        for p in [&mut self.laras, &mut self.fol, &mut self.menu_p, &mut self.turun, &mut self.masuk] { langkah(p); }
        if let Some(s) = &mut self.seret { langkah(&mut s.ambil); }
        for t in self.tempat.values_mut() { langkah(&mut t.x); langkah(&mut t.y); }
        self.skrol.langkah(dt);
        self.skrol_f.langkah(dt);
        hidup |= !self.skrol.pegang && !self.skrol.diam() || !self.skrol_f.pegang && !self.skrol_f.diam();
        if self.fol.ke == 0.0 && self.fol.diam() { self.buka = Buka::Tiada; }
        if self.menu_p.ke == 0.0 && self.menu_p.diam() { self.menu = None; }

        self.k.clear();
        self.hit.clear();
        self.kira.clear();
        if self.lw < 1.0 { return false; }
        let t = self.tata();
        // laci menutup bar status: warna ikonnya mesti ikut laci, bukan kertas dinding
        let bar = self.laci.x > 0.6;
        if bar != self.bar { self.bar = bar; self.keluar.push_back((p::BAR, u8::from(bar).to_string())); }
        if self.laci.x < 0.999 { self.rumah(&t); }
        if self.laras.x > 0.002 { self.lembar_laras(&t); }
        if self.laci.x > 0.002 { self.lembar_laci(); }
        self.a = 1.0;
        if self.buka != Buka::Tiada { self.lembar_folder(&t); }
        if self.menu.is_some() { self.lembar_menu(); }
        self.lukis_seret(&t);
        let b = self.bingkai;
        self.tempat.retain(|_, v| v.bingkai == b);
        // sasaran baharu yang ditetapkan semasa melukis
        self.rehat = !(hidup || self.tempat.values().any(|v| !v.x.diam() || !v.y.diam()));
        !self.rehat
    }

    // ------------------------------------------------------------ alat
    #[allow(clippy::too_many_arguments)]
    fn arah(&mut self, o: f32, ruj: f32, r: R, j: f32, a: f32, warna: f32, e: f32) {
        self.k.extend_from_slice(&[o, ruj, r.x, r.y, r.w, r.h, j, a * self.a, warna, e]);
    }
    fn kotak(&mut self, r: R, j: f32, warna: f32) { self.arah(op::KOTAK, 0.0, r, j, 1.0, warna, 0.0); }
    fn kotak_a(&mut self, r: R, j: f32, warna: f32, a: f32) { self.arah(op::KOTAK, 0.0, r, j, a, warna, 0.0); }
    fn ikon(&mut self, i: usize, x: f32, y: f32, s: f32) { self.arah(op::IKON, i as f32, R::b(x, y, s, s), 0.0, 1.0, 0.0, 0.0); }
    /// (x, y): titik jajaran dan tengah menegak; `w`: lebar paling banyak.
    #[allow(clippy::too_many_arguments)]
    fn teks(&mut self, id: u32, x: f32, y: f32, w: f32, saiz: f32, warna: f32, gaya: f32) { self.arah(op::TEKS, id as f32, R::b(x, y, w, 0.0), saiz, 1.0, warna, gaya); }
    fn glif(&mut self, g: u32, cx: f32, cy: f32, s: f32, warna: f32) { self.arah(op::GLIF, g as f32, R::b(cx - s / 2.0, cy - s / 2.0, s, s), 0.0, 1.0, warna, 0.0); }
    fn potong(&mut self, r: R, j: f32) { self.arah(op::POTONG, 0.0, r, j, 1.0, 0.0, 0.0); }
    fn ubah(&mut self, x: f32, y: f32, skala: f32, ty: f32) { self.arah(op::UBAH, 0.0, R::b(x, y, skala, ty), 0.0, 1.0, 0.0, 0.0); }
    fn pulih(&mut self) { self.arah(op::PULIH, 0.0, R::default(), 0.0, 1.0, 0.0, 0.0); }
    fn sentuhan(&mut self, r: R, a: Aksi, teks: u32, dari: Option<Ruj>) { self.hit.push(Hit { r, a, teks, dari }); }
    /// Butang ditekan mengecil sedikit.
    fn tekan(&self, a: Aksi, r: &R) -> f32 {
        if self.kena.is_some_and(|h| h.a == a && (h.r.x - r.x).abs() < 1.0 && (h.r.y - r.y).abs() < 1.0) { 1.0 - 0.08 * self.turun.x } else { 1.0 }
    }

    /// Kedudukan item yang bergerak dengan pegas bila tempatnya bertukar dalam muka yang sama.
    fn gelongsor(&mut self, kunci: &str, muka: i32, x: f32, y: f32) -> (f32, f32) {
        let mut h = DefaultHasher::new();
        (kunci, muka < 0).hash(&mut h);
        let asas = h.finish();
        let n = self.kira.entry(asas).or_insert(0);
        *n += 1;
        let k = asas.wrapping_add(*n as u64);
        let b = self.bingkai;
        let t = self.tempat.entry(k).or_insert_with(|| Tempat { muka, x: Pegas::baharu(x, 18.0, 0.86, 0.2), y: Pegas::baharu(y, 18.0, 0.86, 0.2), bingkai: b });
        if t.muka != muka { t.muka = muka; t.x.pasang(x); t.y.pasang(y); }
        t.x.ke = x; t.y.ke = y; t.bingkai = b;
        (t.x.x, t.y.x)
    }

    fn folder_kecil(&mut self, f: &Folder, x: f32, y: f32, s: f32) {
        let j = match self.s.tet.bentuk { 0 => s / 2.0, 1 => s * 0.3, _ => s * 0.16 };
        self.kotak(R::b(x, y, s, s), j, w::FOLDER);
        let isi = self.isi_folder(f);
        let (g, m) = (s * 0.34, s * 0.30);
        for (n, (_, i)) in isi.iter().take(4).enumerate() {
            let (cx, cy) = (x + s / 2.0 + if n % 2 == 0 { -g } else { g } / 1.9, y + s / 2.0 + if n < 2 { -g } else { g } / 1.9);
            self.ikon(*i, cx - m / 2.0, cy - m / 2.0, m);
        }
    }

    fn item_di(&mut self, it: &Item, r: Ruj, x: f32, y: f32, s: f32, nama: Option<(f32, f32)>, hidup: bool) {
        let aksi = match it { Item::App(k) => match self.app(k) { Some(i) => Aksi::Lancar(i), None => return }, Item::Folder(f) => Aksi::Folder(f.id) };
        let id = match aksi { Aksi::Lancar(i) => t::APP + i as u32, Aksi::Folder(f) => t::FOLDER + f, _ => 0 };
        let kotak = R::b(x, y, s, s);
        let sk = self.tekan(aksi, &kotak);
        if self.seret.as_ref().is_some_and(|q| q.sasar == Sasar::Gabung(r)) { self.kotak(kotak.dalam(-7.0), (s + 14.0) * 0.32, w::FOLDER); }
        let (q, d) = (s * sk, s * (1.0 - sk) / 2.0);
        match it { Item::App(_) => if let Aksi::Lancar(i) = aksi { self.ikon(i, x + d, y + d, q) }, Item::Folder(f) => self.folder_kecil(f, x + d, y + d, q) }
        if let Some((lebar, warna)) = nama { self.teks(id, x + s / 2.0, y + s + 12.0, lebar, 12.0, warna, TENGAH + if warna == w::RUMAH { BAYANG } else { 0.0 }); }
        if hidup { self.sentuhan(kotak, aksi, id, Some(r)); }
    }

    /// Kad 2x2: tiga app besar dan satu petak kecil yang membuka semuanya.
    #[allow(clippy::too_many_arguments)]
    fn kad_app(&mut self, r: R, isi: &[usize], dari: impl Fn(usize) -> Ruj, buka: Aksi, teks: u32, latar: f32, warna_nama: f32, hidup: bool) {
        self.kotak(r, 26.0, latar);
        if hidup { self.sentuhan(r, buka, teks, None); }
        let s = ((r.w - 42.0) / 2.0).min((r.h - 40.0) / 2.0).min(60.0);
        let (gx, gy) = ((r.w - 2.0 * s) / 3.0, (r.h - 2.0 * s) / 3.0);
        let besar = if isi.len() <= 4 { isi.len() } else { 3 };
        for (n, &i) in isi.iter().enumerate().take(besar) {
            let (x, y) = (r.x + gx + (n % 2) as f32 * (s + gx), r.y + gy + (n / 2) as f32 * (s + gy));
            let k = R::b(x, y, s, s);
            let q = self.tekan(Aksi::Lancar(i), &k);
            self.ikon(i, x + s * (1.0 - q) / 2.0, y + s * (1.0 - q) / 2.0, s * q);
            if hidup { self.sentuhan(k, Aksi::Lancar(i), t::APP + i as u32, Some(dari(n))); }
        }
        if isi.len() > 4 {
            let (x, y, m) = (r.x + 2.0 * gx + s, r.y + 2.0 * gy + s, (s - 5.0) / 2.0);
            for (n, &i) in isi[3..].iter().take(4).enumerate() { self.ikon(i, x + (n % 2) as f32 * (m + 5.0), y + (n / 2) as f32 * (m + 5.0), m); }
        }
        self.teks(teks, r.cx(), r.y + r.h + 13.0, r.w, 12.5, warna_nama, TENGAH + if warna_nama == w::RUMAH { BAYANG } else { 0.0 });
    }

    // ------------------------------------------------------------ skrin utama
    fn rumah(&mut self, t: &Tata) {
        let (l, z) = (had(self.laci.x), self.laras.x);
        self.a = had(1.0 - l * 1.8) * had(self.masuk.x) * (1.0 - 0.72 * had(self.fol.x) * f32::from(self.laci.x < 0.5));
        let hidup = self.laci.ke == 0.0 && self.laras.ke == 0.0;
        // landskap: pratonton muat di sebelah kiri panel
        let kecil = if t.lebar { (1.0 - (self.lw - self.inset[0] - self.inset[2] - 374.0) / self.lw).clamp(0.36, 0.7) } else { 0.38 };
        let s = (1.0 - 0.07 * l) * (0.94 + 0.06 * self.masuk.x) * (1.0 - kecil * z);
        self.ubah(camp(self.lw / 2.0, if t.lebar { self.inset[0] + 10.0 } else { self.lw / 2.0 }, z), camp(self.lh / 2.0, if t.lebar { self.lh / 2.0 } else { self.inset[1] + 6.0 }, z), s, 0.0);
        if z > 0.01 { let a = 0.16 * had(z); self.kotak_a(R::b(0.0, 0.0, self.lw, self.lh), 40.0, w::PUTIH, a); }
        let v = self.pandang(t);
        let akhir = v.len() as f32 - 1.0;
        if self.mode != Mod::Muka && self.hal.ke > akhir { self.hal.ke = akhir; }
        if t.lebar { self.widget_kiri(t, hidup); }
        let sasar = self.seret.as_ref().map(|s| s.sasar);
        for (m, muka) in v.iter().enumerate() {
            // landskap: hanya petak app yang menggelongsor, jam di kiri kekal
            let (lebar, awal) = if t.lebar { (t.grid.w + 18.0, t.grid.x - 9.0) } else { (self.lw, 0.0) };
            let dx = (m as f32 - self.hal.x) * lebar;
            if dx.abs() >= lebar { continue; }
            if t.lebar { self.potong(R::b(awal, 0.0, lebar, self.lh), 0.0); }
            if m == 0 && !t.lebar { self.widget_atas(t, dx, hidup && dx.abs() < 1.0); }
            let celah = match sasar { Some(Sasar::Muka(a, n)) if a == m => n, _ => usize::MAX };
            let jumlah = muka.isi.len() + usize::from(celah != usize::MAX);
            for (n, &r) in muka.isi.iter().enumerate() {
                let Some(it) = self.item(r) else { continue };
                let (x, y) = self.petak(t, m, n + usize::from(n >= celah), jumlah);
                let kunci = match &it { Item::App(k) => k.clone(), Item::Folder(f) => format!("#{}", f.id) };
                let (x, y) = self.gelongsor(&kunci, m as i32, x, y);
                let kol = if m == 0 { t.kol0 } else { t.kol };
                let nama = self.s.tet.nama.then_some((t.grid.w / kol as f32 - 6.0, w::RUMAH));
                self.item_di(&it, r, x + dx, y, t.ikon, nama, hidup && dx.abs() < 1.0);
            }
            if t.lebar { self.pulih(); }
        }
        // titik muka
        let n = v.len();
        let cx = if t.lebar { t.grid.cx() } else { self.lw / 2.0 };
        for i in 0..n {
            let p = had(1.0 - (i as f32 - self.hal.x).abs());
            let r = R::b(cx + (i as f32 - (n as f32 - 1.0) / 2.0) * 15.0 - 3.0 - p * 4.0, t.titik - 3.0, 6.0 + p * 8.0, 6.0);
            self.kotak_a(r, 3.0, w::PUTIH, 0.5 + 0.5 * p);
        }
        if hidup { self.sentuhan(R::b(cx - 60.0, t.titik - 14.0, 120.0, 27.0), Aksi::BukaLaci, t::BUKA_LACI, None); }
        // dok
        if self.s.tet.latar { self.kotak(t.dok, 28.0, w::KAD); }
        let d: Vec<usize> = (0..self.s.dok.len()).filter(|&i| self.nampak(&self.s.dok[i])).collect();
        let celah = match sasar { Some(Sasar::Dok(n)) => n, _ => usize::MAX };
        let jumlah = d.len() + usize::from(celah != usize::MAX);
        for (n, &i) in d.iter().enumerate().take(6) {
            let it = self.s.dok[i].clone();
            let (x, y, s) = self.petak_dok(t, n + usize::from(n >= celah), jumlah);
            let kunci = match &it { Item::App(k) => k.clone(), Item::Folder(f) => format!("#{}", f.id) };
            let (x, y) = self.gelongsor(&kunci, -1, x, y);
            self.item_di(&it, Ruj::Dok(i), x, y, s, None, hidup);
        }
        if let Some(c) = t.cari {
            self.kotak(c, c.h / 2.0, w::KAD);
            self.glif(g::CARI, c.x + 26.0, c.cy(), 20.0, w::ATAS_KAD);
            self.teks(t::CARI, c.x + 46.0, c.cy(), c.w - 60.0, 15.0, w::ATAS_KAD, KIRI);
            if hidup { self.sentuhan(c, Aksi::BukaLaci, t::CARI, None); }
        }
        self.pulih();
        self.a = 1.0;
        if self.laras.ke > 0.0 { self.sentuhan(R::b(0.0, 0.0, self.lw, self.lh), Aksi::Siap, t::SIAP, None); }
    }

    fn jam_di(&mut self, x: f32, y: f32, lebar: f32, saiz: f32, warna: f32, hidup: bool) {
        let b = if warna == w::RUMAH { BAYANG } else { 0.0 };
        self.teks(t::JAM, x, y + saiz * 0.42, lebar, saiz, warna, KIRI + NIPIS + b);
        self.teks(t::TARIKH, x + 3.0, y + saiz * 0.92 + 12.0, lebar - 3.0, 15.0, warna, KIRI + b);
        if hidup {
            self.sentuhan(R::b(x, y, lebar, saiz * 0.86), Aksi::Jam, t::JAM, None);
            self.sentuhan(R::b(x, y + saiz * 0.88, lebar, 28.0), Aksi::Tarikh, t::TARIKH, None);
        }
    }

    fn kad_muzik(&mut self, r: R, hidup: bool) {
        self.kotak(r, 26.0, w::KAD);
        let s = (r.h - 32.0) * 0.44;
        self.arah(op::SENI, 0.0, R::b(r.x + 14.0, r.y + 14.0, s, s), 12.0, 1.0, w::AKSEN, f32::from(self.media));
        let x = r.x + 14.0 + s + 10.0;
        let sempit = r.w < 200.0;
        let (tx, ty, tw) = if sempit { (r.x + 14.0, r.y + 14.0 + s + 13.0, r.w - 28.0) } else { (x, r.y + 14.0 + s * 0.3, r.x + r.w - 14.0 - x) };
        self.teks(t::LAGU, tx, ty, tw, 13.5, w::ATAS_KAD, KIRI + TEBAL);
        if !sempit { self.teks(t::ARTIS, tx, ty + 19.0, tw, 12.0, w::ATAS_KAD, KIRI); }
        if hidup { self.sentuhan(r, Aksi::Lagu, t::LAGU, None); }
        let y = r.y + r.h - 27.0;
        let main = if self.main { (g::JEDA, t::JEDA) } else { (g::MAIN, t::MAIN) };
        for (n, (gl, tk)) in [(g::SEBELUM, t::SEBELUM), main, (g::SETERUS, t::SETERUS)].into_iter().enumerate() {
            let cx = r.cx() + (n as f32 - 1.0) * (r.w / 3.2).min(66.0);
            let k = R::b(cx - 23.0, y - 23.0, 46.0, 46.0);
            let q = self.tekan(Aksi::Media(n as u8), &k);
            self.glif(gl, cx, y, if n == 1 { 32.0 } else { 26.0 } * q, w::ATAS_KAD);
            if hidup { self.sentuhan(k, Aksi::Media(n as u8), tk, None); }
        }
    }

    fn kad_bateri(&mut self, r: R) {
        self.kotak(r, 26.0, w::KAD);
        self.glif(g::BATERI, r.x + 27.0, r.y + 28.0, 24.0, w::ATAS_KAD);
        self.teks(t::BATERI, r.x + 46.0, r.y + 28.0, r.w - 58.0, 13.0, w::ATAS_KAD, KIRI);
        self.teks(t::PERATUS, r.x + 17.0, r.y + r.h - 50.0, r.w - 34.0, 32.0, w::ATAS_KAD, KIRI + NIPIS);
        let b = R::b(r.x + 17.0, r.y + r.h - 23.0, r.w - 34.0, 8.0);
        self.kotak_a(b, 4.0, w::ATAS_KAD, 0.18);
        self.kotak(R::b(b.x, b.y, (b.w * had(self.bateri)).max(8.0), 8.0), 4.0, w::AKSEN);
    }

    fn besar_di(&mut self, i: usize, r: R, hidup: bool) {
        let Some(f) = self.s.besar.get(i).cloned() else { return };
        let isi = self.isi_folder(&f);
        if self.seret.as_ref().is_some_and(|q| q.sasar == Sasar::Gabung(Ruj::Besar(i))) { self.kotak(r.dalam(-5.0), 30.0, w::FOLDER); }
        let v: Vec<usize> = isi.iter().map(|x| x.1).collect();
        self.kad_app(r, &v, |n| Ruj::Isi(f.id, isi[n].0), Aksi::Folder(f.id), t::FOLDER + f.id, w::KAD, w::RUMAH, hidup);
    }

    fn widget_atas(&mut self, t: &Tata, dx: f32, hidup: bool) {
        let g = |r: R| R::b(r.x + dx, r.y, r.w, r.h);
        let (p, k, k2) = (g(t.panel), g(t.kad), g(t.kad2));
        match self.s.tet.gaya {
            0 => { self.jam_di(p.x + 6.0, p.y, p.w - 12.0, 82.0, w::RUMAH, hidup); self.besar_di(0, k, hidup); self.kad_muzik(k2, hidup); }
            1 => {
                self.teks(t::TARIKH, p.x + 6.0, p.y + 16.0, p.w - 12.0, 24.0, w::RUMAH, KIRI + BAYANG);
                if hidup { self.sentuhan(R::b(p.x, p.y, p.w, 34.0), Aksi::Tarikh, t::TARIKH, None); }
                if self.penggera {
                    self.glif(g::PENGGERA, p.x + 15.0, p.y + 50.0, 18.0, w::RUMAH);
                    self.teks(t::PENGGERA, p.x + 30.0, p.y + 50.0, p.w - 40.0, 14.0, w::RUMAH, KIRI + BAYANG);
                    if hidup { self.sentuhan(R::b(p.x, p.y + 36.0, p.w, 30.0), Aksi::Jam, t::PENGGERA, None); }
                }
            }
            _ => {
                let j = R::b(p.x, p.y, k.w, p.h);
                self.kotak(j, 26.0, w::KAD);
                self.jam_di(j.x + 17.0, j.y + 22.0, j.w - 28.0, 48.0, w::ATAS_KAD, hidup);
                self.kad_bateri(R::b(k2.x, p.y, k2.w, p.h));
                self.besar_di(0, k, hidup);
                self.besar_di(1, k2, hidup);
            }
        }
    }

    fn widget_kiri(&mut self, t: &Tata, hidup: bool) {
        let p = t.panel;
        self.jam_di(p.x + 4.0, p.y, p.w - 8.0, 78.0, w::RUMAH, hidup);
        match self.s.tet.gaya {
            0 => self.kad_muzik(t.kad, hidup),
            1 => if self.penggera {
                self.glif(g::PENGGERA, p.x + 15.0, p.y + 124.0, 18.0, w::RUMAH);
                self.teks(t::PENGGERA, p.x + 30.0, p.y + 124.0, p.w - 40.0, 14.0, w::RUMAH, KIRI + BAYANG);
            },
            _ => self.kad_bateri(t.kad),
        }
    }

    // ------------------------------------------------------------ laci
    /// (kawasan tatal, lajur, tinggi baris, kotak carian, kawasan cip)
    pub(super) fn laci_tata(&self) -> (R, usize, f32, R, R) {
        let [ki, at, ka, ba] = self.inset;
        let ba = ba.max(self.ime);
        let ikon = (self.s.tet.saiz as f32).min(60.0);
        let w = self.lw - ki - ka;
        let rh = ikon + 40.0;
        let huruf = if self.s.tet.laci == 0 && self.q.is_empty() { 24.0 } else { 0.0 };
        if self.lw > self.lh {
            let g = R::b(ki + 20.0, at + 72.0, w - 40.0 - huruf, self.lh - at - 72.0 - ba);
            return (g, ((g.w / (ikon + 34.0)) as usize).max(3), rh, R::b(ki + 24.0, at + 14.0, 250.0, 46.0), R::b(ki + 288.0, at + 14.0, w - 308.0, 46.0));
        }
        let c = R::b(ki + 18.0, self.lh - ba - 62.0, w - 36.0, 50.0);
        let g = R::b(ki + 14.0, at + 68.0, w - 28.0 - huruf * 0.7, c.y - 8.0 - at - 68.0);
        (g, self.s.tet.kol as usize, rh, c, R::b(ki + 16.0, at + 14.0, w - 32.0, 44.0))
    }
    /// Tinggi baris "kerap digunakan" di atas senarai ikut huruf.
    pub(super) fn cadang_h(&self, t: &(R, usize, f32, R, R)) -> f32 {
        if self.s.tet.laci == 0 && self.q.is_empty() && self.cip == 0 && !self.kumpul[0].is_empty() { t.2 + 44.0 } else { 0.0 }
    }

    #[allow(clippy::too_many_arguments)]
    fn app_laci(&mut self, i: usize, x: f32, y: f32, sw: f32, warna: f32, had_y: &R, hidup: bool) {
        let s = (self.s.tet.saiz as f32).min(60.0);
        let k = R::b(x + (sw - s) / 2.0, y, s, s);
        let q = self.tekan(Aksi::Lancar(i), &k);
        self.ikon(i, k.x + s * (1.0 - q) / 2.0, y + s * (1.0 - q) / 2.0, s * q);
        self.teks(t::APP + i as u32, k.cx(), y + s + 14.0, sw - 6.0, 12.0, warna, TENGAH);
        if hidup && y + s > had_y.y && y < had_y.y + had_y.h { self.sentuhan(k, Aksi::Lancar(i), t::APP + i as u32, Some(Ruj::Laci(i))); }
    }

    fn lembar_laci(&mut self) {
        let p = self.laci.x;
        let hidup = self.laci.ke == 1.0 && self.buka == Buka::Tiada;
        self.a = 1.0;
        let dy = (1.0 - p) * self.lh;
        if self.laci.ke == 1.0 { self.sentuhan(R::b(0.0, 0.0, self.lw, self.lh), Aksi::Kosong, 0, None); }
        self.ubah(0.0, 0.0, 1.0, dy);
        self.kotak(R::b(0.0, 0.0, self.lw, self.lh + 60.0), 30.0 * had((1.0 - p) * 8.0), w::BEKAS);
        self.a = had(p * 1.8 - 0.5);
        let t = self.laci_tata();
        let (g, kol, rh, c, cp) = t;
        // cip kumpulan
        let mula = self.hit.len();
        if self.q.is_empty() && self.s.tet.laci == 0 {
            let ada: Vec<u8> = (0..6).filter(|&k| k == 0 || !self.kumpul[k as usize].is_empty()).collect();
            let lw = (cp.w / ada.len() as f32).min(96.0);
            for (n, &k) in ada.iter().enumerate() {
                let r = R::b(cp.x + n as f32 * lw + 2.0, cp.y + 4.0, lw - 4.0, cp.h - 8.0);
                let id = if k == 0 { t::SEMUA } else { t::KUMPULAN + k as u32 };
                if self.cip == k { self.kotak(r, r.h / 2.0, w::UTAMA); }
                self.teks(id, r.cx(), r.cy(), r.w - 6.0, 12.5, if self.cip == k { w::ATAS_UTAMA } else { w::TEKS2 }, TENGAH + TEBAL);
                if hidup { self.sentuhan(r, Aksi::Cip(k), id, None); }
            }
        } else if self.s.tet.laci == 1 && self.q.is_empty() {
            self.teks(t::SEMUA, cp.x + 8.0, cp.cy(), cp.w - 16.0, 22.0, w::TEKS, KIRI + TEBAL);
        } else { self.teks(t::CARI, cp.x + 8.0, cp.cy(), cp.w - 16.0, 20.0, w::TEKS, KIRI + TEBAL); }

        self.potong(g, 0.0);
        let y0 = g.y - self.skrol.x;
        let tinggi;
        if self.s.tet.laci == 1 && self.q.is_empty() {
            let kk = if self.lw > self.lh { 4 } else { 2 };
            let kw = (g.w - 14.0 * (kk as f32 - 1.0) - 8.0) / kk as f32;
            let kh = kw.min(168.0);
            let ada: Vec<usize> = (0..6).filter(|&k| !self.kumpul[k].is_empty()).collect();
            for (n, &k) in ada.iter().enumerate() {
                let r = R::b(g.x + 4.0 + (n % kk) as f32 * (kw + 14.0), y0 + 4.0 + (n / kk) as f32 * (kh + 38.0), kw, kh);
                if r.y > g.y + g.h || r.y + kh + 30.0 < g.y { continue; }
                let isi = self.kumpul[k].clone();
                self.kad_app(r, &isi, |n| Ruj::Laci(isi[n]), Aksi::Kumpulan(k as u8), t::KUMPULAN + k as u32, w::MUKA, w::TEKS, hidup);
            }
            tinggi = ada.len().div_ceil(kk) as f32 * (kh + 38.0) + 12.0;
        } else {
            let sw = g.w / kol as f32;
            let ch = self.cadang_h(&t);
            if ch > 0.0 {
                if y0 + ch > g.y {
                    self.teks(t::CADANG, g.x + 10.0, y0 + 10.0, g.w, 12.5, w::TEKS2, KIRI + TEBAL);
                    let v: Vec<usize> = self.kumpul[0].iter().take(kol).copied().collect();
                    for (n, i) in v.into_iter().enumerate() { self.app_laci(i, g.x + n as f32 * sw, y0 + 26.0, sw, w::TEKS, &g, hidup); }
                    self.kotak_a(R::b(g.x + 10.0, y0 + ch - 11.0, g.w - 20.0, 1.0), 0.0, w::TEKS2, 0.3);
                }
            }
            let y1 = y0 + ch;
            let n = self.hasil.len();
            let dari = (((g.y - y1) / rh).floor().max(0.0) as usize * kol).min(n);
            let ke = ((((g.y + g.h - y1) / rh).ceil().max(0.0) as usize) * kol).min(n);
            for m in dari..ke.max(dari) { let i = self.hasil[m]; self.app_laci(i, g.x + (m % kol) as f32 * sw, y1 + 4.0 + (m / kol) as f32 * rh, sw, w::TEKS, &g, hidup); }
            let mut h = ch + n.div_ceil(kol) as f32 * rh + 10.0;
            if !self.q.trim().is_empty() {
                if n == 0 { self.teks(t::TIADA, g.cx(), g.y + 26.0, g.w - 20.0, 14.0, w::TEKS2, TENGAH); h += 44.0; }
                let r = R::b(g.x + 10.0, y0 + h, g.w - 20.0, 50.0);
                self.kotak(r, 25.0, w::MUKA);
                self.glif(g::CARI, r.x + 26.0, r.cy(), 20.0, w::TEKS2);
                self.teks(t::WEB, r.x + 46.0, r.cy(), r.w - 60.0, 14.5, w::TEKS, KIRI);
                if hidup { self.sentuhan(r, Aksi::Web, t::WEB, None); }
                h += 62.0;
            }
            tinggi = h;
        }
        self.skrol.maks = (tinggi - g.h).max(0.0);
        self.pulih();
        // sentuhan app yang terlindung di luar kawasan tatal dipotong
        for h in &mut self.hit[mula..] {
            if h.r.y >= cp.y + cp.h - 1.0 || h.dari.is_some() {
                let (a, b) = (h.r.y.max(g.y), (h.r.y + h.r.h).min(g.y + g.h));
                h.r.y = a; h.r.h = (b - a).max(0.0);
            }
        }
        // indeks huruf
        if self.s.tet.laci == 0 && self.q.is_empty() {
            let hs = self.huruf_ada();
            let lang = (g.h / hs.len().max(1) as f32).min(20.0);
            let r = R::b(self.lw - self.inset[2] - 25.0, g.cy() - lang * hs.len() as f32 / 2.0, 25.0, lang * hs.len() as f32);
            let y = self.y;
            let aktif = self.mode == Mod::Huruf;
            for (n, c) in hs.iter().enumerate() {
                let cy = r.y + (n as f32 + 0.5) * lang;
                let d = if aktif { had(1.0 - (cy - y).abs() / 60.0) } else { 0.0 };
                self.teks(t::HURUF + *c as u32, r.cx() - d * 26.0, cy, 30.0, 10.5 + d * 9.0, if d > 0.8 { w::UTAMA } else { w::TEKS2 }, TENGAH + TEBAL);
            }
            if hidup && hs.len() > 1 { self.sentuhan(r, Aksi::Huruf, 0, None); }
        }
        // carian
        self.kotak(c, c.h / 2.0, w::MUKA);
        self.glif(g::CARI, c.x + 26.0, c.cy(), 20.0, w::TEKS2);
        self.pulih();
        let m = R::b(c.x + 46.0, c.y + dy, c.w - 60.0, c.h);
        if hidup && self.menu.is_none() && p > 0.98 { self.arah(op::MEDAN, 0.0, m, 15.5, 1.0, w::TEKS, 0.0); self.sentuhan(c, Aksi::Medan, t::CARI, None); }
        else { self.teks(if self.q.is_empty() { t::CARI } else { t::Q }, m.x, m.cy(), m.w, 15.5, if self.q.is_empty() { w::TEKS2 } else { w::TEKS }, KIRI); }
        if hidup {
            let r = R::b(self.lw / 2.0 - 40.0, self.inset[1] - 2.0, 80.0, 14.0);
            self.kotak_a(R::b(r.cx() - 17.0, r.y + 5.0, 34.0, 4.0), 2.0, w::TEKS2, 0.5);
            self.sentuhan(r, Aksi::TutupLaci, t::TUTUP, None);
        }
        self.a = 1.0;
    }

    // ------------------------------------------------------------ folder
    fn lembar_folder(&mut self, t: &Tata) {
        let (isi, id, buka): (Vec<(Ruj, usize)>, u32, Option<u32>) = match self.buka {
            Buka::Folder(f) => match self.s.folder(f) {
                Some(x) => (self.isi_folder(x).into_iter().map(|(n, i)| (Ruj::Isi(f, n), i)).collect(), t::FOLDER + f, Some(f)),
                None => { self.buka = Buka::Tiada; self.fol.pasang(0.0); return; }
            },
            Buka::Kumpulan(k) => (self.kumpul[k as usize].iter().map(|&i| (Ruj::Laci(i), i)).collect(), t::KUMPULAN + k as u32, None),
            Buka::Tiada => return,
        };
        let p = self.fol.x;
        let hidup = self.fol.ke == 1.0;
        let penuh = R::b(0.0, 0.0, self.lw, self.lh);
        self.kotak_a(penuh, 0.0, w::TABIR, had(p) * 0.45);
        if hidup { self.sentuhan(penuh, Aksi::TutupFolder, t::TUTUP, None); }
        let s = (self.s.tet.saiz as f32).min(60.0);
        let (kol, had_b) = if t.lebar { (6, 2.0) } else { (4, 5.0) };
        let kol = isi.len().clamp(3, kol);
        let rh = s + 38.0;
        let bar = isi.len().div_ceil(kol).max(1) as f32;
        let lebar = ((s + 26.0) * kol as f32 + 28.0).min(self.lw - 32.0);
        let th = 58.0 + bar.min(had_b) * rh + if bar > had_b { rh * 0.4 } else { 6.0 };
        let th = th.min(self.lh - self.inset[1] - self.inset[3] - 24.0);
        let ke = R::b((self.lw - lebar) / 2.0, (self.lh - th) / 2.0, lebar, th);
        let a = self.asal_folder;
        let r = R::b(camp(a.x, ke.x, p), camp(a.y, ke.y, p), camp(a.w, ke.w, p).max(8.0), camp(a.h, ke.h, p).max(8.0));
        self.a = had(p * 5.0);
        self.kotak(r, camp(18.0, 30.0, had(p)), w::MUKA);
        self.potong(r, camp(18.0, 30.0, had(p)));
        self.a = had(p * 1.7 - 0.6);
        let sk = r.w / ke.w;
        self.ubah(0.0, 0.0, sk, 0.0);
        // koordinat dalam ruang panel penuh, dialih ke sudut panel semasa
        let o = R::b(r.x / sk, r.y / sk, ke.w, ke.h);
        self.teks(id, o.cx(), o.y + 32.0, ke.w - 90.0, 18.0, w::TEKS, TENGAH + TEBAL);
        if hidup { self.sentuhan(ke, Aksi::Kosong, id, None); }
        if let Some(f) = buka {
            self.glif(g::SUNTING, o.x + ke.w - 30.0, o.y + 32.0, 19.0, w::TEKS2);
            if hidup { self.sentuhan(R::b(ke.x + ke.w - 54.0, ke.y + 8.0, 48.0, 48.0), Aksi::NamaFolder(f), t::TUKAR_NAMA, None); }
        }
        let g = R::b(o.x, o.y + 58.0, ke.w, ke.h - 58.0);
        let gk = R::b(ke.x, ke.y + 58.0, ke.w, ke.h - 58.0);
        self.skrol_f.maks = (bar * rh + 8.0 - g.h).max(0.0);
        self.potong(g, 0.0);
        let sw = (ke.w - 28.0) / kol as f32;
        for (n, &(ruj, i)) in isi.iter().enumerate() {
            let (dx, dy) = (14.0 + (n % kol) as f32 * sw + (sw - s) / 2.0, 4.0 + (n / kol) as f32 * rh - self.skrol_f.x);
            if dy > g.h || dy + rh < 0.0 { continue; }
            let nyata = R::b(gk.x + dx, gk.y + dy, s, s);
            let q = self.tekan(Aksi::Lancar(i), &nyata);
            self.ikon(i, g.x + dx + s * (1.0 - q) / 2.0, g.y + dy + s * (1.0 - q) / 2.0, s * q);
            self.teks(t::APP + i as u32, g.x + dx + s / 2.0, g.y + dy + s + 14.0, sw - 6.0, 12.0, w::TEKS, TENGAH);
            if hidup && dy > -s / 2.0 && dy < g.h - s / 2.0 { self.sentuhan(nyata, Aksi::Lancar(i), t::APP + i as u32, Some(ruj)); }
        }
        self.pulih();
        self.pulih();
        self.pulih();
        self.a = 1.0;
    }

    // ------------------------------------------------------------ menu app
    fn lembar_menu(&mut self) {
        let Some(m) = &self.menu else { return };
        let (r, isi, app, folder) = (m.r, m.isi.clone(), m.app, m.folder);
        let p = self.menu_p.x;
        let hidup = self.menu_p.ke == 1.0;
        let penuh = R::b(0.0, 0.0, self.lw, self.lh);
        self.kotak_a(penuh, 0.0, w::TABIR, had(p) * 0.4);
        if hidup { self.sentuhan(penuh, Aksi::TutupMenu, t::TUTUP, None); }
        let q = 1.0 + 0.08 * p;
        let (x, y, s) = (r.cx() - r.w * q / 2.0, r.cy() - r.h * q / 2.0, r.w * q);
        if let Some(i) = app { self.ikon(i, x, y, s); }
        if let Some(f) = folder.and_then(|f| self.s.folder(f)).cloned() { if r.w < 90.0 { self.folder_kecil(&f, x, y, s); } }
        let (lebar, tinggi) = (224.0, 44.0 + isi.len() as f32 * 48.0 + 8.0);
        let [ki, at, ka, ba] = self.inset;
        let mx = (r.cx() - lebar / 2.0).clamp(ki + 12.0, (self.lw - ka - lebar - 12.0).max(ki + 12.0));
        let bawah = r.y + r.h + 14.0 + tinggi < self.lh - ba - 8.0;
        let my = if bawah { r.y + r.h + 14.0 } else { (r.y - 14.0 - tinggi).max(at + 6.0) };
        self.a = had(p * 1.4);
        self.ubah(r.cx(), if bawah { my } else { my + tinggi }, 0.8 + 0.2 * p, 0.0);
        self.kotak(R::b(mx, my, lebar, tinggi), 24.0, w::MUKA);
        let id = app.map(|i| t::APP + i as u32).or(folder.map(|f| t::FOLDER + f)).unwrap_or(0);
        self.teks(id, mx + 20.0, my + 26.0, lebar - 40.0, 13.0, w::TEKS2, KIRI + TEBAL);
        for (n, (gl, tk, a)) in isi.into_iter().enumerate() {
            let b = R::b(mx + 6.0, my + 44.0 + n as f32 * 48.0, lebar - 12.0, 48.0);
            if self.tekan(Aksi::Menu(a), &b) < 1.0 { let t = self.turun.x; self.kotak_a(b, 18.0, w::MUDA, t); }
            self.glif(gl, b.x + 25.0, b.cy(), 21.0, w::TEKS);
            self.teks(tk, b.x + 48.0, b.cy(), b.w - 60.0, 15.0, w::TEKS, KIRI);
            if hidup { self.sentuhan(b, Aksi::Menu(a), tk, None); }
        }
        self.pulih();
        self.a = 1.0;
    }

    fn lukis_seret(&mut self, t: &Tata) {
        let Some(s) = &self.seret else { return };
        let (x, y, p, item, buang, ada) = (s.x, s.y, s.ambil.x, s.item.clone(), s.sasar == Sasar::Buang, s.asal.is_some());
        if ada {
            let r = R::b(self.lw / 2.0 - 92.0, self.inset[1] + 12.0 - 60.0 * (1.0 - had(p)), 184.0, 46.0);
            self.kotak(r, 23.0, if buang { w::TUTUP } else { w::MUKA });
            self.glif(g::ALIH, r.x + 28.0, r.cy(), 20.0, if buang { w::PUTIH } else { w::TEKS });
            self.teks(t::ALIH, r.x + 48.0, r.cy(), r.w - 60.0, 14.0, if buang { w::PUTIH } else { w::TEKS }, KIRI + TEBAL);
        }
        let q = t.ikon * (1.0 + 0.16 * p) * if buang { 0.7 } else { 1.0 };
        self.a = 0.94;
        match &item { Item::App(k) => if let Some(i) = self.app(k) { self.ikon(i, x - q / 2.0, y - q / 2.0, q) }, Item::Folder(f) => self.folder_kecil(f, x - q / 2.0, y - q / 2.0, q) }
        self.a = 1.0;
    }

    // ------------------------------------------------------------ laras skrin utama
    #[allow(clippy::too_many_arguments)]
    fn pil(&mut self, r: R, id: u32, pilih: bool, a: Aksi, hidup: bool) {
        self.kotak(r, 16.0, if pilih { w::UTAMA } else { w::MUDA });
        self.teks(id, r.cx(), r.cy(), r.w - 10.0, 13.5, if pilih { w::ATAS_UTAMA } else { w::ATAS_MUDA }, TENGAH + TEBAL);
        if hidup { self.sentuhan(r, a, id, None); }
    }
    fn suis(&mut self, x: f32, y: f32, lebar: f32, id: u32, on: bool, a: Aksi, hidup: bool) {
        self.teks(id, x, y + 22.0, lebar - 70.0, 15.0, w::TEKS, KIRI);
        let r = R::b(x + lebar - 50.0, y + 8.0, 50.0, 28.0);
        self.kotak(r, 14.0, if on { w::UTAMA } else { w::MUDA });
        let d = if on { 20.0 } else { 14.0 };
        self.kotak(R::b(if on { r.x + r.w - 4.0 - d } else { r.x + 7.0 }, r.cy() - d / 2.0, d, d), d / 2.0, if on { w::ATAS_UTAMA } else { w::TEKS2 });
        if hidup { self.sentuhan(R::b(x, y, lebar, 44.0), a, id, None); }
    }

    fn lembar_laras(&mut self, t: &Tata) {
        const TINGGI: f32 = 350.0;
        let p = self.laras.x;
        let hidup = self.laras.ke == 1.0;
        let tet = self.s.tet.clone();
        let [_, at, ka, ba] = self.inset;
        let r = if t.lebar { let l = 340.0; R::b(self.lw - ka - (l + 12.0) * p, at + 8.0, l, self.lh - at - ba - 16.0) }
            else { let h = TINGGI + ba; R::b(0.0, self.lh - h * p, self.lw, h + 40.0) };
        let akhir = if t.lebar { self.lw - ka - 352.0 } else { self.lh - TINGGI - ba };
        let hidup = hidup && if t.lebar { (r.x - akhir).abs() < 60.0 } else { (r.y - akhir).abs() < 60.0 };
        self.kotak(r, 30.0, w::MUKA);
        if hidup { self.sentuhan(r, Aksi::Kosong, 0, None); }
        let (x, lebar) = (r.x + 20.0, r.w - 40.0);
        self.teks(t::LARAS, x, r.y + 32.0, lebar - 140.0, 17.0, w::TEKS, KIRI + TEBAL);
        let k = R::b(x + lebar - 128.0, r.y + 12.0, 40.0, 40.0);
        self.glif(g::PALET, k.cx(), k.cy(), 22.0, w::TEKS);
        if hidup { self.sentuhan(k, Aksi::Kertas, t::KERTAS, None); }
        let siap = R::b(x + lebar - 80.0, r.y + 13.0, 80.0, 38.0);
        self.pil(siap, t::SIAP, true, Aksi::Siap, hidup);
        let tw = lebar / 4.0;
        let ty = r.y + 62.0;
        for n in 0..4u8 {
            let b = R::b(x + n as f32 * tw, ty, tw, 40.0);
            self.teks(t::TAB + n as u32, b.cx(), b.cy(), tw - 4.0, 14.0, if self.tab == n { w::UTAMA } else { w::TEKS2 }, TENGAH + TEBAL);
            if self.tab == n { self.kotak(R::b(b.cx() - 14.0, b.y + 36.0, 28.0, 3.0), 1.5, w::UTAMA); }
            if hidup { self.sentuhan(b, Aksi::Tab(n), t::TAB + n as u32, None); }
        }
        let y = ty + 54.0;
        let pw = (lebar - 20.0) / 3.0;
        match self.tab {
            0 => for n in 0..3u8 {
                let b = R::b(x + n as f32 * (pw + 10.0), y, pw, 120.0);
                let on = tet.gaya == n;
                self.kotak(b, 20.0, if on { w::UTAMA } else { w::MUDA });
                self.lakaran(R::b(b.cx() - 26.0, b.y + 12.0, 52.0, 74.0), n, if on { w::ATAS_UTAMA } else { w::ATAS_MUDA });
                self.teks(t::GAYA + n as u32, b.cx(), b.y + 103.0, pw - 8.0, 13.0, if on { w::ATAS_UTAMA } else { w::ATAS_MUDA }, TENGAH + TEBAL);
                if hidup { self.sentuhan(b, Aksi::Gaya(n), t::GAYA + n as u32, None); }
            },
            1 => {
                self.teks(t::SAIZ, x, y + 14.0, 70.0, 14.0, w::TEKS, KIRI);
                let s = R::b(x + 66.0, y - 6.0, lebar - 66.0, 40.0);
                let q = (tet.saiz as f32 - 44.0) / 24.0;
                self.kotak(R::b(s.x + 12.0, s.cy() - 3.0, s.w - 24.0, 6.0), 3.0, w::MUDA);
                self.kotak(R::b(s.x + 12.0, s.cy() - 3.0, (s.w - 24.0) * q, 6.0), 3.0, w::UTAMA);
                self.kotak(R::b(s.x + 12.0 + (s.w - 24.0) * q - 11.0, s.cy() - 11.0, 22.0, 22.0), 11.0, w::UTAMA);
                if hidup { self.sentuhan(s, Aksi::Saiz, t::SAIZ, None); }
                self.teks(t::BENTUK, x, y + 64.0, 90.0, 14.0, w::TEKS, KIRI);
                for n in 0..3u8 {
                    let b = R::b(x + lebar - (3 - n) as f32 * 58.0 + 6.0, y + 41.0, 46.0, 46.0);
                    let on = tet.bentuk == n;
                    if on { self.kotak(b, 15.0, w::MUDA); }
                    self.kotak(b.dalam(9.0), [14.0, 9.0, 4.5][n as usize], if on { w::UTAMA } else { w::TEKS2 });
                    if hidup { self.sentuhan(b, Aksi::Bentuk(n), t::BENTUK, None); }
                }
                // landskap: helaian lebih rendah, jadi tiga baris bawah dirapatkan supaya semuanya muat
                let j = ((r.y + r.h - y - 54.0) / 178.0).clamp(0.8, 1.0);
                self.suis(x, y + 90.0 * j, lebar, t::NAMA, tet.nama, Aksi::Togol(0), hidup);
                self.suis(x, y + 134.0 * j, lebar, t::TEMA, tet.tema, Aksi::Togol(1), hidup);
                let b = R::b(x, y + 178.0 * j, lebar, 44.0);
                self.teks(t::PEK, x, b.cy(), lebar * 0.45, 15.0, w::TEKS, KIRI);
                self.teks(t::NAMA_PEK, x + lebar, b.cy(), lebar * 0.5, 15.0, w::UTAMA, KANAN + TEBAL);
                if hidup { self.sentuhan(b, Aksi::Pek, t::PEK, None); }
            }
            2 => {
                self.teks(t::SEBARIS, x, y + 10.0, lebar, 14.0, w::TEKS, KIRI);
                for n in 0..3u8 { self.pil(R::b(x + n as f32 * (pw + 10.0), y + 28.0, pw, 48.0), t::KOL + n as u32, tet.kol == 4 + n, Aksi::Kol(4 + n), hidup); }
                self.suis(x, y + 92.0, lebar, t::LATAR, tet.latar, Aksi::Togol(2), hidup);
            }
            _ => { let pw = (lebar - 10.0) / 2.0; for n in 0..2u8 { self.pil(R::b(x + n as f32 * (pw + 10.0), y, pw, 64.0), t::LACI + n as u32, tet.laci == n, Aksi::Laci(n), hidup); } }
        }
    }

    /// Gambaran kecil setiap susunan.
    fn lakaran(&mut self, r: R, n: u8, warna: f32) {
        let mut b = |x: f32, y: f32, l: f32, h: f32, j: f32, a: f32| self.kotak_a(R::b(r.x + x, r.y + y, l, h), j, warna, a);
        match n {
            0 => { b(2.0, 2.0, 30.0, 11.0, 3.0, 0.9); b(2.0, 19.0, 22.0, 20.0, 5.0, 0.55); b(28.0, 19.0, 22.0, 20.0, 5.0, 0.55); for i in 0..4 { b(2.0 + i as f32 * 13.0, 46.0, 8.0, 8.0, 3.0, 0.8); } }
            1 => { b(2.0, 2.0, 24.0, 5.0, 2.0, 0.9); for i in 0..8 { b(2.0 + (i % 4) as f32 * 13.0, 28.0 + (i / 4) as f32 * 13.0, 8.0, 8.0, 4.0, 0.8); } }
            _ => { for i in 0..4 { b(2.0 + (i % 2) as f32 * 26.0, 2.0 + (i / 2) as f32 * 20.0, 22.0, 16.0, 5.0, 0.55); } for i in 0..5 { b(1.0 + i as f32 * 10.5, 46.0, 7.0, 7.0, 2.5, 0.8); } }
        }
        b(0.0, 62.0, 52.0, 11.0, 4.0, 0.45);
    }
}
