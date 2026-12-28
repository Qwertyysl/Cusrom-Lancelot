//! Ukur enjin fail terhadap `cp` pada storan yang sama: `ukur <folder sementara kosong>`.
use cusfail::enjin::{salin, Dasar, Kerja};
use std::{fs, io::{Read, Write}, os::fd::AsRawFd, path::{Path, PathBuf}, process::Command, time::Instant};

fn main() {
    let akar = PathBuf::from(std::env::args().nth(1).expect("folder"));
    if let Some(f) = std::env::args().nth(2) { return ragam(&akar, Path::new(&f)); }
    fs::create_dir_all(&akar).unwrap();
    let akar = fs::canonicalize(akar).unwrap();
    let (besar, banyak) = (akar.join("besar"), akar.join("banyak"));
    fs::create_dir_all(&besar).unwrap();
    fs::create_dir_all(&banyak).unwrap();
    let isi: Vec<u8> = (0..8 << 20).map(|i: u32| (i.wrapping_mul(2654435761) >> 24) as u8).collect();
    fs::write(besar.join("filem.bin"), isi.repeat(32)).unwrap();
    for i in 0..3000usize { fs::write(banyak.join(format!("f{i}.jpg")), &isi[i * 7..][..20_000 + i * 13]).unwrap(); }
    let kosong = |p: &Path| { let _ = fs::remove_dir_all(p); fs::create_dir(p).unwrap(); let _ = Command::new("sync").status(); };
    let tuju = akar.join("tuju");
    for (n, s) in [("256 MB satu fail", &besar), ("3000 fail kecil", &banyak)] {
        let (mut a, mut b) = (f64::MAX, f64::MAX);
        for _ in 0..3 {
            kosong(&tuju);
            let t = Instant::now();
            assert!(Command::new("cp").arg("-r").arg(s).arg(&tuju).status().unwrap().success());
            a = a.min(t.elapsed().as_secs_f64() * 1e3);
            kosong(&tuju);
            let t = Instant::now();
            assert!(salin(&Kerja::default(), &[s.clone()], &tuju, Dasar::DuaDua, false).is_ok());
            b = b.min(t.elapsed().as_secs_f64() * 1e3);
        }
        println!("UKUR fail: {n}, cp|{a:.1}|-\nUKUR fail: {n}, enjin|{b:.1}|-");
    }
}

/// Masa setiap cara menyalin `f` ke `akar`, dan masa menukar nama fail siap (untuk storan FUSE Android).
fn ragam(akar: &Path, f: &Path) {
    // satu cara sahaja (cache dikosongkan oleh pemanggil sebelum setiap satu)
    let pilih = std::env::args().nth(3);
    if pilih.as_deref() == Some("enjin") {
        let t = Instant::now();
        assert!(salin(&Kerja::default(), &[f.into()], akar, Dasar::DuaDua, false).is_ok());
        return println!("RAGAM enjin: {:.1?}", t.elapsed());
    }
    let cara = |nama: &str, salin: &dyn Fn(&fs::File, &fs::File)| {
        if pilih.as_deref().is_some_and(|p| p != nama) { return; }
        let (t, s, z) = (Instant::now(), akar.join(".ragam.part"), akar.join("ragam.bin"));
        let a = fs::File::open(f).unwrap();
        let b = fs::OpenOptions::new().write(true).read(true).create_new(true).open(&s).unwrap();
        let buka = t.elapsed();
        salin(&a, &b);
        let isi = t.elapsed();
        drop((a, b));
        let tutup = t.elapsed();
        fs::rename(&s, &z).unwrap();
        println!("RAGAM {nama}: buka {buka:.1?} isi {isi:.1?} tutup {tutup:.1?} siap {:.1?}", t.elapsed());
        fs::remove_file(&z).unwrap();
        std::thread::sleep(std::time::Duration::from_secs(1));
    };
    let nasihat = |a: &fs::File, n| {
        // SAFETY: panggilan nasihat pada fd yang hidup.
        unsafe { libc::posix_fadvise(a.as_raw_fd(), 0, 0, n) };
    };
    let salur = |a: &fs::File, b: &fs::File| loop {
        // SAFETY: kedua-dua fd hidup; offset null = kedudukan fail.
        if unsafe { libc::sendfile(b.as_raw_fd(), a.as_raw_fd(), std::ptr::null_mut(), 8usize << 20) } <= 0 { break; }
    };
    cara("tanpa nasihat", &|a, b| salur(a, b));
    cara("berturutan", &|a, b| { nasihat(a, libc::POSIX_FADV_SEQUENTIAL); salur(a, b); });
    cara("akan perlu", &|a, b| { nasihat(a, libc::POSIX_FADV_WILLNEED); salur(a, b); });
    if pilih.is_some() { return; }
    for _ in 0..2 {
        cara("copy_file_range", &|a, b| loop {
            // SAFETY: kedua-dua fd hidup; offset null = kedudukan fail.
            let r = unsafe { libc::syscall(libc::SYS_copy_file_range, a.as_raw_fd(), std::ptr::null_mut::<libc::loff_t>(), b.as_raw_fd(), std::ptr::null_mut::<libc::loff_t>(), 8usize << 20, 0 as libc::c_uint) };
            if r < 0 { println!("RAGAM copy_file_range: {}", std::io::Error::last_os_error()); }
            if r <= 0 { break; }
        });
        cara("sendfile", &|a, b| loop {
            // SAFETY: seperti di atas.
            let r = unsafe { libc::sendfile(b.as_raw_fd(), a.as_raw_fd(), std::ptr::null_mut(), 8usize << 20) };
            if r < 0 { println!("RAGAM sendfile: {}", std::io::Error::last_os_error()); }
            if r <= 0 { break; }
        });
        for n in [64usize << 10, 256 << 10, 1 << 20] {
            cara(&format!("baca/tulis {} KB", n >> 10), &|mut a, mut b| {
                let mut p = vec![0u8; n];
                loop { let r = a.read(&mut p).unwrap(); if r == 0 { break; } b.write_all(&p[..r]).unwrap(); }
            });
        }
    }
    let k = Kerja::default();
    let t = Instant::now();
    assert!(salin(&k, &[f.into()], akar, Dasar::DuaDua, false).is_ok());
    println!("RAGAM enjin penuh: {:.1?}", t.elapsed());
}
