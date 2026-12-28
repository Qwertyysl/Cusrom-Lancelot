//! JNI Assistant CusRom: kerja piksel imbasan muka (`my.cusrom.assistant.face.Rs`) dan objek foto skrin kunci
//! (`my.cusrom.assistant.lock.Subjek`).
//!
//! Panik tidak melintasi sempadan JNI: nilai gagal dipulangkan dan Java menggunakan kodnya sendiri.
use cusrom_core::face;
use jni::objects::{JByteBuffer, JClass, JFloatArray, JIntArray, ReleaseMode};
use jni::sys::{jboolean, jfloat, jint};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

fn guard<T>(fallback: T, f: impl FnOnce() -> Option<T>) -> T {
    catch_unwind(AssertUnwindSafe(f)).ok().flatten().unwrap_or(fallback)
}

/// Satah Y (penimbal terus, `len` bait) -> `out` ARGB kelabu tegak.
#[no_mangle]
pub extern "system" fn Java_my_cusrom_assistant_face_Rs_upright(
    mut env: JNIEnv, _: JClass, buf: JByteBuffer, stride: jint, step: jint, w: jint, h: jint, rot: jint, out: JIntArray,
) -> jboolean {
    guard(0, || {
        let ptr = env.get_direct_buffer_address(&buf).ok()?;
        let len = env.get_direct_buffer_capacity(&buf).ok()?;
        // SAFETY: penimbal terus sah selagi `buf` hidup; Java memegang Image sepanjang panggilan.
        let y = unsafe { std::slice::from_raw_parts(ptr, len) };
        // SAFETY: tiada panggilan JNI lain sehingga tatasusunan kritikal dilepaskan.
        let mut o = unsafe { env.get_array_elements_critical(&out, ReleaseMode::CopyBack) }.ok()?;
        Some(face::upright(y, stride as usize, step as usize, w as usize, h as usize, rot, &mut o).into())
    })
}

/// Ciri kawasan muka ke `out` (face::FEAT nilai).
#[no_mangle]
pub extern "system" fn Java_my_cusrom_assistant_face_Rs_features(
    mut env: JNIEnv, _: JClass, px: JIntArray, w: jint, h: jint, left: jfloat, top: jfloat, side: jfloat, out: JFloatArray,
) -> jboolean {
    guard(0, || {
        let f = {
            // SAFETY: tiada panggilan JNI lain dalam skop ini.
            let p = unsafe { env.get_array_elements_critical(&px, ReleaseMode::NoCopyBack) }.ok()?;
            face::features(&p, w as usize, h as usize, left, top, side)?
        };
        env.set_float_array_region(&out, 0, &f).ok()?;
        Some(1)
    })
}

/// Bitmap Android hanya wujud pada peranti; ujian hos (parity) memautkan krat ini tanpa libjnigraphics.
#[cfg(target_os = "android")]
mod kunci {
    use super::guard;
    use cusrom_bitmap::Pixels;
    use cusrom_core::{cutout, subject};
    use jni::objects::{JByteArray, JClass, JObject};
    use jni::sys::{jboolean, jint};
    use jni::JNIEnv;
    use std::sync::atomic::{AtomicI32, Ordering};

    /// Giliran pengesanan terbaharu; yang lebih lama berhenti.
    static KINI: AtomicI32 = AtomicI32::new(0);

    #[no_mangle]
    pub extern "system" fn Java_my_cusrom_assistant_lock_Subjek_kini(_: JNIEnv, _: JClass, giliran: jint) {
        KINI.fetch_max(giliran, Ordering::Relaxed);
    }

    /// `src` RGBA -> `mask` (lebar x tinggi bait): subjek gambar, tepi sudah dikemaskan.
    /// 1 = ada, 0 = tiada subjek, -1 = gagal atau dibatalkan (hasil tidak boleh disimpan).
    #[no_mangle]
    pub extern "system" fn Java_my_cusrom_assistant_lock_Subjek_detect(
        env: JNIEnv, _: JClass, model: JByteArray, src: JObject, mask: JByteArray, giliran: jint,
    ) -> jint {
        guard(-1, || {
            let net = subject::Net::parse(&env.convert_byte_array(&model).ok()?)?.boleh_batal(&KINI, giliran);
            let m = {
                let s = Pixels::lock(&env, &src)?;
                // SAFETY: stride * tinggi bait dikunci selagi `s` hidup.
                let px = unsafe { std::slice::from_raw_parts(s.ptr, s.len()) };
                let (w, h, stride) = (s.info.width as usize, s.info.height as usize, s.info.stride as usize);
                cutout::find(&net, px, w, h, stride)
            };
            if net.dibatal() {
                return None;
            }
            let Some(m) = m else { return Some(0) };
            if env.get_array_length(&mask).ok()? as usize != m.len() {
                return None;
            }
            // SAFETY: i8 dan u8 sama susun atur.
            let m = unsafe { std::slice::from_raw_parts(m.as_ptr().cast::<i8>(), m.len()) };
            env.set_byte_array_region(&mask, 0, m).ok()?;
            Some(1)
        })
    }

    /// Latar disambung ke atas foto (skrin kunci): `out` selebar foto, setinggi ruang tambahan.
    #[no_mangle]
    pub extern "system" fn Java_my_cusrom_assistant_lock_Subjek_above(env: JNIEnv, _: JClass, photo: JObject, mask: JByteArray, out: JObject) -> jboolean {
        guard(0, || {
            if env.is_same_object(&photo, &out).ok()? {
                return None;
            }
            let m = env.convert_byte_array(&mask).ok()?;
            let (p, o) = (Pixels::lock(&env, &photo)?, Pixels::lock(&env, &out)?);
            if o.info.width != p.info.width {
                return None;
            }
            // SAFETY: stride * tinggi bait dikunci untuk setiap bitmap, dan kedua-duanya objek berlainan.
            let (pp, op) = unsafe { (std::slice::from_raw_parts(p.ptr, p.len()), std::slice::from_raw_parts_mut(o.ptr, o.len())) };
            let ok = cutout::above(pp, p.info.stride as usize, &m, p.info.width as usize, p.info.height as usize, op, o.info.stride as usize, o.info.height as usize);
            Some(ok as jboolean)
        })
    }

    /// Kaburkan bitmap kecil di tempat (latar skrin kunci).
    #[no_mangle]
    pub extern "system" fn Java_my_cusrom_assistant_lock_Subjek_kabur(env: JNIEnv, _: JClass, b: JObject, r: jint) -> jboolean {
        guard(0, || {
            let p = Pixels::lock(&env, &b)?;
            // SAFETY: stride * tinggi bait dikunci selagi `p` hidup, dan tiada rujukan lain kepadanya.
            let px = unsafe { std::slice::from_raw_parts_mut(p.ptr, p.len()) };
            Some(cusrom_core::kabur::kabur(px, p.info.width as usize, p.info.height as usize, p.info.stride as usize, r.clamp(1, 32) as usize) as jboolean)
        })
    }
}
