//! JNI Assistant CusRom: kerja piksel imbasan muka (`my.cusrom.assistant.face.Rs`).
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
