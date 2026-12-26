//! Logik power HAL tanpa kebergantungan binder, supaya boleh diuji di luar Android.
//!
//! Tingkah laku mengikut `power-libperfmgr` LineageOS (Apache-2.0) untuk ciri yang dipakai oleh
//! powerhint.json lancelot. Konfigurasi yang meminta ciri lain ditolak semasa mula, bukan diabaikan.
pub mod config;
pub mod fmq;
pub mod hints;
pub mod interaction;
pub mod sessions;

/// CLOCK_MONOTONIC dalam ns, jam yang sama dengan std::chrono::steady_clock.
pub fn now() -> i64 {
    let mut t = libc::timespec { tv_sec: 0, tv_nsec: 0 };
    // SAFETY: `t` sah untuk ditulis.
    unsafe { libc::clock_gettime(libc::CLOCK_MONOTONIC, &mut t) };
    t.tv_sec as i64 * 1_000_000_000 + t.tv_nsec as i64
}
