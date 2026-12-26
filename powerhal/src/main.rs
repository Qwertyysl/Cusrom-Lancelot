//! android.hardware.power.IPower/default (v7) + IPowerExt, dalam Rust.
//!
//!     cusrom-power-service [--config <powerhint.json>] [--no-wait] [--idle <fail>]
//!
//! Keluar dengan kod 1 jika konfigurasi atau pendaftaran gagal; init kemudian boleh memulakan
//! HAL C++. `--no-wait` (ujian sahaja): jangan tunggu vendor.powerhal.init=1 sebelum menulis nod.
//! `--idle` (ujian sahaja): fail pengganti nod idle_state paparan.
#[cfg(target_os = "android")]
mod binder;
#[cfg(target_os = "android")]
mod service;

#[cfg(target_os = "android")]
fn log(m: &str) {
    use std::ffi::{c_char, CString};
    type Write = unsafe extern "C" fn(i32, *const c_char, *const c_char) -> i32;
    static W: std::sync::OnceLock<Option<Write>> = std::sync::OnceLock::new();
    let w = W.get_or_init(|| unsafe {
        let lib = libc::dlopen(c"liblog.so".as_ptr(), libc::RTLD_NOW);
        let p = if lib.is_null() { lib } else { libc::dlsym(lib, c"__android_log_write".as_ptr()) };
        // SAFETY: tandatangan __android_log_write dalam NDK.
        (!p.is_null()).then(|| std::mem::transmute::<*mut libc::c_void, Write>(p))
    });
    if let (Some(w), Ok(m)) = (w, CString::new(m)) {
        unsafe { w(4, c"cusrom-powerhal".as_ptr(), m.as_ptr()) };
    }
    eprintln!("{m}");
}

#[cfg(target_os = "android")]
fn fatal(m: &str) -> ! {
    log(&format!("BERHENTI: {m}"));
    // _exit: thread lain mungkin sedang memegang binder
    unsafe { libc::_exit(1) }
}

#[cfg(target_os = "android")]
fn main() {
    service::main()
}

#[cfg(not(target_os = "android"))]
fn main() {
    eprintln!("hanya untuk Android");
    std::process::exit(1);
}
