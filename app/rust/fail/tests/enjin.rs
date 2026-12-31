use cusfail::enjin::*;
use cusfail::zipselari;
use std::fs;
use std::os::unix::fs::MetadataExt;
use std::path::{Path, PathBuf};
use std::sync::atomic::Ordering::*;
use std::sync::Arc;

struct Bilik(PathBuf);
impl Bilik {
    fn di(a: &str, n: &str) -> Self {
        let p = Path::new(a).join(format!("cusfail-{}-{n}", std::process::id()));
        let _ = fs::remove_dir_all(&p);
        fs::create_dir_all(&p).unwrap();
        Bilik(p)
    }
    fn baharu(n: &str) -> Self { Self::di(std::env::temp_dir().to_str().unwrap(), n) }
}
impl Drop for Bilik { fn drop(&mut self) { let _ = fs::remove_dir_all(&self.0); } }

fn data(n: usize, s: u8) -> Vec<u8> { let mut x = s as u32 | 1; (0..n).map(|_| { x ^= x << 13; x ^= x >> 17; x ^= x << 5; x as u8 }).collect() }

/// Pokok ujian: fail kecil, kosong, besar, nama pelik, folder bersarang dan kosong.
fn pokok(p: &Path) {
    fs::create_dir_all(p.join("a/b c/ü")).unwrap();
    fs::create_dir_all(p.join("kosong")).unwrap();
    for i in 0..60 { fs::write(p.join(format!("a/f{i}.txt")), data(i * 97, i as u8)).unwrap(); }
    fs::write(p.join("a/b c/ü/besar.bin"), data(9_000_001, 7)).unwrap();
    fs::write(p.join("a/b c/sifar"), b"").unwrap();
    fs::write(p.join(".sorok"), b"x").unwrap();
    let t = std::time::UNIX_EPOCH + std::time::Duration::from_secs(1_600_000_000);
    fs::File::options().write(true).open(p.join("a/f5.txt")).unwrap().set_modified(t).unwrap();
}

fn baca(p: &Path) -> Vec<(String, Option<Vec<u8>>)> {
    fn j(a: &Path, p: &Path, o: &mut Vec<(String, Option<Vec<u8>>)>) {
        for e in fs::read_dir(p).unwrap() {
            let q = e.unwrap().path();
            let n = q.strip_prefix(a).unwrap().to_string_lossy().into_owned();
            if q.is_dir() { o.push((n, None)); j(a, &q, o) } else { o.push((n, Some(fs::read(&q).unwrap()))) }
        }
    }
    let mut o = vec![];
    j(p, p, &mut o);
    o.sort();
    o
}

fn jalan(f: impl FnOnce(&Kerja) -> Result<(), Gagal>) -> Kerja { let k = Kerja::default(); k.jalan(f); k }
fn t(k: &Kerja) -> u8 { k.tahap.load(SeqCst) }

#[test]
fn salin_sama_bait_demi_bait() {
    let b = Bilik::baharu("salin");
    let (s, d) = (b.0.join("s"), b.0.join("d"));
    fs::create_dir(&d).unwrap();
    fs::write(d.join(".cusfail-1-0.part"), "sisa").unwrap();
    pokok(&s);
    let k = jalan(|k| salin(k, &[s.clone()], &d, Dasar::DuaDua, false));
    assert_eq!((t(&k), k.gagal.load(Relaxed)), (SIAP, 0));
    assert_eq!(baca(&s), baca(&d.join("s")));
    assert_eq!(fs::metadata(d.join("s/a/f5.txt")).unwrap().mtime(), 1_600_000_000);
    assert_eq!(k.bait.load(Relaxed), k.jumlah.load(Relaxed));
    assert!(!d.join(".cusfail-1-0.part").exists());
    // kali kedua: kedua-duanya disimpan
    jalan(|k| salin(k, &[s.clone()], &d, Dasar::DuaDua, false));
    assert_eq!(baca(&s), baca(&d.join("s (1)")));
    // ke folder sendiri dengan "ganti": tidak menimpa diri
    let k = jalan(|k| salin(k, &[s.join("a/f9.txt")], &s.join("a"), Dasar::Ganti, false));
    assert_eq!(t(&k), SIAP);
    assert_eq!(fs::read(s.join("a/f9 (1).txt")).unwrap(), fs::read(s.join("a/f9.txt")).unwrap());
}

#[test]
fn ke_dalam_diri_ditolak() {
    let b = Bilik::baharu("diri");
    pokok(&b.0.join("s"));
    let asal = baca(&b.0);
    for p in [false, true] {
        let k = jalan(|k| salin(k, &[b.0.join("s")], &b.0.join("s/a"), Dasar::Ganti, p));
        assert_eq!((t(&k), k.ralat.lock().unwrap().as_str()), (RALAT, "DALAM_DIRI"));
        assert_eq!(baca(&b.0), asal);
    }
}

#[test]
fn bertembung() {
    let b = Bilik::baharu("tembung");
    let (s, d) = (b.0.join("s"), b.0.join("d"));
    for pindah in [false, true] {
        for (dasar, sama, baru) in [(Dasar::Langkau, "lama", 0), (Dasar::Ganti, "baharu", 0), (Dasar::DuaDua, "lama", 1)] {
            let _ = fs::remove_dir_all(&s);
            let _ = fs::remove_dir_all(&d);
            fs::create_dir_all(s.join("x")).unwrap();
            fs::create_dir_all(d.join("x")).unwrap();
            fs::write(s.join("x/f"), "baharu").unwrap();
            fs::write(s.join("x/g"), "g").unwrap();
            fs::write(d.join("x/f"), "lama").unwrap();
            fs::write(d.join("x/h"), "h").unwrap();
            let k = jalan(|k| salin(k, &[s.join("x")], &d, dasar, pindah));
            assert_eq!((t(&k), k.gagal.load(Relaxed)), (SIAP, 0));
            assert_eq!(fs::read_to_string(d.join("x/f")).unwrap(), sama, "{dasar:?} {pindah}");
            assert_eq!(fs::read_to_string(d.join("x/h")).unwrap(), "h");
            assert_eq!(d.join("x (1)/f").exists(), baru == 1);
            assert_eq!(fs::read_to_string(if baru == 1 { d.join("x (1)/g") } else { d.join("x/g") }).unwrap(), "g");
            assert_eq!(k.kekal.load(Relaxed) > 0, pindah || dasar == Dasar::Ganti);
            // yang dilangkau kekal di tempat asal
            assert_eq!(s.join("x/f").exists(), !pindah || dasar == Dasar::Langkau);
        }
    }
}

fn dua_storan(n: &str) -> Option<(Bilik, Bilik)> {
    let (a, b) = (Bilik::baharu(n), Bilik::di("/dev/shm", n));
    (fs::metadata(&a.0).unwrap().dev() != fs::metadata(&b.0).unwrap().dev()).then_some((a, b))
}

#[test]
fn pindah_antara_storan() {
    let Some((a, b)) = dua_storan("storan") else { return };
    pokok(&a.0.join("s"));
    std::os::unix::fs::symlink("a/f1.txt", a.0.join("s/pautan")).unwrap();
    let asal = baca(&a.0.join("s"));
    let k = jalan(|k| salin(k, &[a.0.join("s")], &b.0, Dasar::DuaDua, true));
    assert_eq!((t(&k), k.gagal.load(Relaxed)), (SIAP, 0));
    assert_eq!(baca(&b.0.join("s")), asal);
    assert!(!a.0.join("s").exists());
    assert!(fs::symlink_metadata(b.0.join("s/pautan")).unwrap().is_symlink());
}

#[test]
fn batal_tidak_meninggalkan_apa_apa() {
    let Some((a, b)) = dua_storan("batal") else { return };
    pokok(&a.0.join("s"));
    for i in 0..6 { fs::write(a.0.join(format!("s/g{i}")), data(20_000_000, i)).unwrap(); }
    fs::create_dir_all(b.0.join("s")).unwrap();
    fs::write(b.0.join("s/lama"), "lama").unwrap();
    let asal = baca(&a.0);
    for pindah in [false, true] {
        let k = Arc::new(Kerja::default());
        let (q, s, d) = (k.clone(), a.0.join("s"), b.0.clone());
        let h = std::thread::spawn(move || q.jalan(|k| salin(k, &[s], &d, Dasar::Ganti, pindah)));
        while k.bait.load(Relaxed) < 30_000_000 { std::thread::yield_now(); }
        k.jeda.store(true, SeqCst);
        std::thread::sleep(std::time::Duration::from_millis(200));
        let x = k.bait.load(SeqCst);
        std::thread::sleep(std::time::Duration::from_millis(200));
        assert_eq!(x, k.bait.load(SeqCst), "jeda");
        k.batal.store(true, SeqCst);
        h.join().unwrap();
        assert_eq!(t(&k), BATAL);
        assert_eq!(baca(&a.0), asal);
        assert_eq!(baca(&b.0), vec![("s".into(), None), ("s/lama".into(), Some(b"lama".to_vec()))]);
    }
}

#[test]
fn padam_tidak_ikut_pautan() {
    let b = Bilik::baharu("padam");
    pokok(&b.0.join("s"));
    fs::create_dir(b.0.join("luar")).unwrap();
    fs::write(b.0.join("luar/penting"), "1").unwrap();
    std::os::unix::fs::symlink(b.0.join("luar"), b.0.join("s/ke_luar")).unwrap();
    let k = jalan(|k| padam(k, &[b.0.join("s")]));
    assert_eq!((t(&k), k.gagal.load(Relaxed)), (SIAP, 0));
    assert!(!b.0.join("s").exists() && b.0.join("luar/penting").exists());
}

#[test]
fn zip_pergi_balik() {
    let b = Bilik::baharu("zip");
    pokok(&b.0.join("s"));
    let z = b.0.join("s.zip");
    let k = jalan(|k| zip(k, &[b.0.join("s")], &z));
    assert_eq!((t(&k), k.gagal.load(Relaxed)), (SIAP, 0));
    let k = jalan(|k| unzip(k, &z, &b.0.join("s keluar")));
    assert_eq!((t(&k), k.gagal.load(Relaxed)), (SIAP, 0), "{}", k.ralat.lock().unwrap());
    assert_eq!(baca(&b.0.join("s keluar/s")), baca(&b.0.join("s")));
    // rosak di tengah: tiada folder separuh siap
    let mut v = fs::read(&z).unwrap();
    let n = v.len();
    for x in &mut v[n / 2..n / 2 + 4000] { *x ^= 0x5a; }
    fs::write(b.0.join("rosak.zip"), v).unwrap();
    let k = jalan(|k| unzip(k, &b.0.join("rosak.zip"), &b.0.join("rosak")));
    assert_eq!(t(&k), RALAT);
    assert!(!b.0.join("rosak").exists());
}

#[test]
fn zip_slip_ditolak() {
    use std::io::Write;
    let b = Bilik::baharu("slip");
    let mut w = zip::ZipWriter::new(fs::File::create(b.0.join("j.zip")).unwrap());
    for n in ["../jahat", "/jahat2", "a/../../jahat3", "baik/f"] {
        w.start_file(n, zip::write::SimpleFileOptions::default()).unwrap();
        w.write_all(b"x").unwrap();
    }
    w.finish().unwrap();
    fs::create_dir(b.0.join("k")).unwrap();
    jalan(|k| unzip(k, &b.0.join("j.zip"), &b.0.join("k/o")));
    let mut n: Vec<_> = baca(&b.0).into_iter().map(|x| x.0).filter(|n| n != "j.zip").collect();
    n.retain(|x| !x.starts_with("k"));
    assert!(n.is_empty(), "{n:?}");
    assert!(b.0.join("k/o/baik/f").exists());
}

#[test]
fn senarai_dan_cari() {
    let b = Bilik::baharu("cari");
    for n in ["foto10.jpg", "foto2.jpg", "Foto1.jpg", ".x"] { fs::write(b.0.join(n), n).unwrap(); }
    fs::create_dir(b.0.join("zz")).unwrap();
    fs::write(b.0.join("zz/Resit Disember.pdf"), "abc").unwrap();
    let nama = |v: &[u8]| { let (mut i, mut o) = (0, vec![]); while i < v.len() { let n = u16::from_be_bytes([v[i + 17], v[i + 18]]) as usize; o.push(String::from_utf8_lossy(&v[i + 19..i + 19 + n]).into_owned()); i += 19 + n; } o };
    assert_eq!(nama(&isi(&b.0, false, 0).unwrap()), ["zz", "Foto1.jpg", "foto2.jpg", "foto10.jpg"]);
    assert_eq!(isi(&b.0, true, 1).map(|v| nama(&v).len()).unwrap(), 5);
    let k = jalan(|k| cari(k, &[b.0.clone()], "DISEMBER res", false, 100));
    assert_eq!(nama(&k.hasil.lock().unwrap()), [b.0.join("zz/Resit Disember.pdf").to_str().unwrap()]);
    assert_eq!(ukur(&b.0, 1000), (5, 5, 10 + 9 + 9 + 2 + 3));
}

/// Perlu root (mount tmpfs); dilangkau jika tidak dibenarkan.
#[test]
fn storan_penuh() {
    let b = Bilik::baharu("penuh");
    let m = b.0.join("m");
    fs::create_dir(&m).unwrap();
    if !std::process::Command::new("mount").args(["-t", "tmpfs", "-o", "size=8m", "x"]).arg(&m).status().is_ok_and(|s| s.success()) { eprintln!("dilangkau"); return; }
    let s = b.0.join("s");
    fs::create_dir(&s).unwrap();
    for i in 0..5 { fs::write(s.join(format!("{i}")), data(3_000_000, i)).unwrap(); }
    let asal = baca(&s);
    let k = jalan(|k| salin(k, &[s.clone()], &m, Dasar::DuaDua, true));
    // zip menulis tanpa tahu saiz akhir: habis di tengah jalan
    let z = jalan(|k| zip(k, &[s.clone()], &m.join("z.zip")));
    let isi = baca(&m);
    let _ = std::process::Command::new("umount").arg(&m).status();
    assert_eq!((t(&k), t(&z)), (PENUH, PENUH));
    assert_eq!(baca(&s), asal);
    assert!(isi.is_empty(), "{:?}", isi.iter().map(|x| &x.0).collect::<Vec<_>>());
}

/// Zip dari enjin selari dibaca semula oleh pembaca bebas (`unzip -t` jika ada) dan oleh enjin sendiri.
#[test]
fn zip_selari_banyak_blok() {
    let b = Bilik::baharu("zips");
    let s = b.0.join("s");
    pokok(&s);
    let teks: Vec<u8> = (0..700_000u32).flat_map(|i| format!("baris {i} \u{fc}\n").into_bytes()).collect();
    fs::write(s.join("catatan.txt"), &teks).unwrap();                         // banyak blok, boleh dimampat
    fs::write(s.join("tepat.txt"), &teks[..zipselari::BLOK * 2]).unwrap();     // tepat pada sempadan blok
    fs::write(s.join("satu.txt"), &teks[..zipselari::BLOK]).unwrap();
    fs::write(s.join("rawak.dat"), data(3 * zipselari::BLOK + 5, 9)).unwrap();  // tidak boleh dimampat: disimpan
    let z = b.0.join("k.zip");
    let k = jalan(|k| zip(k, &[s.clone()], &z));
    assert_eq!((t(&k), k.gagal.load(Relaxed)), (SIAP, 0));
    assert_eq!(k.bait.load(Relaxed), k.jumlah.load(Relaxed));
    if let Ok(o) = std::process::Command::new("unzip").arg("-tq").arg(&z).output() { assert!(o.status.success(), "{}", String::from_utf8_lossy(&o.stdout)); }
    assert!(fs::metadata(&z).unwrap().len() < 16 << 20);   // 12 MB rawak kekal, 13 MB teks mengecut
    let k = jalan(|k| unzip(k, &z, &b.0.join("k")));
    assert_eq!((t(&k), k.gagal.load(Relaxed)), (SIAP, 0));
    assert_eq!(baca(&s), baca(&b.0.join("k/s")));
}

/// Entri melepasi kedudukan 4 GB (fail jarang: tiada cakera sebenar dipakai) mesti memakai zip64.
#[test]
fn zip64_selepas_4gb() {
    let b = Bilik::baharu("zip64");
    let (z, s) = (b.0.join("z.zip"), b.0.join("a.txt"));
    let isi = b"isi zip64 ".repeat(200_000);
    fs::write(&s, &isi).unwrap();
    let f = fs::OpenOptions::new().read(true).write(true).create(true).truncate(true).open(&z).unwrap();
    let m = |saiz| zipselari::Masuk { nama: format!("a{saiz}.txt"), saiz, mod_: 0o100644, masa: (0, 0x21), padat: true };
    // saiz jangkaan 4 GB: kepala zip64 walaupun fail sebenar kecil
    let k = jalan(|k| zipselari::tulis(k, &f, 5 << 30, vec![m(isi.len() as u64), m(1 << 32)], 3, &|_| fs::File::open(&s).ok()));
    assert_eq!(t(&k), SIAP);
    let mut a = ::zip::ZipArchive::new(zipselari::Baca::baharu(f).unwrap()).unwrap();
    assert_eq!(a.len(), 2);
    for i in 0..2 { let mut v = vec![]; std::io::Read::read_to_end(&mut a.by_index(i).unwrap(), &mut v).unwrap(); assert_eq!(v, isi); }
}
