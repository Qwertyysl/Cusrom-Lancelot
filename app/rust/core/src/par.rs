//! Pembahagian kerja baris imej kepada beberapa thread (baris diagih ikut giliran supaya teras
//! kecil dan besar sama-sama sibuk hingga habis).
use std::sync::Mutex;

/// Baris setiap giliran.
const BAND: usize = 16;

fn threads() -> usize {
    std::thread::available_parallelism().map_or(1, |n| n.get()).min(8)
}

/// Jalankan `f(keadaan, giliran)` untuk setiap giliran; pulang keadaan setiap thread.
pub fn each<T: Send, S: Send>(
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
    std::thread::scope(|sc| {
        let hs: Vec<_> = (0..threads()).map(|_| sc.spawn(work)).collect();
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
    each(out.chunks_mut(w * BAND).enumerate(), init, |s, (b, band)| {
        for (i, row) in band.chunks_exact_mut(w).enumerate() {
            f(s, b * BAND + i, row);
        }
    })
}
