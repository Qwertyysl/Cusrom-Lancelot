//! JNI CusRom Browser: enjin penapis iklan (`my.cusrom.browser.Rs`).
use cusrom_core::filters::{Builder, Filters};
use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jint, jlong, jstring};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

/// Panik tidak boleh melintasi sempadan JNI: pulang nilai selamat supaya app terus berjalan.
fn guard<T>(fallback: T, f: impl FnOnce() -> T) -> T {
    catch_unwind(AssertUnwindSafe(f)).unwrap_or(fallback)
}

/// Teks Java (null = None).
fn text(env: &mut JNIEnv, s: &JString) -> Option<String> {
    if s.is_null() {
        return None;
    }
    // SAFETY: jenis dijamin String oleh tandatangan kaedah natif dalam Rs.java.
    unsafe { env.get_string_unchecked(s) }.ok().map(Into::into)
}

/// # Safety
/// `h` mesti pemegang dari `build` yang belum dibebaskan (dijaga oleh Filters.java: pembersih hanya
/// berjalan selepas objek tidak dicapai, dan setiap panggilan memegangnya dengan reachabilityFence).
unsafe fn filters<'a>(h: jlong) -> &'a Filters {
    &*(h as *const Filters)
}

#[no_mangle]
pub extern "system" fn Java_my_cusrom_browser_Rs_builderNew(_: JNIEnv, _: JClass) -> jlong {
    guard(0, || Box::into_raw(Box::new(Builder::default())) as jlong)
}

#[no_mangle]
pub extern "system" fn Java_my_cusrom_browser_Rs_builderText(
    mut env: JNIEnv, _: JClass, b: jlong, s: JString,
) {
    guard((), || {
        if let Some(t) = text(&mut env, &s) {
            // SAFETY: pembina digunakan oleh satu thread sahaja, dari builderNew hingga build.
            unsafe { &mut *(b as *mut Builder) }.add_bytes(t.as_bytes());
        }
    })
}

/// false = fail tidak dapat dibaca.
#[no_mangle]
pub extern "system" fn Java_my_cusrom_browser_Rs_builderFile(
    mut env: JNIEnv, _: JClass, b: jlong, path: JString,
) -> jboolean {
    guard(0, || {
        let Some(data) = text(&mut env, &path).and_then(|p| std::fs::read(p).ok()) else { return 0 };
        // SAFETY: seperti builderText.
        unsafe { &mut *(b as *mut Builder) }.add_bytes(&data);
        1
    })
}

/// Tukar pembina menjadi penapis; pembina tidak boleh digunakan lagi.
#[no_mangle]
pub extern "system" fn Java_my_cusrom_browser_Rs_build(_: JNIEnv, _: JClass, b: jlong) -> jlong {
    guard(0, || {
        // SAFETY: pemilikan pembina dipindahkan sekali sahaja oleh Filters.Builder.build.
        let b = unsafe { Box::from_raw(b as *mut Builder) };
        Box::into_raw(Box::new(b.build())) as jlong
    })
}

/// Enjin siap yang disimpan oleh `save` untuk senarai yang sama; 0 = hurai semula.
#[no_mangle]
pub extern "system" fn Java_my_cusrom_browser_Rs_restore(mut env: JNIEnv, _: JClass, path: JString, key: jlong) -> jlong {
    guard(0, || {
        let f = text(&mut env, &path).and_then(|p| std::fs::read(p).ok()).and_then(|d| Filters::restore(&d, key as u64));
        f.map_or(0, |f| Box::into_raw(Box::new(f)) as jlong)
    })
}

/// Tulis melalui fail sementara supaya fail separuh siap tidak pernah dibaca.
#[no_mangle]
pub extern "system" fn Java_my_cusrom_browser_Rs_save(mut env: JNIEnv, _: JClass, h: jlong, path: JString, key: jlong) -> jboolean {
    guard(0, || {
        let Some(p) = text(&mut env, &path) else { return 0 };
        let t = format!("{p}.baru");
        // SAFETY: lihat `filters`.
        let d = unsafe { filters(h) }.save(key as u64);
        (std::fs::write(&t, d).is_ok() && std::fs::rename(&t, &p).is_ok()).into()
    })
}

#[no_mangle]
pub extern "system" fn Java_my_cusrom_browser_Rs_free(_: JNIEnv, _: JClass, h: jlong) {
    // SAFETY: dipanggil sekali oleh Cleaner.
    guard((), || drop(unsafe { Box::from_raw(h as *mut Filters) }))
}

/// 0 = peraturan, 1 = hos, 2 = CSS umum, 3 = CSS umum dibuang.
#[no_mangle]
pub extern "system" fn Java_my_cusrom_browser_Rs_count(
    _: JNIEnv, _: JClass, h: jlong, what: jint,
) -> jint {
    // SAFETY: lihat `filters`.
    let f = unsafe { filters(h) };
    (match what {
        0 => f.rule_count,
        1 => f.host_count(),
        2 => f.generic_count,
        _ => f.dropped_generic,
    }) as jint
}

#[no_mangle]
pub extern "system" fn Java_my_cusrom_browser_Rs_decide(
    mut env: JNIEnv, _: JClass, h: jlong, url: JString, host: JString, page: JString,
) -> jint {
    guard(0, || {
        let (Some(u), Some(host)) = (text(&mut env, &url), text(&mut env, &host)) else { return 0 };
        let page = text(&mut env, &page);
        // SAFETY: lihat `filters`.
        unsafe { filters(h) }.decide(&u, &host, page.as_deref())
    })
}

#[no_mangle]
pub extern "system" fn Java_my_cusrom_browser_Rs_hostListed(
    mut env: JNIEnv, _: JClass, h: jlong, host: JString,
) -> jboolean {
    guard(0, || {
        // SAFETY: lihat `filters`.
        text(&mut env, &host).is_some_and(|t| unsafe { filters(h) }.host_listed(&t)).into()
    })
}

#[no_mangle]
pub extern "system" fn Java_my_cusrom_browser_Rs_hideCss(
    mut env: JNIEnv, _: JClass, h: jlong, host: JString, generic: jboolean,
) -> jstring {
    guard(std::ptr::null_mut(), || {
        // SAFETY: lihat `filters`.
        let css = text(&mut env, &host)
            .map_or_else(String::new, |t| unsafe { filters(h) }.hide_css(&t, generic != 0));
        env.new_string(css).map_or(std::ptr::null_mut(), |s| s.into_raw())
    })
}
