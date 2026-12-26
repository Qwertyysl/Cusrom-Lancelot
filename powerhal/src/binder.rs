//! Lapisan nipis atas libbinder_ndk. Simbol dicari dengan dlsym: sebahagiannya (kestabilan VINTF,
//! AServiceManager) tiada dalam stub NDK awam walaupun wujud pada setiap peranti.
#![allow(non_snake_case, non_camel_case_types)]
use std::ffi::{c_char, c_void, CStr, CString};
use std::sync::OnceLock;

pub type Obj = *mut c_void;
type Create = extern "C" fn(*mut c_void) -> *mut c_void;
type Destroy = extern "C" fn(*mut c_void);
type Transact = extern "C" fn(Obj, u32, Obj, Obj) -> i32;
type Dump = extern "C" fn(Obj, i32, *const *const c_char, u32) -> i32;

macro_rules! symbols {
    ($t:ident { $(fn $n:ident($($a:ty),*) $(-> $r:ty)?;)* }) => {
        pub struct $t { $(pub $n: unsafe extern "C" fn($($a),*) $(-> $r)?,)* }
        impl $t {
            /// SAFETY: `lib` mesti pustaka yang mengisytiharkan fungsi dengan tandatangan ini.
            unsafe fn load(lib: *mut c_void) -> Result<Self, String> {
                Ok(Self { $($n: {
                    let p = libc::dlsym(lib, concat!(stringify!($n), "\0").as_ptr().cast());
                    if p.is_null() { return Err(format!("simbol {} tiada", stringify!($n))); }
                    std::mem::transmute::<*mut c_void, unsafe extern "C" fn($($a),*) $(-> $r)?>(p)
                },)* })
            }
        }
    };
}

symbols!(Ndk {
    fn AIBinder_Class_define(*const c_char, Create, Destroy, Transact) -> Obj;
    fn AIBinder_Class_setOnDump(Obj, Dump);
    fn AIBinder_new(Obj, *mut c_void) -> Obj;
    fn AIBinder_getUserData(Obj) -> *mut c_void;
    fn AIBinder_decStrong(Obj);
    fn AIBinder_markVintfStability(Obj);
    fn AIBinder_setExtension(Obj, Obj) -> i32;
    fn AIBinder_setMinSchedulerPolicy(Obj, i32, i32);
    fn ABinderProcess_setThreadPoolMaxThreadCount(u32) -> bool;
    fn ABinderProcess_joinThreadPool();
    fn AServiceManager_addService(Obj, *const c_char) -> i32;
    fn AStatus_newOk() -> Obj;
    fn AStatus_fromExceptionCode(i32) -> Obj;
    fn AStatus_delete(Obj);
    fn AParcel_writeStatusHeader(Obj, Obj) -> i32;
    fn AParcel_getDataPosition(Obj) -> i32;
    fn AParcel_setDataPosition(Obj, i32) -> i32;
    fn AParcel_getDataSize(Obj) -> i32;
    fn AParcel_readInt32(Obj, *mut i32) -> i32;
    fn AParcel_readInt64(Obj, *mut i64) -> i32;
    fn AParcel_readString(Obj, *mut c_void, extern "C" fn(*mut c_void, i32, *mut *mut c_char) -> bool) -> i32;
    fn AParcel_writeInt32(Obj, i32) -> i32;
    fn AParcel_writeInt64(Obj, i64) -> i32;
    fn AParcel_writeString(Obj, *const c_char, i32) -> i32;
    fn AParcel_writeStrongBinder(Obj, Obj) -> i32;
    fn AParcel_writeParcelFileDescriptor(Obj, i32) -> i32;
});

pub fn ndk() -> &'static Ndk {
    static N: OnceLock<Ndk> = OnceLock::new();
    N.get_or_init(|| {
        let lib = open(c"libbinder_ndk.so");
        // SAFETY: tandatangan di atas disalin dari pengepala libbinder_ndk.
        unsafe { Ndk::load(lib) }.unwrap_or_else(|e| crate::fatal(&e))
    })
}

pub fn open(lib: &CStr) -> *mut c_void {
    // SAFETY: nama pustaka C yang sah.
    let p = unsafe { libc::dlopen(lib.as_ptr(), libc::RTLD_NOW) };
    if p.is_null() {
        crate::fatal(&format!("{lib:?} tidak dapat dibuka"));
    }
    p
}

/// Kegagalan membaca/menulis parcel (binder_status_t), atau pengecualian AIDL.
pub enum Error {
    Status(i32),
    Exception(i32),
}
pub type Res<T = ()> = Result<T, Error>;
pub const UNSUPPORTED: Error = Error::Exception(-7);
pub const UNKNOWN: Error = Error::Status(-libc::EBADMSG);

fn check(s: i32) -> Res {
    if s == 0 { Ok(()) } else { Err(Error::Status(s)) }
}

#[derive(Clone, Copy)]
pub struct Parcel(pub Obj);

impl Parcel {
    pub fn i32(self) -> Res<i32> {
        let mut v = 0;
        // SAFETY (semua fungsi di sini): parcel sah sepanjang onTransact.
        check(unsafe { (ndk().AParcel_readInt32)(self.0, &mut v) }).map(|_| v)
    }
    pub fn bool(self) -> Res<bool> {
        Ok(self.i32()? != 0)
    }
    pub fn i64(self) -> Res<i64> {
        let mut v = 0;
        check(unsafe { (ndk().AParcel_readInt64)(self.0, &mut v) }).map(|_| v)
    }
    fn len(self) -> Res<i32> {
        // panjang dari pemanggil: tidak boleh melebihi baki parcel
        let n = self.i32()?;
        let left = unsafe { (ndk().AParcel_getDataSize)(self.0) - (ndk().AParcel_getDataPosition)(self.0) };
        if n < 0 || n > left / 4 { Err(Error::Status(-libc::EINVAL)) } else { Ok(n) }
    }
    pub fn ints(self) -> Res<Vec<i32>> {
        (0..self.len()?).map(|_| self.i32()).collect()
    }
    /// Baca tatasusunan parcelable; `f` membaca medan yang diperlukan, baki setiap elemen dilangkau.
    pub fn parcelables<T>(self, f: impl Fn(Self) -> Res<T>) -> Res<Vec<T>> {
        (0..self.len()?)
            .map(|_| {
                if self.i32()? == 0 {
                    return Err(Error::Status(-libc::EINVAL));
                }
                let start = unsafe { (ndk().AParcel_getDataPosition)(self.0) };
                let size = self.i32()?;
                let end = start.checked_add(size).filter(|_| size >= 4).ok_or(Error::Status(-libc::EINVAL))?;
                let v = f(self)?;
                check(unsafe { (ndk().AParcel_setDataPosition)(self.0, end) })?;
                Ok(v)
            })
            .collect()
    }
    pub fn string(self) -> Res<String> {
        extern "C" fn alloc(v: *mut c_void, len: i32, out: *mut *mut c_char) -> bool {
            // SAFETY: `v` ialah Vec di bawah; `len` termasuk NUL, -1 = null.
            let v = unsafe { &mut *v.cast::<Vec<u8>>() };
            if len < 0 {
                return false;
            }
            v.resize(len as usize, 0);
            unsafe { *out = v.as_mut_ptr().cast() };
            true
        }
        let mut v: Vec<u8> = Vec::new();
        check(unsafe { (ndk().AParcel_readString)(self.0, (&mut v as *mut Vec<u8>).cast(), alloc) })?;
        v.pop();
        String::from_utf8(v).map_err(|_| Error::Status(-libc::EINVAL))
    }
    pub fn put(self, v: i32) -> Res {
        check(unsafe { (ndk().AParcel_writeInt32)(self.0, v) })
    }
    pub fn put64(self, v: i64) -> Res {
        check(unsafe { (ndk().AParcel_writeInt64)(self.0, v) })
    }
    pub fn put_str(self, s: &str) -> Res {
        check(unsafe { (ndk().AParcel_writeString)(self.0, s.as_ptr().cast(), s.len() as i32) })
    }
    pub fn put_fd(self, fd: i32) -> Res {
        check(unsafe { (ndk().AParcel_writeParcelFileDescriptor)(self.0, fd) })
    }
    pub fn put_binder(self, b: &Strong) -> Res {
        check(unsafe { (ndk().AParcel_writeStrongBinder)(self.0, b.0) })
    }
    /// Parcelable bukan null dengan pengepala saiz.
    pub fn parcelable(self, f: impl FnOnce(Self) -> Res) -> Res {
        self.put(1)?;
        let n = ndk();
        let start = unsafe { (n.AParcel_getDataPosition)(self.0) };
        self.put(0)?;
        f(self)?;
        let end = unsafe { (n.AParcel_getDataPosition)(self.0) };
        check(unsafe { (n.AParcel_setDataPosition)(self.0, start) })?;
        self.put(end - start)?;
        check(unsafe { (n.AParcel_setDataPosition)(self.0, end) })
    }
    pub fn ok(self) -> Res {
        self.header(unsafe { (ndk().AStatus_newOk)() })
    }
    fn header(self, status: Obj) -> Res {
        let r = check(unsafe { (ndk().AParcel_writeStatusHeader)(self.0, status) });
        unsafe { (ndk().AStatus_delete)(status) };
        r
    }
}

/// Rujukan kuat; dilepaskan bila digugurkan.
pub struct Strong(pub Obj);
// SAFETY: AIBinder selamat dikongsi antara thread (kiraan rujukan atom).
unsafe impl Send for Strong {}
unsafe impl Sync for Strong {}
impl Drop for Strong {
    fn drop(&mut self) {
        unsafe { (ndk().AIBinder_decStrong)(self.0) }
    }
}

/// Antara muka AIDL: kelas binder dengan data pengguna i64 (id sesi, 0 untuk servis).
pub trait Interface: 'static {
    const NAME: &'static CStr;
    const VERSION: i32;
    const HASH: &'static str;
    fn call(id: i64, code: u32, p: Parcel, reply: Parcel) -> Res;
    fn dropped(_id: i64) {}
    fn dump() -> String {
        String::new()
    }
}

extern "C" fn on_create(a: *mut c_void) -> *mut c_void {
    a
}

extern "C" fn on_destroy<I: Interface>(a: *mut c_void) {
    // SAFETY: Box dibuat dalam `new` dan dihantar sekali sahaja.
    I::dropped(*unsafe { Box::from_raw(a.cast::<i64>()) });
}

extern "C" fn on_transact<I: Interface>(b: Obj, code: u32, p: Obj, reply: Obj) -> i32 {
    // SAFETY: data pengguna ialah Box<i64> dari `new`, hidup selagi binder hidup.
    let id = unsafe { *(ndk().AIBinder_getUserData)(b).cast::<i64>() };
    let (p, r) = (Parcel(p), Parcel(reply));
    let done = match code {
        0x00ff_ffff => r.ok().and_then(|_| r.put(I::VERSION)),
        0x00ff_fffe => r.ok().and_then(|_| r.put_str(I::HASH)),
        _ => I::call(id, code, p, r),
    };
    let done = match done {
        Err(Error::Exception(e)) => r.header(unsafe { (ndk().AStatus_fromExceptionCode)(e) }),
        d => d,
    };
    match done {
        Err(Error::Status(s)) => s,
        _ => 0,
    }
}

extern "C" fn on_dump<I: Interface>(_: Obj, fd: i32, _: *const *const c_char, _: u32) -> i32 {
    let s = I::dump();
    // SAFETY: fd milik pemanggil, sah sepanjang panggilan.
    unsafe { libc::write(fd, s.as_ptr().cast(), s.len()) };
    0
}

pub struct Class(Obj);
unsafe impl Send for Class {}
unsafe impl Sync for Class {}

impl Class {
    pub fn define<I: Interface>() -> Self {
        // SAFETY: penunjuk fungsi statik; nama statik.
        unsafe {
            let c = (ndk().AIBinder_Class_define)(I::NAME.as_ptr(), on_create, on_destroy::<I>, on_transact::<I>);
            (ndk().AIBinder_Class_setOnDump)(c, on_dump::<I>);
            Self(c)
        }
    }

    /// Objek baharu dengan kestabilan VINTF dan keutamaan tertinggi untuk panggilan masuk.
    pub fn object(&self, id: i64) -> Strong {
        // SAFETY: kelas sah; on_create memulangkan Box ini sebagai data pengguna.
        unsafe {
            let b = (ndk().AIBinder_new)(self.0, Box::into_raw(Box::new(id)).cast());
            (ndk().AIBinder_markVintfStability)(b);
            Strong(b)
        }
    }
}

/// SCHED_NORMAL (0), nice -20.
pub fn boost_calls(b: &Strong) {
    unsafe { (ndk().AIBinder_setMinSchedulerPolicy)(b.0, 0, -20) }
}

/// Daftar servis; pulang kod pengecualian (0 = berjaya).
pub fn register(b: &Strong, ext: &Strong, name: &str) -> i32 {
    let name = CString::new(name).unwrap();
    unsafe {
        match (ndk().AIBinder_setExtension)(b.0, ext.0) {
            0 => (ndk().AServiceManager_addService)(b.0, name.as_ptr()),
            e => e,
        }
    }
}
