//! Pembahagian kerja baris imej kepada beberapa thread (baris diagih ikut giliran supaya teras
//! kecil dan besar sama-sama sibuk hingga habis).
//!
//! Pembantu dikongsi dan diguna semula: satu pengesanan subjek membahagi kerja lebih seratus kali, dan memulakan
//! lapan thread setiap kali memakan masa pada phone. Pembantu berjalan pada keutamaan di bawah UI, jadi skrin kekal
//! licin semasa foto diproses, dan berhenti sendiri selepas SEPI tanpa kerja.
use std::any::Any;
use std::collections::VecDeque;
use std::panic::{catch_unwind, resume_unwind, AssertUnwindSafe};
use std::sync::{Arc, Condvar, Mutex, MutexGuard, OnceLock};
use std::time::Duration;

/// Baris setiap giliran.
const BAND: usize = 16;
/// Pembantu tanpa kerja selama ini ditamatkan.
const SEPI: Duration = Duration::from_secs(3);
/// Keutamaan (nice) pembantu: UI (-10) dan app lain (0) didahulukan; CPU yang lapang tetap digunakan sepenuhnya.
const NICE: i32 = 5;

/// Dikira sekali. Pada Android `available_parallelism` membaca fail cgroup (ditolak SELinux pada setiap panggilan) dan
/// mengira teras yang dibenarkan ketika itu sahaja, jadi bilangan teras phone diambil terus.
fn threads() -> usize {
    static N: OnceLock<usize> = OnceLock::new();
    *N.get_or_init(|| {
        #[cfg(target_os = "android")]
        let n = {
            unsafe extern "C" {
                fn sysconf(name: i32) -> std::ffi::c_long;
            }
            // SAFETY: _SC_NPROCESSORS_CONF bionic; tiada penunjuk terlibat.
            unsafe { sysconf(0x60) }.clamp(1, 8) as usize
        };
        #[cfg(not(target_os = "android"))]
        let n = std::thread::available_parallelism().map_or(1, |n| n.get());
        n.min(8)
    })
}

/// Bilangan thread yang berbaloi untuk `kerja` operasi: membangunkan thread memakan puluhan mikrosaat, jadi kerja
/// kecil siap lebih cepat dalam thread pemanggil.
pub fn berbaloi(kerja: usize) -> usize {
    (kerja / 250_000).clamp(1, threads())
}

/// Kerja pemanggil dengan jangka hayat dipadam; lihat `serentak` untuk sebab ia selamat.
#[derive(Clone, Copy)]
struct Tugas(*const (dyn Fn() + Sync));
// SAFETY: penunjuk ke nilai Sync yang hanya digunakan semasa `serentak` masih menunggu.
unsafe impl Send for Tugas {}
// SAFETY: seperti di atas; closure itu sendiri Sync.
unsafe impl Sync for Tugas {}

#[derive(Default)]
struct Kiraan {
    /// Pembantu yang sedang menjalankan kerja ini.
    jalan: usize,
    panik: Option<Box<dyn Any + Send>>,
}

struct Panggilan {
    tugas: Tugas,
    kira: Mutex<Kiraan>,
    siap: Condvar,
}

#[derive(Default)]
struct Kumpulan {
    /// Satu masukan bagi setiap pembantu yang diminta.
    giliran: VecDeque<Arc<Panggilan>>,
    pembantu: usize,
    /// Pembantu yang tidak menjalankan kerja (termasuk yang baru dimulakan).
    lapang: usize,
}

static KUMPULAN: Mutex<Kumpulan> = Mutex::new(Kumpulan { giliran: VecDeque::new(), pembantu: 0, lapang: 0 });
static ADA: Condvar = Condvar::new();

/// Tiada kod pemanggil berjalan semasa kunci dipegang, jadi kunci yang "diracun" tetap sah.
fn kunci<T>(m: &Mutex<T>) -> MutexGuard<'_, T> {
    m.lock().unwrap_or_else(|e| e.into_inner())
}

fn rendahkan() {
    #[cfg(any(target_os = "android", target_os = "linux"))]
    {
        unsafe extern "C" {
            fn setpriority(which: i32, who: u32, prio: i32) -> i32;
        }
        // SAFETY: PRIO_PROCESS (0) dengan who 0 = thread ini sahaja pada Linux.
        unsafe { setpriority(0, 0, NICE) };
    }
}

fn pembantu() {
    rendahkan();
    let mut k = kunci(&KUMPULAN);
    loop {
        if let Some(p) = k.giliran.pop_front() {
            // didaftar sebelum kunci kumpulan dilepaskan: pemanggil yang membatalkan giliran pasti nampak kiraan ini
            k.lapang -= 1;
            kunci(&p.kira).jalan += 1;
            drop(k);
            // SAFETY: `serentak` tidak kembali selagi `jalan` > 0, jadi closure masih hidup.
            let r = catch_unwind(AssertUnwindSafe(|| unsafe { (*p.tugas.0)() }));
            let mut n = kunci(&p.kira);
            n.jalan -= 1;
            if let Err(e) = r {
                n.panik.get_or_insert(e);
            }
            p.siap.notify_one();
            drop(n);
            k = kunci(&KUMPULAN);
            k.lapang += 1;
            continue;
        }
        let (g, t) = ADA.wait_timeout(k, SEPI).unwrap_or_else(|e| e.into_inner());
        k = g;
        if t.timed_out() && k.giliran.is_empty() {
            k.pembantu -= 1;
            k.lapang -= 1;
            return;
        }
    }
}

/// Jalankan `f` dalam thread ini dan sehingga `bantu` pembantu. Pembantu yang belum sempat bermula apabila thread ini
/// selesai tidak lagi diperlukan, jadi panggilan bersarang tidak boleh saling menunggu.
fn serentak(bantu: usize, f: &(dyn Fn() + Sync)) {
    // SAFETY: hanya jangka hayat yang dipadam. Sebelum fungsi ini kembali (termasuk selepas panik), giliran yang
    // belum bermula dibuang dan pembantu yang sedang berjalan ditunggu, jadi `f` tidak pernah digunakan selepas itu.
    let tugas = Tugas(unsafe { std::mem::transmute::<*const (dyn Fn() + Sync + '_), *const (dyn Fn() + Sync + 'static)>(f) });
    let p = Arc::new(Panggilan { tugas, kira: Mutex::default(), siap: Condvar::new() });
    {
        let mut k = kunci(&KUMPULAN);
        for _ in 0..bantu {
            k.giliran.push_back(p.clone());
        }
        while k.pembantu < threads() && k.lapang < k.giliran.len() {
            if std::thread::Builder::new().name("rust-par".into()).spawn(pembantu).is_err() {
                break;   // thread ini menyiapkan kerja itu sendiri
            }
            k.pembantu += 1;
            k.lapang += 1;
        }
    }
    for _ in 0..bantu {
        ADA.notify_one();
    }
    let r = catch_unwind(AssertUnwindSafe(f));
    kunci(&KUMPULAN).giliran.retain(|q| !Arc::ptr_eq(q, &p));
    let mut n = kunci(&p.kira);
    while n.jalan > 0 {
        n = p.siap.wait(n).unwrap_or_else(|e| e.into_inner());
    }
    // panik diteruskan ke pemanggil (ditangkap di sempadan JNI)
    if let Some(e) = r.err().or_else(|| n.panik.take()) {
        drop(n);
        resume_unwind(e);
    }
}

/// Jalankan `f(keadaan, giliran)` untuk setiap giliran; pulang keadaan setiap thread yang bekerja.
pub fn each<T: Send, S: Send>(
    items: impl Iterator<Item = T> + Send,
    init: impl Fn() -> S + Sync,
    f: impl Fn(&mut S, T) + Sync,
) -> Vec<S> {
    each_on(threads(), items, init, f)
}

/// Seperti `each` dengan `n` thread; 1 = terus dalam thread ini.
pub fn each_on<T: Send, S: Send>(
    n: usize,
    items: impl Iterator<Item = T> + Send,
    init: impl Fn() -> S + Sync,
    f: impl Fn(&mut S, T) + Sync,
) -> Vec<S> {
    let queue = Mutex::new(items);
    let hasil = Mutex::new(Vec::with_capacity(n));
    let work = || {
        let mut s = init();
        // kunci dilepaskan sebelum kerja dimulakan
        while let Some(t) = { queue.lock().ok().and_then(|mut q| q.next()) } {
            f(&mut s, t);
        }
        kunci(&hasil).push(s);
    };
    if n <= 1 { work() } else { serentak(n - 1, &work) }
    hasil.into_inner().unwrap_or_else(|e| e.into_inner())
}

/// `f(keadaan, y, baris)` untuk setiap baris selebar `w` dalam `out`.
pub fn rows<P: Send, S: Send>(
    out: &mut [P],
    w: usize,
    init: impl Fn() -> S + Sync,
    f: impl Fn(&mut S, usize, &mut [P]) + Sync,
) -> Vec<S> {
    rows_on(threads(), out, w, init, f)
}

pub fn rows_on<P: Send, S: Send>(
    n: usize,
    out: &mut [P],
    w: usize,
    init: impl Fn() -> S + Sync,
    f: impl Fn(&mut S, usize, &mut [P]) + Sync,
) -> Vec<S> {
    each_on(n, out.chunks_mut(w * BAND).enumerate(), init, |s, (b, band)| {
        for (i, row) in band.chunks_exact_mut(w).enumerate() {
            f(s, b * BAND + i, row);
        }
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn semua_baris_sekali_walaupun_bersarang_dan_serentak() {
        std::thread::scope(|s| {
            for t in 0..6u32 {
                s.spawn(move || {
                    for pusingan in 0..300u32 {
                        let mut v = vec![0u32; 64 * 50];
                        let kira = rows_on(5, &mut v, 50, || 0usize, |n, y, r| {
                            *n += 1;
                            let mut dalam = [0u32; 40];
                            rows_on(3, &mut dalam, 1, || (), |_, i, o| o[0] = i as u32);
                            r.iter_mut().for_each(|o| *o += y as u32 + t + pusingan + dalam.iter().sum::<u32>());
                        });
                        assert_eq!(kira.iter().sum::<usize>(), 64);
                        assert!(v.chunks(50).enumerate().all(|(y, r)| r.iter().all(|&o| o == y as u32 + t + pusingan + 780)));
                    }
                });
            }
        });
        assert!(kunci(&KUMPULAN).pembantu <= threads());
    }

    #[test]
    fn panik_sampai_ke_pemanggil_dan_kumpulan_kekal_hidup() {
        for i in 0..50 {
            let r = catch_unwind(|| each_on(4, 0..64, || (), |_, x| assert!(x != i, "sengaja")));
            assert!(r.is_err());
            assert_eq!(each_on(4, 0..64, || 0, |n, x| *n += x).iter().sum::<i32>(), 2016);
        }
    }
}
