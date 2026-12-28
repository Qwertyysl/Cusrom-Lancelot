//! JNI Galeri: suntingan foto dan buang latar terus pada piksel Bitmap (cusrom_core::edit, cutout).
#[cfg(target_os = "android")]
mod android {
    use cusrom_bitmap::Pixels;
    use cusrom_core::{cutout, edit, subject};
    use jni::objects::{JByteArray, JClass, JFloatArray, JObject};
    use jni::sys::{jboolean, jint, jlong};
    use jni::JNIEnv;
    use std::panic::{catch_unwind, AssertUnwindSafe};
    use std::sync::atomic::{AtomicI32, Ordering};

    /// Pengesanan dengan nombor lebih kecil daripada ini berhenti di antara lapisan.
    static KINI: AtomicI32 = AtomicI32::new(0);

    #[no_mangle]
    pub extern "system" fn Java_my_cusrom_gallery_Rs_stopFind(_: JNIEnv, _: JClass, hingga: jint) {
        KINI.fetch_max(hingga.saturating_add(1), Ordering::Relaxed);
    }

    /// Panik tidak boleh melintasi sempadan JNI.
    fn guard(f: impl FnOnce() -> Option<()>) -> jboolean {
        catch_unwind(AssertUnwindSafe(f)).ok().flatten().is_some().into()
    }

    /// Bitmap ARGB_8888 terkunci: (piksel, jarak baris, lebar, tinggi).
    fn view(p: &mut Pixels) -> (&mut [u8], usize, usize, usize) {
        let (s, w, h) = (p.info.stride as usize, p.info.width as usize, p.info.height as usize);
        // SAFETY: stride * tinggi bait dikunci selagi `p` hidup, dan `p` dipinjam eksklusif.
        (unsafe { std::slice::from_raw_parts_mut(p.ptr, s * h) }, s, w, h)
    }

    #[no_mangle]
    pub extern "system" fn Java_my_cusrom_gallery_Rs_edit(env: JNIEnv, _: JClass, bmp: JObject, set: JFloatArray) -> jboolean {
        guard(|| {
            let mut v = [0f32; edit::COUNT];
            env.get_float_array_region(&set, 0, &mut v).ok()?;
            let p = edit::Params::new(&v)?;
            let mut b = Pixels::lock(&env, &bmp)?;
            let (px, s, w, h) = view(&mut b);
            edit::apply(&p, px, s, w, h).then_some(())
        })
    }

    #[no_mangle]
    pub extern "system" fn Java_my_cusrom_gallery_Rs_find(
        env: JNIEnv, _: JClass, model: JByteArray, bmp: JObject, mask: JByteArray, id: jint,
    ) -> jboolean {
        guard(|| {
            let net = subject::Net::parse(&env.convert_byte_array(&model).ok()?)?.boleh_batal(&KINI, id);
            let m = {
                let mut b = Pixels::lock(&env, &bmp)?;
                let (px, s, w, h) = view(&mut b);
                cutout::find(&net, px, w, h, s)?
            };
            if env.get_array_length(&mask).ok()? as usize != m.len() {
                return None;
            }
            // SAFETY: i8 dan u8 sama susun atur.
            env.set_byte_array_region(&mask, 0, unsafe { std::slice::from_raw_parts(m.as_ptr().cast::<i8>(), m.len()) }).ok()
        })
    }

    /// Warna tepi yang bersih untuk `cut`; 0 = gagal. Dibebaskan dengan `toneFree`.
    #[no_mangle]
    pub extern "system" fn Java_my_cusrom_gallery_Rs_tone(env: JNIEnv, _: JClass, bmp: JObject, mask: JByteArray) -> jlong {
        let mut out = 0;
        guard(|| {
            let m = env.convert_byte_array(&mask).ok()?;
            let mut b = Pixels::lock(&env, &bmp)?;
            let (px, s, w, h) = view(&mut b);
            out = Box::into_raw(Box::new(cutout::tone(px, s, &m, w, h)?)) as jlong;
            Some(())
        });
        out
    }

    #[no_mangle]
    pub extern "system" fn Java_my_cusrom_gallery_Rs_toneFree(_: JNIEnv, _: JClass, t: jlong) {
        if t != 0 {
            // SAFETY: `t` datang dari `tone` dan Java membebaskannya sekali sahaja.
            drop(unsafe { Box::from_raw(t as *mut cutout::Tone) });
        }
    }

    #[no_mangle]
    pub extern "system" fn Java_my_cusrom_gallery_Rs_cut(env: JNIEnv, _: JClass, bmp: JObject, mask: JByteArray, t: jlong) -> jboolean {
        guard(|| {
            if t == 0 {
                return None;
            }
            let m = env.convert_byte_array(&mask).ok()?;
            let mut b = Pixels::lock(&env, &bmp)?;
            let (px, s, w, h) = view(&mut b);
            // SAFETY: Java memegang `t` hidup sepanjang panggilan ini.
            cutout::cut(px, s, w, h, &m, unsafe { &*(t as *const cutout::Tone) }).then_some(())
        })
    }

    /// Kotak subjek dalam `out` (4 int) pada koordinat topeng.
    #[no_mangle]
    pub extern "system" fn Java_my_cusrom_gallery_Rs_box(env: JNIEnv, _: JClass, mask: JByteArray, w: jint, out: jni::objects::JIntArray) -> jboolean {
        guard(|| {
            let m = env.convert_byte_array(&mask).ok()?;
            if w <= 0 || m.len() % w as usize != 0 {
                return None;
            }
            env.set_int_array_region(&out, 0, &cutout::bounds(&m, w as usize, 10)?.map(|v| v as i32)).ok()
        })
    }
}
