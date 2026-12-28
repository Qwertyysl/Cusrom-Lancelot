//! JNI Kamera CusRom: HDR+, mod malam dan gaya warna (`my.cusrom.camera.Rs`).
//!
//! Setiap objek asli dimiliki oleh satu objek Java yang menggunakannya dari satu thread pada satu
//! masa dan membebaskannya sekali sahaja; pemegang 0 tidak pernah dihantar ke sini.
use cusrom_core::{grade::Grade, hdr::Hdr, night::Night, stack::Plane};
use jni::objects::{JByteArray, JByteBuffer, JClass, JIntArray};
use jni::sys::{jboolean, jdouble, jfloat, jint, jlong, jstring};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

/// Panik tidak boleh melintasi sempadan JNI: pulang nilai gagal, Java menggunakan laluannya sendiri.
fn guard<T>(fallback: T, f: impl FnOnce() -> T) -> T {
    catch_unwind(AssertUnwindSafe(f)).unwrap_or(fallback)
}

fn boxed<T>(v: Option<T>) -> jlong {
    v.map_or(0, |v| Box::into_raw(Box::new(v)) as jlong)
}

/// # Safety
/// `h` mesti pemegang jenis `T` yang masih hidup dan tidak digunakan serentak.
unsafe fn obj<'a, T>(h: jlong) -> &'a mut T {
    &mut *(h as *mut T)
}

fn ints(env: &JNIEnv, a: &JIntArray, n: usize) -> Option<Vec<i32>> {
    let mut v = vec![0i32; n];
    env.get_int_array_region(a, 0, &mut v).ok()?;
    Some(v)
}

/// Isi `n` integer pertama tatasusunan Java dengan hasil `f`.
fn fill(env: &JNIEnv, a: &JIntArray, n: usize, f: impl FnOnce(&mut [i32]) -> bool) -> bool {
    let mut v = vec![0i32; n];
    f(&mut v) && env.set_int_array_region(a, 0, &v).is_ok()
}

fn string(env: &JNIEnv, s: &str) -> jstring {
    env.new_string(s).map_or(std::ptr::null_mut(), |s| s.into_raw())
}

// ---------------------------------------------------------------------- HDR+

#[no_mangle]
pub extern "system" fn Java_my_cusrom_camera_Rs_hdrNew(_: JNIEnv, _: JClass, w: jint, h: jint) -> jlong {
    guard(0, || boxed(Hdr::new(w.max(0) as usize, h.max(0) as usize)))
}

#[no_mangle]
pub extern "system" fn Java_my_cusrom_camera_Rs_hdrFree(_: JNIEnv, _: JClass, h: jlong) {
    // SAFETY: lihat atas; Java menyifarkan pemegang selepas ini.
    guard((), || drop(unsafe { Box::from_raw(h as *mut Hdr) }))
}

/// `n` piksel (baris penuh, bermula di baris `y0`) ke dalam bingkai semasa.
#[no_mangle]
pub extern "system" fn Java_my_cusrom_camera_Rs_hdrRows(
    env: JNIEnv, _: JClass, h: jlong, y0: jint, px: JIntArray, n: jint,
) -> jboolean {
    guard(0, || {
        // SAFETY: lihat atas.
        let hdr = unsafe { obj::<Hdr>(h) };
        ints(&env, &px, n as usize).is_some_and(|v| hdr.rows(y0 as usize, &v)).into()
    })
}

#[no_mangle]
pub extern "system" fn Java_my_cusrom_camera_Rs_hdrAdd(_: JNIEnv, _: JClass, h: jlong) -> jboolean {
    // SAFETY: lihat atas.
    guard(0, || unsafe { obj::<Hdr>(h) }.add().into())
}

#[no_mangle]
pub extern "system" fn Java_my_cusrom_camera_Rs_hdrFinish(
    _: JNIEnv, _: JClass, h: jlong, ev: jdouble,
) -> jboolean {
    // SAFETY: lihat atas.
    guard(0, || unsafe { obj::<Hdr>(h) }.finish(ev).into())
}

#[no_mangle]
pub extern "system" fn Java_my_cusrom_camera_Rs_hdrRender(
    env: JNIEnv, _: JClass, h: jlong, y0: jint, out: JIntArray, n: jint,
) -> jboolean {
    guard(0, || {
        // SAFETY: lihat atas.
        let hdr = unsafe { obj::<Hdr>(h) };
        fill(&env, &out, n as usize, |v| hdr.render(y0 as usize, v)).into()
    })
}

/// Bingkai penuh terus dari Bitmap ARGB_8888 (tanpa salinan melalui int[]).
#[cfg(target_os = "android")]
#[no_mangle]
pub extern "system" fn Java_my_cusrom_camera_Rs_hdrFrame(
    env: JNIEnv, _: JClass, h: jlong, bitmap: jni::objects::JObject,
) -> jboolean {
    guard(0, || {
        let Some(mut b) = cusrom_bitmap::Pixels::lock(&env, &bitmap) else { return 0 };
        let row = b.row();
        // SAFETY: lihat atas.
        unsafe { obj::<Hdr>(h) }.frame(b.px(), row).into()
    })
}

/// Hasil penuh terus ke Bitmap ARGB_8888 bersaiz sama.
#[cfg(target_os = "android")]
#[no_mangle]
pub extern "system" fn Java_my_cusrom_camera_Rs_hdrRenderFrame(
    env: JNIEnv, _: JClass, h: jlong, bitmap: jni::objects::JObject,
) -> jboolean {
    guard(0, || {
        let Some(mut b) = cusrom_bitmap::Pixels::lock(&env, &bitmap) else { return 0 };
        let row = b.row();
        // SAFETY: lihat atas.
        unsafe { obj::<Hdr>(h) }.render_frame(b.px(), row).into()
    })
}

#[no_mangle]
pub extern "system" fn Java_my_cusrom_camera_Rs_hdrNote(env: JNIEnv, _: JClass, h: jlong) -> jstring {
    // SAFETY: lihat atas.
    guard(std::ptr::null_mut(), || string(&env, &unsafe { obj::<Hdr>(h) }.note()))
}

// ---------------------------------------------------------------------- malam

#[no_mangle]
pub extern "system" fn Java_my_cusrom_camera_Rs_nightNew(_: JNIEnv, _: JClass, w: jint, h: jint) -> jlong {
    guard(0, || boxed(Night::new(w.max(0) as usize, h.max(0) as usize)))
}

#[no_mangle]
pub extern "system" fn Java_my_cusrom_camera_Rs_nightFree(_: JNIEnv, _: JClass, h: jlong) {
    // SAFETY: lihat atas; Java menyifarkan pemegang selepas ini.
    guard((), || drop(unsafe { Box::from_raw(h as *mut Night) }))
}

/// Satah Image: penimbal terus, jarak baris (`rs`) dan jarak piksel (`ps`).
#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_my_cusrom_camera_Rs_nightAdd(
    env: JNIEnv, _: JClass, h: jlong,
    y: JByteBuffer, yrs: jint, yps: jint,
    u: JByteBuffer, urs: jint, ups: jint,
    v: JByteBuffer, vrs: jint, vps: jint,
) -> jboolean {
    guard(0, || {
        let plane = |b: &JByteBuffer, rs: jint, ps: jint| {
            let p = env.get_direct_buffer_address(b).ok()?;
            let n = env.get_direct_buffer_capacity(b).ok()?;
            // SAFETY: Image kekal terbuka (dan penimbalnya sah) sepanjang panggilan ini.
            let data = unsafe { std::slice::from_raw_parts(p, n) };
            Some(Plane { data, rs: usize::try_from(rs).ok()?, ps: usize::try_from(ps).ok()? })
        };
        let (Some(y), Some(u), Some(v)) = (plane(&y, yrs, yps), plane(&u, urs, ups), plane(&v, vrs, vps))
        else {
            return 0;
        };
        // SAFETY: lihat atas.
        unsafe { obj::<Night>(h) }.add(y, u, v).into()
    })
}

#[no_mangle]
pub extern "system" fn Java_my_cusrom_camera_Rs_nightFinish(
    _: JNIEnv, _: JClass, h: jlong, lift: jfloat,
) -> jboolean {
    // SAFETY: lihat atas.
    guard(0, || unsafe { obj::<Night>(h) }.finish(lift).into())
}

#[no_mangle]
pub extern "system" fn Java_my_cusrom_camera_Rs_nightRender(
    env: JNIEnv, _: JClass, h: jlong, y0: jint, out: JIntArray, n: jint,
) -> jboolean {
    guard(0, || {
        // SAFETY: lihat atas.
        let night = unsafe { obj::<Night>(h) };
        fill(&env, &out, n as usize, |v| night.render(y0 as usize, v)).into()
    })
}

#[no_mangle]
pub extern "system" fn Java_my_cusrom_camera_Rs_nightNote(env: JNIEnv, _: JClass, h: jlong) -> jstring {
    // SAFETY: lihat atas.
    guard(std::ptr::null_mut(), || string(&env, unsafe { obj::<Night>(h) }.note()))
}

// ---------------------------------------------------------------------- gaya warna

/// `lut` null = tiada gaya; `small` null = tiada halasi.
#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_my_cusrom_camera_Rs_gradeNew(
    env: JNIEnv, _: JClass, w: jint, lut: JByteArray, mix: jfloat, grain: jfloat,
    small: JIntArray, sw: jint, sh: jint, hal: jfloat,
) -> jlong {
    guard(0, || {
        let lut = if lut.is_null() {
            None
        } else {
            let Ok(l) = env.convert_byte_array(&lut) else { return 0 };
            Some(l)
        };
        let (sw, sh) = (sw.max(0) as usize, sh.max(0) as usize);
        let small = if small.is_null() {
            None
        } else {
            let Some(s) = ints(&env, &small, sw * sh) else { return 0 };
            Some(s)
        };
        boxed(Grade::new(
            w.max(0) as usize,
            lut.as_deref(),
            mix,
            grain,
            small.as_deref().map(|s| (s, sw, sh, hal)),
        ))
    })
}

#[no_mangle]
pub extern "system" fn Java_my_cusrom_camera_Rs_gradeFree(_: JNIEnv, _: JClass, h: jlong) {
    // SAFETY: lihat atas; Java menyifarkan pemegang selepas ini.
    guard((), || drop(unsafe { Box::from_raw(h as *mut Grade) }))
}

#[no_mangle]
pub extern "system" fn Java_my_cusrom_camera_Rs_gradeRows(
    env: JNIEnv, _: JClass, h: jlong, y0: jint, px: JIntArray, n: jint,
) -> jboolean {
    guard(0, || {
        // SAFETY: lihat atas.
        let g = unsafe { obj::<Grade>(h) };
        let Some(mut v) = ints(&env, &px, n as usize) else { return 0 };
        (g.rows(y0 as usize, &mut v) && env.set_int_array_region(&px, 0, &v).is_ok()).into()
    })
}
