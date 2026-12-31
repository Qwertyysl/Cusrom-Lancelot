//! JNI pengurus fail. Kerja panjang berjalan pada thread Rust; Java meninjau `Rs.status`.
//! Laluan dihantar sebagai bait mentah (dipisah NUL), bukan UTF-8 ubah suai Java.
pub mod enjin;
pub mod zipselari;

use enjin::{Dasar, Kerja, RALAT};
use jni::objects::{JByteArray, JClass, JLongArray};
use jni::sys::{jboolean, jint, jlong};
use jni::JNIEnv;
use std::collections::HashMap;
use std::ffi::OsStr;
use std::os::unix::ffi::OsStrExt;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::PathBuf;
use std::sync::atomic::{AtomicI64, Ordering::*};
use std::sync::{Arc, Mutex, OnceLock};

/// Kerja dirujuk dengan nombor, bukan penunjuk: nombor lama hanya bermaksud "tiada".
fn semua() -> &'static Mutex<HashMap<i64, Arc<Kerja>>> {
    static S: OnceLock<Mutex<HashMap<i64, Arc<Kerja>>>> = OnceLock::new();
    S.get_or_init(Default::default)
}
fn ambil(id: jlong) -> Option<Arc<Kerja>> { semua().lock().ok()?.get(&id).cloned() }

fn laluan(env: &JNIEnv, a: &JByteArray) -> Vec<PathBuf> {
    env.convert_byte_array(a).unwrap_or_default().split(|&b| b == 0).filter(|s| !s.is_empty()).map(|s| PathBuf::from(OsStr::from_bytes(s))).collect()
}

fn mula(f: impl FnOnce(&Kerja) -> Result<(), enjin::Gagal> + Send + 'static) -> jlong {
    static N: AtomicI64 = AtomicI64::new(1);
    let k = Arc::new(Kerja::default());
    let id = N.fetch_add(1, Relaxed);
    let Ok(mut m) = semua().lock() else { return 0 };
    let t = k.clone();
    if std::thread::Builder::new().name("cusfail".into()).spawn(move || {
        if catch_unwind(AssertUnwindSafe(|| t.jalan(f))).is_err() { t.tahap.store(RALAT, SeqCst); }
    }).is_err() { return 0; }
    m.insert(id, k);
    id
}

/// apa: 0 salin, 1 pindah, 2 padam, 3 zip, 4 buka zip, 5 cari. Nilai pulangan: nombor kerja, 0 = gagal bermula.
#[no_mangle]
pub extern "system" fn Java_my_cusrom_files_Rs_mula(env: JNIEnv, _: JClass, apa: jint, dari: JByteArray, ke: JByteArray, pilih: jint) -> jlong {
    catch_unwind(AssertUnwindSafe(|| {
        let s = laluan(&env, &dari);
        let teks = env.convert_byte_array(&ke).unwrap_or_default();
        let t = PathBuf::from(OsStr::from_bytes(&teks));
        if s.is_empty() || (apa != 2 && teks.is_empty()) { return 0; }
        let d = match pilih { 1 => Dasar::Ganti, 2 => Dasar::Langkau, _ => Dasar::DuaDua };
        match apa {
            0 | 1 => mula(move |k| enjin::salin(k, &s, &t, d, apa == 1)),
            2 => mula(move |k| enjin::padam(k, &s)),
            3 => mula(move |k| enjin::zip(k, &s, &t)),
            4 => mula(move |k| enjin::unzip(k, &s[0], &t)),
            5 => mula(move |k| enjin::cari(k, &s, &String::from_utf8_lossy(&teks), pilih == 1, 3000)),
            _ => 0,
        }
    })).unwrap_or(0)
}

/// {tahap, bait, jumlah bait, fail, jumlah fail, gagal, dilangkau, ditemui, kekal}; false = kerja tiada.
#[no_mangle]
pub extern "system" fn Java_my_cusrom_files_Rs_status(env: JNIEnv, _: JClass, id: jlong, o: JLongArray) -> jboolean {
    let Some(k) = ambil(id) else { return 0 };
    let v = [k.tahap.load(SeqCst) as i64, k.bait.load(Relaxed) as i64, k.jumlah.load(Relaxed) as i64, k.fail.load(Relaxed) as i64,
        k.jumlah_fail.load(Relaxed) as i64, k.gagal.load(Relaxed) as i64, k.langkau.load(Relaxed) as i64, k.temui.load(Relaxed) as i64, k.kekal.load(Relaxed) as i64];
    env.set_long_array_region(&o, 0, &v).is_ok().into()
}

/// apa: 0 fail semasa, 1 ralat pertama, 2 hasil, 3 cara salin.
#[no_mangle]
pub extern "system" fn Java_my_cusrom_files_Rs_teks<'a>(env: JNIEnv<'a>, _: JClass, id: jlong, apa: jint) -> JByteArray<'a> {
    let v = ambil(id).and_then(|k| Some(match apa {
        0 => k.kini.lock().ok()?.clone().into_bytes(),
        1 => k.ralat.lock().ok()?.clone().into_bytes(),
        3 => ["-", "kernel", "baca/tulis"][k.cara.load(Relaxed).min(2) as usize].into(),
        _ => k.hasil.lock().ok()?.clone(),
    })).unwrap_or_default();
    env.byte_array_from_slice(&v).unwrap_or_default()
}

/// apa: 0 sambung, 1 jeda, 2 batal, 3 lupakan (kerja yang sudah tamat).
#[no_mangle]
pub extern "system" fn Java_my_cusrom_files_Rs_kawal(_: JNIEnv, _: JClass, id: jlong, apa: jint) {
    let Some(k) = ambil(id) else { return };
    match apa {
        0 | 1 => k.jeda.store(apa == 1, Relaxed),
        2 => k.batal.store(true, Relaxed),
        _ => { if let Ok(mut m) = semua().lock() { m.remove(&id); } }
    }
}

/// Isi folder sebagai rekod (lihat enjin::rekod); null = tidak boleh dibaca.
#[no_mangle]
pub extern "system" fn Java_my_cusrom_files_Rs_isi<'a>(env: JNIEnv<'a>, _: JClass, p: JByteArray, sorok: jboolean, susun: jint) -> JByteArray<'a> {
    catch_unwind(AssertUnwindSafe(|| {
        let p = laluan(&env, &p);
        enjin::isi(p.first()?, sorok != 0, susun as u8).ok().and_then(|v| env.byte_array_from_slice(&v).ok())
    })).ok().flatten().unwrap_or_default()
}

/// {item, fail, bait}: bait -1 = terlalu banyak untuk dikira.
#[no_mangle]
pub extern "system" fn Java_my_cusrom_files_Rs_ukur(env: JNIEnv, _: JClass, p: JByteArray, had: jint, o: JLongArray) -> jboolean {
    catch_unwind(AssertUnwindSafe(|| {
        let p = laluan(&env, &p);
        let (a, b, c) = enjin::ukur(p.first()?, had as usize);
        env.set_long_array_region(&o, 0, &[a, b, c]).ok()
    })).ok().flatten().is_some().into()
}
