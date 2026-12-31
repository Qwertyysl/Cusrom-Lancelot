//! Operasi fail. Peraturan yang dijaga:
//! - fail baharu ditulis dengan nama sementara dan dinamakan semula hanya bila lengkap;
//! - pindah antara storan memadam asal hanya selepas salinan di-fsync dan saiznya disahkan;
//! - batal membuang semua yang dicipta kerja itu dan tidak menyentuh asal;
//! - pautan simbolik tidak pernah diikuti semasa memadam.
use std::collections::HashSet;
use std::ffi::CString;
use std::fs::{self, File, OpenOptions};
use crate::zipselari;
use std::io::{self, Read, Write};
use std::os::fd::AsRawFd;
use std::os::unix::ffi::{OsStrExt, OsStringExt};
use std::os::unix::fs::{MetadataExt, OpenOptionsExt};
use std::path::{Component, Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, AtomicU8, AtomicUsize, Ordering::*};
use std::sync::Mutex;
use std::time::Duration;

/// Fail lebih kecil daripada ini disalin serentak oleh beberapa thread.
const KECIL: u64 = 1 << 20;
const PEKERJA: usize = 4;
const POTONG: usize = 4 << 20;
/// Pindah fail sebesar ini menulis ke storan sambil menyalin, bukan sekali gus di hujung.
const SIRAM: u64 = 64 << 20;

/// Teras untuk kerja mampat: tinggalkan sekurang-kurangnya dua untuk sistem.
fn teras() -> usize { std::thread::available_parallelism().map_or(4, |n| n.get()).saturating_sub(2).clamp(2, 6) }

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Dasar { DuaDua, Ganti, Langkau }

#[derive(Debug)]
pub enum Gagal { Batal, Penuh, Lain(String) }

impl From<io::Error> for Gagal {
    fn from(e: io::Error) -> Self {
        match e.raw_os_error() { Some(libc::ENOSPC) | Some(libc::EDQUOT) => Gagal::Penuh, _ => Gagal::Lain(e.to_string()) }
    }
}

pub type Res<T> = Result<T, Gagal>;

pub const IMBAS: u8 = 0;
pub const JALAN: u8 = 1;
/// Pindah: fail kecil disahkan sampai ke storan, kemudian asal dipadam (tidak boleh dibatalkan lagi).
pub const KEMAS: u8 = 2;
pub const SIAP: u8 = 3;
pub const BATAL: u8 = 4;
pub const PENUH: u8 = 5;
pub const RALAT: u8 = 6;

#[derive(Default)]
pub struct Kerja {
    pub batal: AtomicBool,
    pub jeda: AtomicBool,
    pub tahap: AtomicU8,
    pub bait: AtomicU64,
    pub jumlah: AtomicU64,
    pub fail: AtomicU64,
    pub jumlah_fail: AtomicU64,
    pub gagal: AtomicU64,
    pub langkau: AtomicU64,
    pub kini: Mutex<String>,
    pub ralat: Mutex<String>,
    /// Laluan hasil (dipisah NUL) untuk imbasan media, atau rekod carian.
    pub hasil: Mutex<Vec<u8>>,
    pub temui: AtomicU64,
    /// Perubahan yang tidak boleh diundur (rename, ganti, padam): "batal" tidak bermaksud "tiada yang berubah".
    pub kekal: AtomicU64,
    /// Cara bait disalin: 1 = dalam kernel, 2 = baca/tulis (untuk log).
    pub cara: AtomicU8,
    cipta: Mutex<Vec<(PathBuf, bool)>>,
}

impl Kerja {
    pub(crate) fn semak(&self) -> Res<()> {
        while self.jeda.load(Relaxed) && !self.batal.load(Relaxed) { std::thread::sleep(Duration::from_millis(60)); }
        if self.batal.load(Relaxed) { Err(Gagal::Batal) } else { Ok(()) }
    }
    fn catat(&self, p: &Path, e: &dyn std::fmt::Display) {
        self.gagal.fetch_add(1, Relaxed);
        let mut r = self.ralat.lock().unwrap();
        if r.is_empty() { *r = format!("{}: {e}", nama(p)); }
    }
    fn sebut(&self, p: &Path) { *self.kini.lock().unwrap() = nama(p); }
    fn dicipta(&self, p: &Path, dir: bool) { self.cipta.lock().unwrap().push((p.to_path_buf(), dir)); }
    fn hasilkan(&self, p: &Path) {
        let mut h = self.hasil.lock().unwrap();
        h.extend_from_slice(p.as_os_str().as_bytes());
        h.push(0);
    }
    /// Jalankan satu kerja dan tetapkan tahap akhirnya.
    pub fn jalan(&self, f: impl FnOnce(&Kerja) -> Res<()>) {
        let r = f(self);
        if r.is_err() { self.undur(); }
        let t = match r {
            Ok(()) => SIAP,
            Err(Gagal::Batal) => BATAL,
            Err(Gagal::Penuh) => PENUH,
            Err(Gagal::Lain(s)) => { *self.ralat.lock().unwrap() = s; RALAT }
        };
        self.tahap.store(t, SeqCst);
    }
    fn undur(&self) {
        let mut c = std::mem::take(&mut *self.cipta.lock().unwrap());
        c.reverse();   // kandungan sebelum foldernya
        for (p, d) in &c { if !d { let _ = fs::remove_file(p); } }
        for (p, d) in &c { if *d { let _ = fs::remove_dir(p); } }   // hanya jika kosong
        self.hasil.lock().unwrap().clear();
    }
}

fn nama(p: &Path) -> String { p.file_name().unwrap_or(p.as_os_str()).to_string_lossy().into_owned() }
fn ada(p: &Path) -> bool { fs::symlink_metadata(p).is_ok() }
fn c(p: &Path) -> io::Result<CString> { CString::new(p.as_os_str().as_bytes()).map_err(|_| io::ErrorKind::InvalidInput.into()) }

pub fn kosong(p: &Path) -> io::Result<(u64, u64)> {
    let q = c(p)?;
    // SAFETY: laluan berakhir NUL dan struktur keluaran sah.
    unsafe {
        let mut s: libc::statvfs = std::mem::zeroed();
        if libc::statvfs(q.as_ptr(), &mut s) != 0 { return Err(io::Error::last_os_error()); }
        Ok((s.f_bavail as u64 * s.f_frsize as u64, s.f_blocks as u64 * s.f_frsize as u64))
    }
}

/// Namakan semula tanpa menimpa. FUSE Android menolak RENAME_NOREPLACE (EINVAL): semak dahulu.
fn nama_baharu(a: &Path, b: &Path) -> io::Result<()> {
    let (x, y) = (c(a)?, c(b)?);
    // SAFETY: kedua-dua laluan berakhir NUL.
    let r = unsafe { libc::syscall(libc::SYS_renameat2, libc::AT_FDCWD, x.as_ptr(), libc::AT_FDCWD, y.as_ptr(), 1 as libc::c_uint) };
    if r == 0 { return Ok(()); }
    let e = io::Error::last_os_error();
    match e.raw_os_error() {
        Some(libc::EINVAL) | Some(libc::ENOSYS) | Some(libc::EPERM) => {
            if ada(b) { return Err(io::Error::from_raw_os_error(libc::EEXIST)); }
            fs::rename(a, b)
        }
        _ => Err(e),
    }
}

/// "nama (1).ext" yang belum wujud.
pub fn unik(p: &Path) -> PathBuf {
    if !ada(p) { return p.to_path_buf(); }
    let n = p.file_name().unwrap_or_default().as_bytes();
    let dir = fs::symlink_metadata(p).map(|m| m.is_dir()).unwrap_or(false);
    let t = if dir { None } else { n.iter().rposition(|&b| b == b'.').filter(|&i| i > 0) }.unwrap_or(n.len());
    // ".tar.gz" kekal bersama
    let t = if n[..t].ends_with(b".tar") && t > 4 { t - 4 } else { t };
    let ibu = p.parent().unwrap_or(Path::new("/"));
    (1..).map(|i| {
        let mut v = n[..t].to_vec();
        v.extend_from_slice(format!(" ({i})").as_bytes());
        v.extend_from_slice(&n[t..]);
        ibu.join(std::ffi::OsString::from_vec(v))
    }).find(|q| !ada(q)).unwrap()
}

fn sama(a: &fs::Metadata, b: &fs::Metadata) -> bool { a.dev() == b.dev() && a.ino() == b.ino() }

// ------------------------------------------------------------------------ salin dan pindah
struct Butir { dari: PathBuf, ke: PathBuf, saiz: u64, pautan: bool }

/// `sumber` ke dalam folder `ke`. Pindah dalam storan yang sama ialah rename; antara storan, salin dan sahkan.
pub fn salin(k: &Kerja, sumber: &[PathBuf], ke: &Path, dasar: Dasar, pindah: bool) -> Res<()> {
    let tuju = fs::canonicalize(ke)?;
    // sisa proses yang dibunuh di tengah salinan (nama membawa pid, jadi kerja semasa tidak tersentuh)
    let kita = format!(".cusfail-{}-", std::process::id());
    for e in fs::read_dir(&tuju)?.flatten() {
        let n = e.file_name().to_string_lossy().into_owned();
        if n.starts_with(".cusfail-") && n.ends_with(".part") && !n.starts_with(&kita) { let _ = fs::remove_file(e.path()); }
    }
    let mut lambat: Vec<(PathBuf, PathBuf)> = vec![];
    for s in sumber {
        k.semak()?;
        let m = match fs::symlink_metadata(s) { Ok(m) => m, Err(e) => { k.catat(s, &e); continue; } };
        let asal = if m.is_symlink() { s.clone() } else { fs::canonicalize(s)? };
        if m.is_dir() && tuju.starts_with(&asal) { return Err(Gagal::Lain("DALAM_DIRI".into())); }
        let Some(n) = asal.file_name() else { return Err(Gagal::Lain("AKAR".into())) };
        let sini = asal.parent() == Some(&tuju);
        if sini && pindah { k.langkau.fetch_add(1, Relaxed); continue; }
        let mut t = tuju.join(n);
        // salin ke folder yang sama sentiasa menghasilkan salinan baharu, tidak pernah menimpa diri sendiri
        if sini || (dasar == Dasar::DuaDua && ada(&t)) { t = unik(&t); }
        if pindah { cepat(k, s, &t, dasar, &mut lambat)?; if ada(&t) { k.hasilkan(&t); } } else { lambat.push((s.clone(), t)); }
    }
    if lambat.is_empty() { return Ok(()); }
    let (mut dir, mut butir) = (vec![], vec![]);
    for (s, t) in &lambat { senarai(k, s, t, &mut dir, &mut butir)?; }
    let perlu: u64 = butir.iter().map(|b| b.saiz).sum();
    k.jumlah.store(perlu, Relaxed);
    k.jumlah_fail.fetch_add(butir.len() as u64, Relaxed);
    let (ada_ruang, _) = kosong(&tuju)?;
    if perlu > ada_ruang { return Err(Gagal::Penuh); }
    k.tahap.store(JALAN, SeqCst);
    // folder yang gagal dicipta: kandungannya gagal satu per satu di bawah
    for (_, d) in &dir {
        match fs::create_dir(d) {
            Ok(()) => k.dicipta(d, true),
            Err(_) if d.is_dir() => (),
            Err(e) => { if e.raw_os_error() == Some(libc::ENOSPC) { return Err(e.into()); } k.catat(d, &e) }
        }
    }
    butir.sort_by_key(|b| b.saiz >= KECIL);
    let had = butir.partition_point(|b| b.saiz < KECIL);
    let jadi: Vec<Mutex<Option<PathBuf>>> = butir.iter().map(|_| Mutex::new(None)).collect();
    let satu = |i: usize| -> Res<()> {
        let b = &butir[i];
        k.semak()?;
        k.sebut(&b.dari);
        match salin_satu(k, b, dasar, pindah) {
            Ok(t) => { *jadi[i].lock().unwrap() = t; k.fail.fetch_add(1, Relaxed); Ok(()) }
            Err(Gagal::Lain(e)) => { k.catat(&b.dari, &e); Ok(()) }
            Err(e) => Err(e),
        }
    };
    serentak(PEKERJA, had, &satu)?;
    for i in had..butir.len() { satu(i)?; }
    k.semak()?;
    for (_, t) in &lambat { if !pindah && ada(t) { k.hasilkan(t); } }
    if !pindah { return Ok(()); }
    // isi setiap salinan mesti sampai ke storan sebelum asalnya dibuang. Yang besar sudah (salin_satu); fail kecil disahkan di sini
    // satu demi satu selepas semua disalin, kerana kernel sudah menulis kebanyakannya di belakang.
    k.tahap.store(KEMAS, SeqCst);
    serentak(1, had, &|i| {
        k.semak()?;
        let mut t = jadi[i].lock().unwrap();
        if let Some(p) = t.as_ref().filter(|_| !butir[i].pautan) {
            if let Err(e) = File::open(p).and_then(|f| f.sync_all()) { k.catat(p, &e); *t = None; }
        }
        Ok(())
    })?;
    // semua salinan sudah selamat pada storan tujuan: barulah asal dibuang
    // nama fail juga mesti berada di cakera, bukan isinya sahaja
    for d in dir.iter().map(|x| x.1.as_path()).chain([tuju.as_path()]) { if let Ok(f) = File::open(d) { let _ = f.sync_all(); } }
    for (_, t) in &lambat { if ada(t) { k.hasilkan(t); } }
    let _ = serentak(PEKERJA, butir.len(), &|i| {
        if jadi[i].lock().unwrap().is_some() { if let Err(e) = fs::remove_file(&butir[i].dari) { k.catat(&butir[i].dari, &e); } }
        Ok(())
    });
    for (s, _) in dir.iter().rev() { let _ = fs::remove_dir(s); }   // kekal jika masih ada isi yang gagal atau dilangkau
    Ok(())
}

/// Cuba rename; folder yang bertembung digabungkan. EXDEV masuk ke senarai lambat.
fn cepat(k: &Kerja, s: &Path, t: &Path, dasar: Dasar, lambat: &mut Vec<(PathBuf, PathBuf)>) -> Res<()> {
    k.semak()?;
    k.sebut(s);
    let r = match (fs::symlink_metadata(s), fs::symlink_metadata(t)) {
        (Err(e), _) => Err(e),
        (Ok(_), Err(_)) => nama_baharu(s, t),
        (Ok(a), Ok(b)) => {
            if sama(&a, &b) { k.langkau.fetch_add(1, Relaxed); return Ok(()); }
            if a.is_dir() && b.is_dir() {
                if a.dev() != b.dev() { lambat.push((s.into(), t.into())); return Ok(()); }
                for e in fs::read_dir(s)? { let e = e?; cepat(k, &e.path(), &t.join(e.file_name()), dasar, lambat)?; }
                let _ = fs::remove_dir(s);
                return Ok(());
            }
            if dasar == Dasar::Langkau { k.langkau.fetch_add(1, Relaxed); return Ok(()); }
            if dasar == Dasar::Ganti && !a.is_dir() && !b.is_dir() { fs::rename(s, t) } else { nama_baharu(s, &unik(t)) }
        }
    };
    match r {
        Ok(()) => { k.fail.fetch_add(1, Relaxed); k.kekal.fetch_add(1, Relaxed); }
        Err(e) if e.raw_os_error() == Some(libc::EXDEV) => lambat.push((s.into(), t.into())),
        Err(e) => k.catat(s, &e),
    }
    Ok(())
}

fn senarai(k: &Kerja, s: &Path, t: &Path, dir: &mut Vec<(PathBuf, PathBuf)>, f: &mut Vec<Butir>) -> Res<()> {
    k.semak()?;
    let m = match fs::symlink_metadata(s) { Ok(m) => m, Err(e) => { k.catat(s, &e); return Ok(()); } };
    if m.is_dir() {
        dir.push((s.into(), t.into()));
        let r = match fs::read_dir(s) { Ok(r) => r, Err(e) => { k.catat(s, &e); return Ok(()); } };
        for e in r { match e { Ok(e) => senarai(k, &e.path(), &t.join(e.file_name()), dir, f)?, Err(e) => k.catat(s, &e) } }
    } else if m.is_file() || m.is_symlink() {
        f.push(Butir { dari: s.into(), ke: t.into(), saiz: if m.is_file() { m.len() } else { 0 }, pautan: m.is_symlink() });
    } else { k.catat(s, &"bukan fail biasa"); }
    Ok(())
}

/// Jalankan `f(0..n)` pada beberapa thread; ralat pertama menghentikan semua.
fn serentak(teras: usize, n: usize, f: &(dyn Fn(usize) -> Res<()> + Sync)) -> Res<()> {
    let (i, r) = (AtomicUsize::new(0), Mutex::new(Ok(())));
    std::thread::scope(|s| for _ in 0..teras.min(n) {
        s.spawn(|| loop {
            let j = i.fetch_add(1, Relaxed);
            if j >= n { break; }
            if let Err(e) = f(j) {
                i.store(n, Relaxed);
                let mut g = r.lock().unwrap();
                if g.is_ok() { *g = Err(e); }
                break;
            }
        });
    });
    r.into_inner().unwrap()
}

static BIL: AtomicU64 = AtomicU64::new(0);

/// Fail sementara yang terbuang sendiri jika tidak dijadikan fail sebenar.
struct Sementara { p: PathBuf, f: Option<File>, siap: bool }

impl Sementara {
    fn baharu(ibu: &Path) -> io::Result<Self> {
        let p = ibu.join(format!(".cusfail-{}-{}.part", std::process::id(), BIL.fetch_add(1, Relaxed)));
        let f = OpenOptions::new().write(true).read(true).create_new(true).open(&p)?;
        Ok(Self { p, f: Some(f), siap: false })
    }
    /// Jadikan `ke` (atau nama unik jika sudah wujud dan bukan `ganti`).
    fn jadi(mut self, ke: &Path, ganti: bool) -> io::Result<PathBuf> {
        self.f = None;
        let mut t = ke.to_path_buf();
        if ganti { fs::rename(&self.p, &t)?; } else {
            loop {
                match nama_baharu(&self.p, &t) {
                    Err(e) if e.raw_os_error() == Some(libc::EEXIST) => t = unik(ke),
                    r => { r?; break; }
                }
            }
        }
        self.siap = true;
        Ok(t)
    }
}
impl Drop for Sementara { fn drop(&mut self) { if !self.siap { self.f = None; let _ = fs::remove_file(&self.p); } } }

/// Laluan salinan yang lengkap; None = dilangkau.
fn salin_satu(k: &Kerja, b: &Butir, dasar: Dasar, kekal: bool) -> Res<Option<PathBuf>> {
    let mut ganti = false;
    if let Ok(m) = fs::symlink_metadata(&b.ke) {
        if dasar == Dasar::Langkau || sama(&m, &fs::symlink_metadata(&b.dari)?) {
            k.langkau.fetch_add(1, Relaxed);
            k.bait.fetch_add(b.saiz, Relaxed);
            return Ok(None);
        }
        ganti = dasar == Dasar::Ganti && !m.is_dir();
    }
    if b.pautan {
        let t = if ganti { fs::remove_file(&b.ke)?; k.kekal.fetch_add(1, Relaxed); b.ke.clone() } else { unik(&b.ke) };
        std::os::unix::fs::symlink(fs::read_link(&b.dari)?, &t)?;
        k.dicipta(&t, false);
        return Ok(Some(t));
    }
    let a = OpenOptions::new().read(true).custom_flags(libc::O_NOFOLLOW).open(&b.dari)?;
    let m = a.metadata()?;
    let s = Sementara::baharu(b.ke.parent().unwrap_or(Path::new("/")))?;
    let z = s.f.as_ref().unwrap();
    // SAFETY: panggilan nasihat pada fd yang hidup.
    unsafe { libc::posix_fadvise(a.as_raw_fd(), 0, 0, libc::POSIX_FADV_SEQUENTIAL); }
    let n = if kekal && b.saiz >= SIRAM { siram(k, &a, z)? } else { alir(k, &a, z, &|_| ())? };
    let m2 = a.metadata()?;
    if n != m.len() || z.metadata()?.len() != n || (m2.len(), m2.mtime(), m2.mtime_nsec()) != (m.len(), m.mtime(), m.mtime_nsec()) { return Err(Gagal::Lain("fail berubah semasa disalin".into())); }
    if let Ok(t) = m.modified() { let _ = z.set_modified(t); }
    if kekal && b.saiz >= KECIL { z.sync_all()?; }
    let t = s.jadi(&b.ke, ganti)?;
    if ganti { k.kekal.fetch_add(1, Relaxed); } else { k.dicipta(&t, false); }
    Ok(Some(t))
}

/// Salin sambil thread kedua memaksa data ke storan: bar kemajuan tidak sampai ke hujung lalu tersekat menunggu kad SD.
fn siram(k: &Kerja, a: &File, z: &File) -> Res<u64> {
    std::thread::scope(|s| {
        let (t, r) = std::sync::mpsc::sync_channel::<()>(1);
        s.spawn(move || while r.recv().is_ok() { let _ = z.sync_data(); });
        let lepas = std::cell::Cell::new(0);
        alir(k, a, z, &|n| if n - lepas.get() >= SIRAM / 2 { lepas.set(n); let _ = t.try_send(()); })
    })
}

fn alir(k: &Kerja, a: &File, z: &File, maju: &dyn Fn(u64)) -> Res<u64> {
    let mut n = 0u64;
    // dalam kernel jika sistem fail membenarkannya (reflink atau tanpa menyalin ke ruang app)
    loop {
        k.semak()?;
        // SAFETY: kedua-dua fd hidup; offset null = kedudukan fail.
        let r = unsafe { libc::syscall(libc::SYS_copy_file_range, a.as_raw_fd(), std::ptr::null_mut::<libc::loff_t>(), z.as_raw_fd(), std::ptr::null_mut::<libc::loff_t>(), POTONG * 2, 0 as libc::c_uint) };
        if r < 0 {
            let e = io::Error::last_os_error();
            match e.raw_os_error() { Some(libc::EINTR) => continue, Some(libc::ENOSPC) | Some(libc::EDQUOT) | Some(libc::EFBIG) | Some(libc::EIO) => return Err(e.into()), _ => break }
        }
        if r == 0 { if n > 0 { return Ok(n); } break; }   // 0 pada bait pertama: fail kosong, atau tidak disokong
        n += r as u64;
        k.cara.store(1, Relaxed);
        k.bait.fetch_add(r as u64, Relaxed);
        maju(n);
    }
    k.cara.store(2, Relaxed);
    let (mut a, mut z) = (a, z);
    let mut p = vec![0u8; if n == 0 && a.metadata()?.len() < KECIL { 128 << 10 } else { POTONG / 4 }];
    loop {
        k.semak()?;
        let r = match a.read(&mut p) { Ok(0) => return Ok(n), Ok(r) => r, Err(e) if e.kind() == io::ErrorKind::Interrupted => continue, Err(e) => return Err(e.into()) };
        z.write_all(&p[..r])?;
        n += r as u64;
        k.bait.fetch_add(r as u64, Relaxed);
        maju(n);
    }
}

// ------------------------------------------------------------------------ padam
pub fn padam(k: &Kerja, p: &[PathBuf]) -> Res<()> {
    let (mut d, mut f) = (vec![], vec![]);
    for x in p { senarai(k, x, x, &mut d, &mut f)?; }
    k.jumlah_fail.store((f.len() + d.len()) as u64, Relaxed);
    k.tahap.store(JALAN, SeqCst);
    serentak(PEKERJA, f.len(), &|i| {
        k.semak()?;
        match fs::remove_file(&f[i].dari) { Ok(()) => { k.fail.fetch_add(1, Relaxed); k.kekal.fetch_add(1, Relaxed); } Err(e) => k.catat(&f[i].dari, &e) }
        Ok(())
    })?;
    for (x, _) in d.iter().rev() {
        k.semak()?;
        match fs::remove_dir(x) { Ok(()) => { k.fail.fetch_add(1, Relaxed); } Err(e) => k.catat(x, &e) }
    }
    Ok(())
}

// ------------------------------------------------------------------------ zip
fn mampat_lagi(n: &str) -> bool {
    let e = n.rsplit('.').next().unwrap_or("").to_ascii_lowercase();
    !["jpg", "jpeg", "png", "webp", "heic", "avif", "gif", "mp4", "mkv", "webm", "mov", "3gp", "mp3", "m4a", "aac", "ogg", "opus", "flac",
      "zip", "apk", "7z", "rar", "gz", "xz", "zst", "bz2", "jar", "docx", "xlsx", "pptx"].contains(&e.as_str())
}

pub fn zip(k: &Kerja, sumber: &[PathBuf], ke: &Path) -> Res<()> {
    let (mut d, mut f) = (vec![], vec![]);
    for s in sumber { senarai(k, s, Path::new(s.file_name().unwrap_or_default()), &mut d, &mut f)?; }
    k.jumlah.store(f.iter().map(|b| b.saiz).sum(), Relaxed);
    k.jumlah_fail.store(f.len() as u64, Relaxed);
    k.tahap.store(JALAN, SeqCst);
    let s = Sementara::baharu(ke.parent().unwrap_or(Path::new("/")))?;
    let mod_ = |p: &Path, asal: u32| fs::metadata(p).map_or((asal, None), |m| (m.mode(), masa_zip(m.mtime())));
    let masa = |t: Option<zip::DateTime>| t.map_or((0, 0x21), |t| (t.timepart(), t.datepart()));
    let mut m = Vec::with_capacity(d.len() + f.len());
    for (s, t) in &d {
        let (x, w) = mod_(s, 0o40755);
        m.push(zipselari::Masuk { nama: t.to_string_lossy().into_owned() + "/", saiz: 0, mod_: x, masa: masa(w), padat: false });
    }
    let f: Vec<Butir> = f.into_iter().filter(|b| { if b.pautan { k.langkau.fetch_add(1, Relaxed); } !b.pautan }).collect();
    for b in &f {
        let n = b.ke.to_string_lossy().into_owned();
        let (x, w) = mod_(&b.dari, 0o100644);
        m.push(zipselari::Masuk { saiz: b.saiz, mod_: x, masa: masa(w), padat: mampat_lagi(&n), nama: n });
    }
    zipselari::tulis(k, s.f.as_ref().unwrap(), 0, m, teras(), &|i| {
        let b = &f[i - d.len()];
        k.sebut(&b.dari);
        File::open(&b.dari).map_err(|e| k.catat(&b.dari, &e)).ok()
    })?;
    let t = s.jadi(ke, false)?;
    k.hasilkan(&t);
    Ok(())
}

/// Masa DOS daripada saat Unix mengikut zon waktu setempat.
fn masa_zip(s: i64) -> Option<zip::DateTime> {
    // SAFETY: localtime_r hanya menulis ke struktur yang diberi.
    let t = unsafe { let mut t: libc::tm = std::mem::zeroed(); let s = s as libc::time_t; if libc::localtime_r(&s, &mut t).is_null() { return None; } t };
    zip::DateTime::from_date_and_time(u16::try_from(t.tm_year + 1900).ok()?, t.tm_mon as u8 + 1, t.tm_mday as u8, t.tm_hour as u8, t.tm_min as u8, t.tm_sec.min(59) as u8).ok()
}

/// Buka zip ke folder baharu `ke` (nama unik jika sudah wujud).
pub fn unzip(k: &Kerja, dari: &Path, ke: &Path) -> Res<()> {
    let ze = |e: zip::result::ZipError| match e {
        zip::result::ZipError::Io(e) => Gagal::from(e),
        zip::result::ZipError::UnsupportedArchive(s) if s.contains("assword") => Gagal::Lain("KATA_LALUAN".into()),
        e => Gagal::Lain(e.to_string()),
    };
    let mut z = zip::ZipArchive::new(zipselari::Baca::baharu(File::open(dari)?)?).map_err(ze)?;
    let mut n = 0u64;
    for i in 0..z.len() { n = n.saturating_add(z.by_index_raw(i).map_err(ze)?.size()); }
    let ibu = ke.parent().unwrap_or(Path::new("/"));
    if n > kosong(ibu)?.0 { return Err(Gagal::Penuh); }
    k.jumlah.store(n, Relaxed);
    k.jumlah_fail.store(z.len() as u64, Relaxed);
    k.tahap.store(JALAN, SeqCst);
    let akar = unik(ke);
    fs::create_dir(&akar)?;
    k.dicipta(&akar, true);
    let (mut buat, mut kerja) = (HashSet::new(), vec![]);
    for i in 0..z.len() {
        k.semak()?;
        let e = z.by_index_raw(i).map_err(ze)?;
        // laluan mutlak atau dengan ".." (zip slip) dan pautan simbolik tidak diekstrak
        let Some(rel) = e.enclosed_name().filter(|r| r.components().all(|c| matches!(c, Component::Normal(_)))) else {
            k.catat(Path::new(e.name()), &"laluan tidak selamat"); continue
        };
        if e.is_symlink() || rel.as_os_str().is_empty() { k.langkau.fetch_add(1, Relaxed); continue; }
        let folder = if e.is_dir() { rel.as_path() } else { rel.parent().unwrap_or(Path::new("")) };
        let mut d = akar.clone();
        for c in folder.components() {
            d.push(c);
            if buat.insert(d.clone()) {
                match fs::create_dir(&d) { Ok(()) => k.dicipta(&d, true), Err(_) if fs::symlink_metadata(&d).is_ok_and(|m| m.is_dir()) => (), Err(x) => return Err(x.into()) }
            }
        }
        if e.is_dir() { k.fail.fetch_add(1, Relaxed); } else { kerja.push((i, rel, d)); }
    }
    // setiap pekerja membuka fail berlainan dengan kedudukan bacanya sendiri
    let kolam = Mutex::new(Vec::<(zip::ZipArchive<zipselari::Baca>, Vec<u8>)>::new());
    serentak(teras(), kerja.len(), &|j| {
        k.semak()?;
        let (i, rel, d) = &kerja[j];
        let ambil = kolam.lock().unwrap().pop();
        let (mut z, mut p) = ambil.unwrap_or_else(|| (z.clone(), vec![0u8; 256 << 10]));
        let mut e = z.by_index(*i).map_err(ze)?;
        k.sebut(rel);
        let had = e.size();
        let s = Sementara::baharu(d)?;
        let (mut w, mut tulis) = (s.f.as_ref().unwrap(), 0u64);
        loop {
            k.semak()?;
            let r = match e.read(&mut p) { Ok(r) => r, Err(x) => return Err(Gagal::Lain(format!("{}: {x}", nama(rel)))) };   // rosak: undur semuanya
            if r == 0 { break; }
            tulis += r as u64;
            if tulis > had { return Err(Gagal::Lain(format!("{}: saiz tidak sepadan", nama(rel)))); }
            w.write_all(&p[..r])?;
            k.bait.fetch_add(r as u64, Relaxed);
        }
        drop(e);
        let t = s.jadi(&akar.join(rel), false)?;
        k.dicipta(&t, false);
        k.fail.fetch_add(1, Relaxed);
        kolam.lock().unwrap().push((z, p));
        Ok(())
    })?;
    k.hasilkan(&akar);
    Ok(())
}

// ------------------------------------------------------------------------ senarai, ukur, cari
/// Rekod: jenis (1 = folder), saiz i64, masa ubah i64 (ms), panjang nama u16, nama. Big-endian untuk ByteBuffer.
fn rekod(o: &mut Vec<u8>, dir: bool, saiz: u64, masa: i64, nama: &[u8]) {
    o.push(dir as u8);
    o.extend_from_slice(&saiz.to_be_bytes());
    o.extend_from_slice(&masa.to_be_bytes());
    o.extend_from_slice(&(nama.len() as u16).to_be_bytes());
    o.extend_from_slice(nama);
}

fn stat(p: &Path) -> Option<(bool, u64, i64)> {
    let m = fs::metadata(p).ok()?;
    Some((m.is_dir(), if m.is_dir() { 0 } else { m.len() }, m.mtime() * 1000 + m.mtime_nsec() / 1_000_000))
}

/// "foto2" sebelum "foto10", tanpa beza huruf besar.
fn susun_nama(a: &str, b: &str) -> std::cmp::Ordering {
    let (mut x, mut y) = (a.chars().peekable(), b.chars().peekable());
    loop {
        let (Some(&p), Some(&q)) = (x.peek(), y.peek()) else { return x.peek().is_some().cmp(&y.peek().is_some()) };
        if p.is_ascii_digit() && q.is_ascii_digit() {
            let ambil = |i: &mut std::iter::Peekable<std::str::Chars>| { let mut s = String::new(); while let Some(c) = i.next_if(|c| c.is_ascii_digit()) { if !(s.is_empty() && c == '0') { s.push(c); } } s };
            let (m, n) = (ambil(&mut x), ambil(&mut y));
            let o = m.len().cmp(&n.len()).then_with(|| m.cmp(&n));
            if o.is_ne() { return o; }
        } else {
            let o = p.to_lowercase().cmp(q.to_lowercase());
            if o.is_ne() { return o; }
            x.next();
            y.next();
        }
    }
}

/// susun: 0 nama, 1 terbaharu, 2 terbesar, 3 jenis. Folder dahulu.
pub fn isi(p: &Path, sorok: bool, susun: u8) -> io::Result<Vec<u8>> {
    let n: Vec<_> = fs::read_dir(p)?.flatten().map(|e| e.file_name()).filter(|n| sorok || !n.as_bytes().starts_with(b".")).collect();
    let mut v = vec![None; n.len()];
    let potong = n.len().div_ceil(PEKERJA).max(64);   // stat melalui FUSE lambat: dibuat serentak
    std::thread::scope(|s| for (a, b) in n.chunks(potong).zip(v.chunks_mut(potong)) {
        s.spawn(move || for (n, o) in a.iter().zip(b) { *o = stat(&p.join(n)); });
    });
    let mut v: Vec<_> = n.into_iter().zip(v).filter_map(|(n, s)| s.map(|s| (n.to_string_lossy().into_owned(), s, n))).collect();
    let ext = |s: &str| s.rsplit_once('.').map(|x| x.1.to_lowercase()).unwrap_or_default();
    v.sort_by(|a, b| b.1 .0.cmp(&a.1 .0).then_with(|| match susun {
        1 => b.1 .2.cmp(&a.1 .2),
        2 => b.1 .1.cmp(&a.1 .1),
        3 => ext(&a.0).cmp(&ext(&b.0)),
        _ => std::cmp::Ordering::Equal,
    }).then_with(|| susun_nama(&a.0, &b.0)).then_with(|| a.2.cmp(&b.2)));
    let mut o = Vec::with_capacity(v.len() * 48);
    for (_, s, n) in &v { rekod(&mut o, s.0, s.1, s.2, n.as_bytes()); }
    Ok(o)
}

/// (item terus dalam folder, fail, bait). Berhenti pada `had` entri: bait menjadi -1.
pub fn ukur(p: &Path, had: usize) -> (i64, i64, i64) {
    let (mut t, mut f, mut b, mut n) = (0, 0, 0u64, 0);
    let mut q = vec![(p.to_path_buf(), true)];
    while let Some((d, atas)) = q.pop() {
        let Ok(r) = fs::read_dir(d) else { continue };
        for e in r.flatten() {
            if atas { t += 1; }
            if n < had {
                match e.file_type() {
                    Ok(x) if x.is_dir() => q.push((e.path(), false)),
                    Ok(x) if x.is_file() => { f += 1; b += e.metadata().map(|m| m.len()).unwrap_or(0); }
                    _ => (),
                }
            }
            n += 1;
        }
        if n >= had { return (t, f, -1); }
    }
    (t, f, b as i64)
}

/// Cari nama yang mengandungi semua perkataan. Rekod dengan laluan penuh ditambah pada `hasil`.
pub fn cari(k: &Kerja, akar: &[PathBuf], apa: &str, sorok: bool, had: u64) -> Res<()> {
    k.tahap.store(JALAN, SeqCst);
    let kata: Vec<String> = apa.to_lowercase().split_whitespace().map(str::to_string).collect();
    if kata.is_empty() { return Ok(()); }
    let barisan = Mutex::new(akar.to_vec());
    let sibuk = AtomicUsize::new(0);
    std::thread::scope(|s| for _ in 0..PEKERJA {
        s.spawn(|| loop {
            if k.batal.load(Relaxed) || k.temui.load(Relaxed) >= had { return; }
            let d = { let mut b = barisan.lock().unwrap(); let d = b.pop(); if d.is_some() { sibuk.fetch_add(1, SeqCst); } d };
            let Some(d) = d else {
                if sibuk.load(SeqCst) == 0 && barisan.lock().unwrap().is_empty() { return; }
                std::thread::sleep(Duration::from_millis(1));
                continue;
            };
            let mut baru = vec![];
            if let Ok(r) = fs::read_dir(&d) {
                for e in r.flatten() {
                    let n = e.file_name();
                    if !sorok && n.as_bytes().starts_with(b".") { continue; }
                    let p = e.path();
                    if e.file_type().is_ok_and(|t| t.is_dir()) { baru.push(p.clone()); }
                    let l = n.to_string_lossy().to_lowercase();
                    if kata.iter().all(|w| l.contains(w.as_str())) {
                        if let Some(s) = stat(&p) {
                            let mut h = k.hasil.lock().unwrap();
                            if k.temui.load(Relaxed) < had { rekod(&mut h, s.0, s.1, s.2, p.as_os_str().as_bytes()); k.temui.fetch_add(1, Relaxed); }
                        }
                    }
                }
            }
            barisan.lock().unwrap().extend(baru);
            sibuk.fetch_sub(1, SeqCst);
        });
    });
    if k.batal.load(Relaxed) { Err(Gagal::Batal) } else { Ok(()) }
}

