//! Ukur enjin fail terhadap `cp` pada storan yang sama: `ukur <folder sementara kosong>`.
use cusfail::enjin::{salin, Dasar, Kerja};
use std::{fs, path::{Path, PathBuf}, process::Command, time::Instant};

fn main() {
    let akar = PathBuf::from(std::env::args().nth(1).expect("folder"));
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
