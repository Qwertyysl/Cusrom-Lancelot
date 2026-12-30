//! Muat pustaka yang dibina seperti libhardware: simbol HMI, id, dan open() tanpa HWC MediaTek mesti gagal dengan bersih.
use std::ffi::{c_char, c_int, c_void, CStr, CString};

#[test]
fn dimuat_seperti_libhardware() {
    let so = std::env::current_exe().unwrap().ancestors().map(|p| p.join("libcushwc.so")).find(|p| p.exists())
        .expect("jalankan `cargo build` dahulu");
    let so = CString::new(so.to_str().unwrap()).unwrap();
    unsafe {
        let h = libc::dlopen(so.as_ptr(), libc::RTLD_NOW);
        assert!(!h.is_null(), "{:?}", CStr::from_ptr(libc::dlerror()));
        let m = libc::dlsym(h, c"HMI".as_ptr()) as *mut u8;
        assert!(!m.is_null());
        assert_eq!(*(m as *const u32), u32::from_be_bytes(*b"HWMT"));
        assert_eq!(CStr::from_ptr(*(m.add(8) as *const *const c_char)), c"hwcomposer");
        *(m.add(40) as *mut *mut c_void) = h; // libhardware menulis dso
        let kaedah = *(m.add(32) as *const *const unsafe extern "C" fn(*const u8, *const c_char, *mut *mut c_void) -> c_int);
        let mut d = std::ptr::null_mut();
        assert_eq!((*kaedah)(m, c"composer".as_ptr(), &mut d), -libc::ENOENT);
        assert!(d.is_null());
    }
}
