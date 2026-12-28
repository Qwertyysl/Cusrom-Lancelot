//! Pembahagian kerja baris imej kepada beberapa thread (baris diagih ikut giliran supaya teras
//! kecil dan besar sama-sama sibuk hingga habis).
use std::sync::Mutex;

/// Baris setiap giliran.
const BAND: usize = 16;

fn threads() -> usize {
    std::thread::available_parallelism().map_or(1, |n| n.get()).min(8)
}

/// Bilangan thread yang berbaloi untuk `kerja` operasi: memulakan thread memakan puluhan mikrosaat, jadi kerja
/// kecil siap lebih cepat dalam thread pemanggil.
pub fn berbaloi(kerja: usize) -> usize {
    (kerja / 250_000).clamp(1, threads())
}

/// Jalankan `f(keadaan, giliran)` untuk setiap giliran; pulang keadaan setiap thread.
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
    let work = || {
        let mut s = init();
        loop {
            // kunci dilepaskan sebelum kerja dimulakan
            let item = queue.lock().ok().and_then(|mut q| q.next());
            match item {
                Some(t) => f(&mut s, t),
                None => return s,
            }
        }
    };
    if n <= 1 {
        return vec![work()];
    }
    std::thread::scope(|sc| {
        let hs: Vec<_> = (0..n).map(|_| sc.spawn(work)).collect();
        // panik dalam thread pekerja diteruskan ke pemanggil (ditangkap di sempadan JNI)
        hs.into_iter()
            .map(|h| h.join().unwrap_or_else(|e| std::panic::resume_unwind(e)))
            .collect()
    })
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
