//! Ukur masa laluan berat (gambar sintetik, tiga ulangan, masa terpantas) dan cap hasilnya, supaya dua versi kod boleh
//! dibandingkan: `cargo run --release -p cusrom-core --example ukur <subjek.bin> [nama]`.
use cusrom_core::{cutout, edit, face, filters::Builder, grade::Grade, hdr::Hdr, night::Night, stack::Plane, subject};
use std::time::Instant;

fn cap<T: Copy + Into<i64>>(v: &[T]) -> u64 {
    v.iter().fold(0xcbf29ce484222325u64, |h, &x| (h ^ x.into() as u64).wrapping_mul(0x100000001b3))
}

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let model = std::fs::read(&a[1]).expect("model");
    let pilih = a.get(2).cloned().unwrap_or_default();
    let ukur = |nama: &str, f: &mut dyn FnMut() -> (f64, u64)| {
        if !nama.contains(&pilih) { return; }
        let r: Vec<_> = (0..3).map(|_| f()).collect();
        let t = r.iter().map(|x| x.0).fold(f64::MAX, f64::min);
        println!("UKUR {nama}|{t:.1}|{:016x}", r[0].1);
    };
    fn masa<T>(f: impl FnOnce() -> T) -> (f64, T) { let t = Instant::now(); let r = f(); (t.elapsed().as_secs_f64() * 1e3, r) }

    // orang di hadapan latar berjalur, dengan hingar
    let gambar = |w: usize, h: usize| -> Vec<u8> {
        let mut s = 7u32;
        (0..w * h).flat_map(|i| {
            s = s.wrapping_mul(1664525).wrapping_add(1013904223);
            let (x, y) = ((i % w) as f32 / w as f32 - 0.5, (i / w) as f32 / h as f32);
            let n = (s >> 28) as f32 - 8.0;
            let muka = x * x * 9.0 + (y - 0.35) * (y - 0.35) * 14.0 < 0.18;
            let badan = y > 0.55 && x.abs() < 0.32;
            let c = if muka { [226.0, 178.0, 150.0] } else if badan { [180.0, 50.0, 46.0] } else { [70.0 + 90.0 * y, 120.0 + 60.0 * (x * 25.0).sin(), 200.0 - 80.0 * y] };
            [(c[0] + n) as u8, (c[1] + n) as u8, (c[2] + n) as u8, 255]
        }).collect()
    };
    let (w, h) = (1080, 1440);
    let px = gambar(w, h);
    let net = subject::Net::parse(&model).expect("model rosak");
    let mut m = vec![];
    ukur("subjek: baca model", &mut || { let (t, n) = masa(|| subject::Net::parse(&model)); (t, n.is_some() as u64) });
    ukur("subjek: kesan 1080x1440", &mut || { let (t, r) = masa(|| subject::detect(&net, &px, w, h, w * 4).unwrap()); let c = cap(&r); m = r; (t, c) });
    if let (Ok(p), false) = (std::env::var("UKUR_TOPENG"), m.is_empty()) { std::fs::write(p, &m).unwrap(); }
    if m.is_empty() { m = (0..w * h).map(|i| if (i / w) > h / 2 { 255 } else { 0 }).collect(); }
    ukur("subjek: kemas tepi 1080x1440", &mut || { let mut k = m.clone(); let (t, _) = masa(|| subject::refine(&px, w * 4, &mut k, w, h, 8)); (t, cap(&k)) });
    // apa yang ditunggu oleh pengguna: cari objek (dua laluan), warna tepi, potong, isi latar
    ukur("potong: cari 1080x1440", &mut || { let (t, r) = masa(|| cutout::find(&net, &px, w, h, w * 4).unwrap()); let c = cap(&r); (t, c) });
    ukur("potong: warna tepi 1080x1440", &mut || {
        let (t, r) = masa(|| cutout::tone(&px, w * 4, &m, w, h).unwrap());
        let mut o = px.clone();
        cutout::cut(&mut o, w * 4, w, h, &m, &r);
        (t, cap(&o))
    });
    if let Some(r) = cutout::tone(&px, w * 4, &m, w, h) {
        ukur("potong: potong 1080x1440", &mut || { let mut o = px.clone(); let (t, _) = masa(|| cutout::cut(&mut o, w * 4, w, h, &m, &r)); (t, cap(&o)) });
    }
    ukur("potong: isi latar 1080x1440", &mut || { let mut o = vec![0; px.len()]; let (t, _) = masa(|| assert!(cutout::fill(&px, w * 4, &m, w, h, &mut o, w * 4))); (t, cap(&o)) });
    ukur("potong: sambung atas 1080x1440", &mut || { let mut o = vec![0; w * 4 * 400]; let (t, _) = masa(|| assert!(cutout::above(&px, w * 4, &m, w, h, &mut o, w * 4, 400))); (t, cap(&o)) });
    let (w, h) = (4000, 3000);
    let px = gambar(w, h);
    let par = |v: &[(usize, f32)]| { let mut p = [0f32; 14]; v.iter().for_each(|x| p[x.0] = x.1); edit::Params::new(&p).unwrap() };
    let (semua, ringkas) = (par(&[(0, 0.2), (1, 0.3), (2, -0.4), (3, 0.4), (4, 0.1), (6, 0.2), (7, 0.3), (8, 0.4), (10, 0.2), (11, 4.0), (12, 0.8)]), par(&[(0, 0.2), (1, 0.3), (6, 0.2)]));
    for (n, p) in [("galeri: semua pelarasan 12 MP", &semua), ("galeri: cahaya + kontras 12 MP", &ringkas)] {
        ukur(n, &mut || { let mut o = px.clone(); let (t, _) = masa(|| edit::apply(p, &mut o, w * 4, w, h)); (t, cap(&o)) });
    }
    let argb: Vec<i32> = px.chunks_exact(4).map(|p| i32::from_be_bytes([255, p[0], p[1], p[2]])).collect();
    let lut: Vec<u8> = (0..33 * 33 * 33).flat_map(|i| [i % 33, i / 33 % 33, i / 1089].map(|v| (((v as f32 / 32.0).powf(0.9)) * 255.0) as u8)).collect();
    let small: Vec<i32> = (0..375 * 500).map(|i| argb[(i / 500 * w + i % 500) * 8]).collect();
    ukur("kamera: gaya warna 12 MP", &mut || {
        let mut o = argb.clone();
        let (t, _) = masa(|| Grade::new(w, Some(&lut), 0.9, 0.4, Some((&small, 500, 375, 0.6))).unwrap().rows(0, &mut o));
        (t, cap(&o))
    });
    let y: Vec<u8> = px.chunks_exact(4).map(|p| ((p[0] as u32 * 77 + p[1] as u32 * 150 + p[2] as u32 * 29) >> 8) as u8).collect();
    let uv: Vec<u8> = (0..w * h / 2).map(|i| 128 + (i / 2 % w / 64 % 17) as u8 + (i % 2) as u8).collect();
    let satah = || (Plane { data: &y, rs: w, ps: 1 }, Plane { data: &uv, rs: w, ps: 2 }, Plane { data: &uv[1..], rs: w, ps: 2 });
    let mut out = vec![0i32; w * h];
    ukur("kamera: malam 6 bingkai 12 MP", &mut || {
        let (t, _) = masa(|| {
            let mut n = Night::new(w, h).unwrap();
            for _ in 0..6 { let (y, u, v) = satah(); assert!(n.add(y, u, v)); }
            assert!(n.finish(0.6) && n.render(0, &mut out));
        });
        (t, cap(&out))
    });
    let rgba: Vec<i32> = px.chunks_exact(4).map(|p| i32::from_le_bytes([p[0], p[1], p[2], 255])).collect();
    ukur("kamera: HDR 4 bingkai 12 MP", &mut || {
        let (t, _) = masa(|| {
            let mut n = Hdr::new(w, h).unwrap();
            for _ in 0..4 { assert!(n.frame(&rgba, w) && n.add()); }
            assert!(n.finish(1.0) && n.render_frame(&mut out, w));
        });
        (t, cap(&out))
    });
    // peringkat: di mana masa dihabiskan (bingkai kedua dan seterusnya melalui penjajaran)
    let mut t = [[f64::MAX; 5]; 2];
    if "peringkat".contains(&pilih) {
        for _ in 0..3 {
            let mut n = Hdr::new(w, h).unwrap();
            let (a, _) = masa(|| n.frame(&rgba, w)); n.add(); n.frame(&rgba, w);
            let (b, _) = masa(|| n.add()); let (c, _) = masa(|| n.finish(1.0)); let (d, _) = masa(|| n.render_frame(&mut out, w));
            let mut k = Night::new(w, h).unwrap();
            let (e, _) = masa(|| { let (y, u, v) = satah(); k.add(y, u, v) });
            let (f, _) = masa(|| { let (y, u, v) = satah(); k.add(y, u, v) });
            let (g, _) = masa(|| k.finish(0.6)); let (i, _) = masa(|| k.render(0, &mut out));
            for (o, v) in t.iter_mut().flatten().zip([a, b, c, d, 0.0, e, f, g, i, 0.0]) { *o = o.min(v); }
        }
        for (n, v) in ["HDR isi", "HDR gabung", "HDR siap", "HDR lukis", "", "malam bingkai 1", "malam gabung", "malam siap", "malam lukis", ""].iter().zip(t.iter().flatten()) {
            if !n.is_empty() { println!("UKUR peringkat: {n}|{v:.1}|0"); }
        }
    }
    let mut kecil = vec![0i32; 480 * 640];
    ukur("muka: ciri", &mut || {
        let (t, f) = masa(|| {
            assert!(face::upright(&y, w, 4, 640, 480, 90, &mut kecil));
            face::features(&kecil, 480, 640, 120.0, 140.0, 240.0).unwrap()
        });
        (t, f.iter().fold(0, |h, v| h * 31 ^ v.to_bits() as u64))
    });
    let senarai: String = (0..60000).map(|i| match i % 4 { 0 => format!("||iklan{i}.example.com^\n"), 1 => format!("/banner{i}/*$image\n"), 2 => format!("example{i}.com##.iklan{i}\n"), _ => format!("||cdn{i}.net^$third-party\n") }).collect();
    let bina = || { let mut b = Builder::default(); b.add_bytes(senarai.as_bytes()); b.build() };
    ukur("browser: bina 60 ribu peraturan", &mut || { let (t, f) = masa(bina); (t, f.host_count() as u64) });
    let f = bina();
    let simpan = f.save(1);
    ukur("browser: buka peraturan tersimpan", &mut || { let (t, f) = masa(|| cusrom_core::filters::Filters::restore(&simpan, 1).unwrap()); (t, f.host_count() as u64) });
    ukur("browser: 100 ribu permintaan", &mut || {
        let u: Vec<_> = (0..1000).map(|i| (format!("https://a{i}.situs{}.com/aset/gambar{i}/fail.png?id={i}", i % 37), format!("a{i}.situs{}.com", i % 37))).collect();
        let (t, n) = masa(|| (0..100).map(|_| u.iter().map(|(u, h)| f.decide(u, h, Some("berita.example.org")) as i64).sum::<i64>()).sum::<i64>());
        (t, n as u64)
    });
}
