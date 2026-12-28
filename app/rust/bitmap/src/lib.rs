//! Kunci piksel android.graphics.Bitmap dari JNI (libjnigraphics). Kosong di hos.
#![cfg(target_os = "android")]
use jni::objects::JObject;
use jni::JNIEnv;
use std::ffi::c_void;

/// AndroidBitmapInfo (android/bitmap.h).
#[repr(C)]
#[derive(Default)]
pub struct BitmapInfo {
    pub width: u32,
    pub height: u32,
    pub stride: u32,
    pub format: i32,
    pub flags: u32,
}

const RGBA_8888: i32 = 1;

#[link(name = "jnigraphics")]
extern "C" {
    fn AndroidBitmap_getInfo(env: *mut jni::sys::JNIEnv, bitmap: jni::sys::jobject, info: *mut BitmapInfo) -> i32;
    fn AndroidBitmap_lockPixels(env: *mut jni::sys::JNIEnv, bitmap: jni::sys::jobject, px: *mut *mut c_void) -> i32;
    fn AndroidBitmap_unlockPixels(env: *mut jni::sys::JNIEnv, bitmap: jni::sys::jobject) -> i32;
}

/// Piksel bitmap RGBA_8888 yang dikunci; dilepaskan semasa drop.
pub struct Pixels {
    env: *mut jni::sys::JNIEnv,
    bitmap: jni::sys::jobject,
    pub ptr: *mut u8,
    pub info: BitmapInfo,
}

impl Pixels {
    pub fn lock(env: &JNIEnv, bitmap: &JObject) -> Option<Pixels> {
        let (env, bitmap) = (env.get_raw(), bitmap.as_raw());
        let mut info = BitmapInfo::default();
        let mut ptr = std::ptr::null_mut();
        // SAFETY: env dan rujukan bitmap sah sepanjang panggilan JNI ini; penunjuk keluar ialah pembolehubah tempatan.
        unsafe {
            if bitmap.is_null() || AndroidBitmap_getInfo(env, bitmap, &mut info) != 0 || info.format != RGBA_8888 {
                return None;
            }
            if AndroidBitmap_lockPixels(env, bitmap, &mut ptr) != 0 || ptr.is_null() {
                return None;
            }
        }
        Some(Pixels { env, bitmap, ptr: ptr.cast(), info })
    }

    #[allow(clippy::len_without_is_empty)]
    pub fn len(&self) -> usize {
        self.info.stride as usize * self.info.height as usize
    }

    /// Piksel setiap baris (jarak baris / 4).
    pub fn row(&self) -> usize {
        self.info.stride as usize / 4
    }

    /// Piksel sebagai i32 (bait R, G, B, A). Pemanggil memastikan bitmap yang sama tidak dikunci dua kali.
    pub fn px(&mut self) -> &mut [i32] {
        // SAFETY: stride * tinggi bait dikunci selagi `self` hidup; lockPixels memberi alamat sejajar 4 bait.
        unsafe { std::slice::from_raw_parts_mut(self.ptr.cast(), self.row() * self.info.height as usize) }
    }
}

impl Drop for Pixels {
    fn drop(&mut self) {
        // SAFETY: dikunci dalam lock(), rujukan masih sah.
        unsafe { AndroidBitmap_unlockPixels(self.env, self.bitmap) };
    }
}
