//! Enjin launcher CusRom. Semua panggilan datang daripada thread UI; enjin di sebalik satu kunci supaya kerja latar (ikon, simpan) selamat.
pub mod cari;
pub mod enjin;
pub mod ikon;
pub mod pegas;
pub mod susun;

use enjin::Enjin;
use jni::objects::{JByteArray, JClass, JFloatArray, JObject};
use jni::sys::{jboolean, jdouble, jfloat, jint};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::PathBuf;
use std::sync::{Mutex, OnceLock};

fn dengan<T: Default>(f: impl FnOnce(&mut Enjin) -> T) -> T {
    static E: OnceLock<Mutex<Enjin>> = OnceLock::new();
    catch_unwind(AssertUnwindSafe(|| f(&mut E.get_or_init(Default::default).lock().unwrap_or_else(|p| p.into_inner())))).unwrap_or_default()
}
fn teks(env: &JNIEnv, a: &JByteArray) -> String { String::from_utf8_lossy(&env.convert_byte_array(a).unwrap_or_default()).into_owned() }
fn bait<'a>(env: &JNIEnv<'a>, s: &[u8]) -> JByteArray<'a> { env.byte_array_from_slice(s).unwrap_or_default() }

/// Muat susunan tersimpan; tiada atau rosak = susunan lalai (nama dua folder pertama dalam `nama`, dipisah baris).
#[no_mangle]
pub extern "system" fn Java_my_cusrom_launcher_Rs_mula(env: JNIEnv, _: JClass, fail: JByteArray, apps: JByteArray, nama: JByteArray) {
    let (fail, apps, nama) = (PathBuf::from(teks(&env, &fail)), teks(&env, &apps), teks(&env, &nama));
    dengan(|e| {
        let s = std::fs::read_to_string(&fail).ok().and_then(|s| susun::Susun::baca(&s));
        let baharu = s.is_none();
        if let Some(s) = s { e.s = s; }
        e.pasang_apps(&apps);
        if baharu { let mut n = nama.lines(); e.s = susun::Susun::lalai(&e.apps, n.next().unwrap_or(""), n.next().unwrap_or("")); e.kotor = true; }
    })
}
/// Senarai app semasa. `pasti` bukan kosong: kunci app yang benar-benar dinyahpasang dan perlu dibuang daripada susunan.
#[no_mangle]
pub extern "system" fn Java_my_cusrom_launcher_Rs_apps(env: JNIEnv, _: JClass, apps: JByteArray, pakej: JByteArray) {
    let (apps, pakej) = (teks(&env, &apps), teks(&env, &pakej));
    dengan(|e| {
        if !pakej.is_empty() { let p = format!("{pakej}/"); e.s.buang(|k| k.starts_with(&p)); e.kotor = true; }
        e.pasang_apps(&apps);
    })
}
#[no_mangle]
pub extern "system" fn Java_my_cusrom_launcher_Rs_saiz(_: JNIEnv, _: JClass, w: jfloat, h: jfloat, ki: jfloat, at: jfloat, ka: jfloat, ba: jfloat, ime: jfloat, tenang: jboolean) {
    dengan(|e| { e.saiz(w, h, [ki, at, ka, ba]); e.ime = ime; e.tanpa_gerak(tenang != 0); })
}
#[no_mangle]
pub extern "system" fn Java_my_cusrom_launcher_Rs_keadaan(_: JNIEnv, _: JClass, media: jboolean, main: jboolean, bateri: jfloat, penggera: jboolean) {
    dengan(|e| { e.media = media != 0; e.main = main != 0; e.bateri = bateri; e.penggera = penggera != 0; })
}
#[no_mangle]
pub extern "system" fn Java_my_cusrom_launcher_Rs_sentuh(_: JNIEnv, _: JClass, aksi: jint, x: jfloat, y: jfloat, t: jdouble) { dengan(|e| e.sentuh(aksi, x, y, t)) }

/// Isi `o`; pulangan: bilangan nombor, negatif tolak 1 jika masih bergerak. Tatasusunan kecil: isi yang muat, Java membesarkan dan memanggil semula.
#[no_mangle]
pub extern "system" fn Java_my_cusrom_launcher_Rs_bingkai(env: JNIEnv, _: JClass, t: jdouble, o: JFloatArray) -> jint {
    dengan(|e| {
        let hidup = e.bingkai(t);
        let n = e.k.len();
        if env.get_array_length(&o).unwrap_or(0) as usize >= n { let _ = env.set_float_array_region(&o, 0, &e.k); }
        if hidup { -(n as jint) - 1 } else { n as jint }
    })
}
/// Peristiwa untuk Java: setiap rekod "kod \x1f hujah \x1e".
#[no_mangle]
pub extern "system" fn Java_my_cusrom_launcher_Rs_peristiwa<'a>(env: JNIEnv<'a>, _: JClass) -> JByteArray<'a> {
    let s = dengan(|e| e.keluar.drain(..).fold(String::new(), |o, (k, h)| o + &format!("{k}\x1f{h}\x1e")));
    if s.is_empty() { JByteArray::default() } else { bait(&env, s.as_bytes()) }
}
#[no_mangle]
pub extern "system" fn Java_my_cusrom_launcher_Rs_kembali(_: JNIEnv, _: JClass, home: jboolean) -> jboolean { dengan(|e| e.kembali(home != 0)).into() }
/// apa: 0 skrin utama kelihatan, 1 tersorok, 2 Enter dalam carian.
#[no_mangle]
pub extern "system" fn Java_my_cusrom_launcher_Rs_tanda(_: JNIEnv, _: JClass, apa: jint) { dengan(|e| match apa { 0 => e.masuk(), 1 => e.sorok(), _ => e.cari_enter() }) }
#[no_mangle]
pub extern "system" fn Java_my_cusrom_launcher_Rs_cari(env: JNIEnv, _: JClass, q: JByteArray) { let q = teks(&env, &q); dengan(|e| e.teks_cari(&q)) }
/// `nama` null: baca nama folder; selain itu, tukar.
#[no_mangle]
pub extern "system" fn Java_my_cusrom_launcher_Rs_folder<'a>(env: JNIEnv<'a>, _: JClass, id: jint, nama: JByteArray) -> JByteArray<'a> {
    let baru = (!nama.is_null()).then(|| teks(&env, &nama));
    let s = dengan(|e| { if let Some(n) = &baru { e.nama_folder(id as u32, n); } e.s.folder(id as u32).map(|f| f.nama.clone()).unwrap_or_default() });
    bait(&env, s.as_bytes())
}
/// {bentuk, tema, kotor}
#[no_mangle]
pub extern "system" fn Java_my_cusrom_launcher_Rs_tetapan(_: JNIEnv, _: JClass) -> jint { dengan(|e| e.s.tet.bentuk as jint | (e.s.tet.tema as jint) << 4 | (e.kotor as jint) << 8) }
/// Dipanggil dari thread latar. Teks disediakan di bawah kunci, tulisan ke storan di luarnya.
#[no_mangle]
pub extern "system" fn Java_my_cusrom_launcher_Rs_simpan(env: JNIEnv, _: JClass, fail: JByteArray) -> jboolean {
    let p = PathBuf::from(teks(&env, &fail));
    let s = dengan(|e| { e.kotor = false; e.s.tulis() });
    let ok = susun::Susun::simpan(&s, &p).is_ok();
    if !ok { dengan(|e| e.kotor = true); }
    ok.into()
}
/// Kawasan sentuhan untuk pembaca skrin: {x, y, w, h, teks} setiap satu, tertib bawah ke atas.
#[no_mangle]
pub extern "system" fn Java_my_cusrom_launcher_Rs_kawasan<'a>(env: JNIEnv<'a>, _: JClass) -> JFloatArray<'a> {
    let v = dengan(|e| {
        // kawasan di bawah lembaran penuh tidak boleh disentuh
        let mula = e.hit.iter().rposition(|h| h.r.x <= 0.0 && h.r.y <= 0.0 && h.r.w > 200.0 && h.r.h > 200.0).unwrap_or(0);
        e.hit[mula..].iter().filter(|h| h.teks != 0 && h.r.h > 1.0).flat_map(|h| [h.r.x, h.r.y, h.r.w, h.r.h, h.teks as f32]).collect::<Vec<f32>>()
    });
    let Ok(a) = env.new_float_array(v.len() as i32) else { return JFloatArray::default() };
    let _ = env.set_float_array_region(&a, 0, &v);
    a
}
/// Potong ikon ke bentuknya. Bitmap RGBA_8888 segi empat sama.
#[no_mangle]
pub extern "system" fn Java_my_cusrom_launcher_Rs_ikon(env: JNIEnv, _: JClass, bitmap: JObject, bentuk: jint) -> jboolean {
    #[cfg(target_os = "android")]
    return catch_unwind(AssertUnwindSafe(|| {
        let mut p = cusrom_bitmap::Pixels::lock(&env, &bitmap)?;
        let (n, l) = (p.info.width as usize, p.row());
        if n == 0 || p.info.height as usize != n { return None; }
        ikon::topeng(p.px(), n, l, bentuk as u8);
        Some(())
    })).ok().flatten().is_some().into();
    #[cfg(not(target_os = "android"))]
    { let _ = (env, bitmap, bentuk); 0 }
}
/// Warna plat untuk ikon lama (ARGB).
#[no_mangle]
pub extern "system" fn Java_my_cusrom_launcher_Rs_plat(env: JNIEnv, _: JClass, bitmap: JObject) -> jint {
    #[cfg(target_os = "android")]
    return catch_unwind(AssertUnwindSafe(|| {
        let mut p = cusrom_bitmap::Pixels::lock(&env, &bitmap)?;
        let (n, l) = (p.info.width.min(p.info.height) as usize, p.row());
        let [r, g, b] = ikon::plat(p.px(), n, l);
        Some(i32::from_be_bytes([255, r, g, b]))
    })).ok().flatten().unwrap_or(-1);
    #[cfg(not(target_os = "android"))]
    { let _ = (env, bitmap); -1 }
}
