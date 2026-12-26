//! Ujian emulator, tidak masuk ROM.
//!
//!     adpf-client adpf [saat]   sesi melalui API awam libandroid: laluan sebenar app dan HWUI
//!                               (libandroid -> system_server -> HAL, dan FMQ jika disokong).
//!                               [saat]: terus melapor selama itu (untuk ujian klien dibunuh)
//!     adpf-client ext           IPowerExt pada binder servis, seperti yang dibuat HAL thermal
#[cfg(target_os = "android")]
fn main() {
    let a: Vec<String> = std::env::args().collect();
    match a.get(1).map(String::as_str) {
        Some("ext") => android::ext(),
        _ => android::adpf(a.get(2).and_then(|a| a.parse().ok()).unwrap_or(0)),
    }
    println!("klien selesai");
}

#[cfg(target_os = "android")]
mod android {
    use std::ffi::{c_char, c_void, CStr};
    use std::time::Duration;
    type P = *mut c_void;

    macro_rules! sym {
        ($lib:expr, $n:literal, $t:ty) => {{
            // SAFETY: tandatangan disalin dari pengepala NDK/platform.
            unsafe {
                let p = libc::dlsym($lib, concat!($n, "\0").as_ptr().cast());
                assert!(!p.is_null(), $n);
                std::mem::transmute::<P, $t>(p)
            }
        }};
    }

    fn open(n: &CStr) -> P {
        let l = unsafe { libc::dlopen(n.as_ptr(), libc::RTLD_NOW) };
        assert!(!l.is_null(), "{n:?}");
        l
    }

    pub fn adpf(hold: u64) {
        let l = open(c"libandroid.so");
        let manager = sym!(l, "APerformanceHint_getManager", unsafe extern "C" fn() -> P);
        let rate = sym!(l, "APerformanceHint_getPreferredUpdateRateNanos", unsafe extern "C" fn(P) -> i64);
        let create = sym!(l, "APerformanceHint_createSession", unsafe extern "C" fn(P, *const i32, usize, i64) -> P);
        let target = sym!(l, "APerformanceHint_updateTargetWorkDuration", unsafe extern "C" fn(P, i64) -> i32);
        let report = sym!(l, "APerformanceHint_reportActualWorkDuration", unsafe extern "C" fn(P, i64) -> i32);
        let threads = sym!(l, "APerformanceHint_setThreads", unsafe extern "C" fn(P, *const i32, usize) -> i32);
        let close = sym!(l, "APerformanceHint_closeSession", unsafe extern "C" fn(P));
        let sleep = |ms| std::thread::sleep(Duration::from_millis(ms));
        unsafe {
            let m = manager();
            let tid = libc::gettid();
            println!("kadar {}", rate(m));
            let s = create(m, &tid, 1, 16_666_666);
            assert!(!s.is_null(), "sesi tidak dicipta");
            sleep(500); // saluran FMQ dicipta secara tak segerak
            assert_eq!(target(s, 8_000_000), 0, "target");
            // kerja melebihi sasaran: uclamp.min mesti naik
            for n in 0..60 {
                assert_eq!(report(s, 20_000_000 + n), 0, "report");
                sleep(30);
            }
            println!("uclamp.min {}", uclamp_min(tid));
            assert_eq!(threads(s, &tid, 1), 0, "setThreads");
            for _ in 0..10 + hold * 5 {
                report(s, 20_000_000);
                sleep(200);
            }
            close(s);
            sleep(200);
            println!("uclamp.min selepas tutup {}", uclamp_min(tid));
        }
    }

    fn uclamp_min(tid: i32) -> i64 {
        let mut a = [0u32; 14];
        // SAFETY: penimbal 56 bait, saiz sched_attr versi 1.
        match unsafe { libc::syscall(libc::SYS_sched_getattr, tid, a.as_mut_ptr(), 56, 0) } {
            0 => a[12] as i64,
            _ => -1,
        }
    }

    extern "C" fn create(_: P) -> P {
        std::ptr::null_mut()
    }
    extern "C" fn destroy(_: P) {}
    extern "C" fn transact(_: P, _: u32, _: P, _: P) -> i32 {
        0
    }

    pub fn ext() {
        let l = open(c"libbinder_ndk.so");
        type Status = unsafe extern "C" fn(P, *mut i32) -> i32;
        let get = sym!(l, "AServiceManager_checkService", unsafe extern "C" fn(*const c_char) -> P);
        let extension = sym!(l, "AIBinder_getExtension", unsafe extern "C" fn(P, *mut P) -> i32);
        #[allow(clippy::type_complexity)]
        let define = sym!(l, "AIBinder_Class_define", unsafe extern "C" fn(*const c_char, extern "C" fn(P) -> P, extern "C" fn(P), extern "C" fn(P, u32, P, P) -> i32) -> P);
        let associate = sym!(l, "AIBinder_associateClass", unsafe extern "C" fn(P, P) -> bool);
        let prepare = sym!(l, "AIBinder_prepareTransaction", unsafe extern "C" fn(P, *mut P) -> i32);
        let call = sym!(l, "AIBinder_transact", unsafe extern "C" fn(P, u32, *mut P, *mut P, u32) -> i32);
        let put_str = sym!(l, "AParcel_writeString", unsafe extern "C" fn(P, *const c_char, i32) -> i32);
        let put = sym!(l, "AParcel_writeInt32", unsafe extern "C" fn(P, i32) -> i32);
        let read = sym!(l, "AParcel_readInt32", Status);
        unsafe {
            let b = get(c"android.hardware.power.IPower/default".as_ptr());
            assert!(!b.is_null(), "IPower/default tiada");
            let mut e = std::ptr::null_mut();
            assert_eq!(extension(b, &mut e), 0, "getExtension");
            assert!(!e.is_null(), "tiada sambungan");
            let class = define(c"google.hardware.power.extension.pixel.IPowerExt".as_ptr(), create, destroy, transact);
            assert!(associate(e, class), "descriptor IPowerExt salah");
            let run = |code: u32, name: &str, arg: Option<i32>| {
                let (mut i, mut o, mut ex, mut v) = (std::ptr::null_mut(), std::ptr::null_mut(), -1, -1);
                assert_eq!(prepare(e, &mut i), 0);
                put_str(i, name.as_ptr().cast(), name.len() as i32);
                arg.map(|a| put(i, a));
                assert_eq!(call(e, code, &mut i, &mut o, 0), 0, "transaksi {code}");
                assert_eq!((read(o, &mut ex), ex), (0, 0), "status {code}");
                if arg.is_none() {
                    read(o, &mut v);
                }
                v
            };
            assert_eq!(run(2, "UJIAN_EXT", None), 1, "isModeSupported");
            assert_eq!(run(4, "tiada", None), 0, "isBoostSupported");
            run(1, "UJIAN_EXT", Some(1));
            run(3, "UJIAN_EXT", Some(300));
        }
    }
}

#[cfg(not(target_os = "android"))]
fn main() {}
