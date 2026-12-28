//! JNI enjin muat turun ROM (`com.android.server.cusrom.MuatRust`). Semua kod ini berjalan dalam system_server:
//! panik ditangkap di setiap pintu masuk dan setiap thread, dan Java sahaja yang memanggil (tiada panggilan balik).
pub mod enjin;

use enjin::Enjin;
use jni::objects::{JClass, JString};
use jni::sys::{jint, jlong, jlongArray, jstring};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::Arc;

fn guard<T>(fallback: T, f: impl FnOnce() -> T) -> T {
    catch_unwind(AssertUnwindSafe(f)).unwrap_or(fallback)
}

/// # Safety
/// `h` mesti pemegang dari `mula` yang belum dibebaskan (ChunkDownloader mengunci setiap panggilan).
unsafe fn enjin<'a>(h: jlong) -> &'a Arc<Enjin> {
    &*(h as *const Arc<Enjin>)
}

fn teks(env: &JNIEnv, s: String) -> jstring {
    env.new_string(s).map_or(std::ptr::null_mut(), |s| s.into_raw())
}

/// Mulakan muat turun di latar; 0 = gagal bermula.
#[no_mangle]
pub extern "system" fn Java_com_android_server_cusrom_MuatRust_mula(
    mut env: JNIEnv, _: JClass, url: JString, tmp: JString, parts: JString, size: jlong, span_wait: jlong,
) -> jlong {
    guard(0, || {
        let mut t = |s: &JString| env.get_string(s).ok().map(String::from);
        let (Some(u), Some(f), Some(p)) = (t(&url), t(&tmp), t(&parts)) else { return 0 };
        if size <= 0 {
            return 0;
        }
        let e = Arc::new(Enjin::new(u, f.into(), p.into(), size as u64, span_wait.max(0) as u64));
        let own = e.clone();
        match std::thread::Builder::new().name("cusrom-ota".into()).spawn(move || own.jalan()) {
            Ok(_) => Box::into_raw(Box::new(e)) as jlong,
            Err(_) => 0,
        }
    })
}

/// [tamat (0/1), siap, bait/s, sambungan aktif, nombor kemas kini]
#[no_mangle]
pub extern "system" fn Java_com_android_server_cusrom_MuatRust_keadaan(env: JNIEnv, _: JClass, h: jlong) -> jlongArray {
    guard(std::ptr::null_mut(), || {
        // SAFETY: lihat `enjin`.
        let v = unsafe { enjin(h) }.keadaan().map(|x| x as jlong);
        let Ok(a) = env.new_long_array(v.len() as jint) else { return std::ptr::null_mut() };
        match env.set_long_array_region(&a, 0, &v) {
            Ok(()) => a.into_raw(),
            Err(_) => std::ptr::null_mut(),
        }
    })
}

/// Baris log sejak panggilan lepas, dipisah '\n'; huruf pertama 'i' atau 'w'.
#[no_mangle]
pub extern "system" fn Java_com_android_server_cusrom_MuatRust_log(env: JNIEnv, _: JClass, h: jlong) -> jstring {
    // SAFETY: lihat `enjin`.
    guard(std::ptr::null_mut(), || teks(&env, unsafe { enjin(h) }.ambil_log()))
}

#[no_mangle]
pub extern "system" fn Java_com_android_server_cusrom_MuatRust_gambaran(env: JNIEnv, _: JClass, h: jlong) -> jstring {
    // SAFETY: lihat `enjin`.
    guard(std::ptr::null_mut(), || teks(&env, unsafe { enjin(h) }.gambaran()))
}

/// Keputusan selepas tamat: "" = siap atau dibatalkan, "!…" = enjin tidak boleh dipakai (Java ambil alih), lain = ralat.
#[no_mangle]
pub extern "system" fn Java_com_android_server_cusrom_MuatRust_hasil(env: JNIEnv, _: JClass, h: jlong) -> jstring {
    // SAFETY: lihat `enjin`.
    guard(std::ptr::null_mut(), || teks(&env, unsafe { enjin(h) }.hasil()))
}

#[no_mangle]
pub extern "system" fn Java_com_android_server_cusrom_MuatRust_batal(_: JNIEnv, _: JClass, h: jlong) {
    // SAFETY: lihat `enjin`.
    guard((), || unsafe { enjin(h) }.batal())
}

/// Lepaskan pemegang. Thread yang masih berjalan memegang Arc sendiri.
#[no_mangle]
pub extern "system" fn Java_com_android_server_cusrom_MuatRust_lepas(_: JNIEnv, _: JClass, h: jlong) {
    // SAFETY: Java memanggilnya sekali sahaja, selepas panggilan terakhir yang lain.
    guard((), || drop(unsafe { Box::from_raw(h as *mut Arc<Enjin>) }))
}
