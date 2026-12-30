//! hwcomposer.mtk_common.so
//!
//! `ro.hardware.hwcomposer=mtk_common` dalam vendor: libhardware mencari fail ini dahulu, dan tanpa fail ini ia
//! memuatkan hwcomposer.mt6768.so. Modul ini memuatkan HWC MediaTek itu dan memulangkan perantinya sendiri; hanya
//! `getFunction` diganti, dan hanya lima fungsi mod paparan utama dijawab di sini. Selebihnya terus ke MediaTek.
//!
//! HWC MediaTek membaca kadar skrin sekali semasa mula dan menyokong paling banyak dua mod, jadi senarai mod
//! dijawab di sini supaya 75/90 Hz boleh dihidupkan dan dimatikan tanpa but semula. Kernel (cusrom_hz.c) memegang
//! keadaan sebenar. Selagi kernel tidak menawarkan kadar tinggi, setiap jawapan ialah jawapan MediaTek.
#![allow(clippy::missing_safety_doc)]

use libc::{c_char, c_int, c_void};
use std::ptr::{null, null_mut};
use std::sync::atomic::{AtomicPtr, AtomicU32, AtomicUsize, Ordering::*};

const ASAL: &[u8] = b"/vendor/lib64/hw/hwcomposer.mt6768.so\0";
const NOD: &[u8] = b"/dev/mtk_disp_mgr\0";

// ---- hardware/hardware.h, hwcomposer2.h (64-bit) ----
#[repr(C)]
pub struct Modul {
    tag: u32,
    api: u16,
    hal: u16,
    id: *const c_char,
    nama: *const c_char,
    pengarang: *const c_char,
    kaedah: *const Kaedah,
    dso: *mut c_void,
    simpanan: [u64; 25],
}
#[repr(C)]
pub struct Kaedah {
    buka: unsafe extern "C" fn(*const Modul, *const c_char, *mut *mut Peranti) -> c_int,
}
#[repr(C)]
pub struct Peranti {
    tag: u32,
    versi: u32,
    modul: *const Modul,
    simpanan: [u64; 12],
    tutup: *const c_void,
    keupayaan: *const c_void,
    fungsi: Option<DapatFungsi>,
}
const _: () = assert!(size_of::<Modul>() == 248 && size_of::<Peranti>() == 136);
unsafe impl Sync for Modul {}
unsafe impl Sync for Kaedah {}

pub type Fungsi = *const c_void;
pub type DapatFungsi = unsafe extern "C" fn(*mut Peranti, i32) -> Fungsi;
type ModAktif = unsafe extern "C" fn(*mut Peranti, u64, *mut u32) -> i32;
type Atribut = unsafe extern "C" fn(*mut Peranti, u64, u32, i32, *mut i32) -> i32;
type SenaraiMod = unsafe extern "C" fn(*mut Peranti, u64, *mut u32, *mut u32) -> i32;
type Daftar = unsafe extern "C" fn(*mut Peranti, i32, *mut c_void, Fungsi) -> i32;
type TetapMod = unsafe extern "C" fn(*mut Peranti, u64, u32) -> i32;
type Palam = unsafe extern "C" fn(*mut c_void, u64, i32);

const F_MOD_AKTIF: i32 = 7;
const F_ATRIBUT: i32 = 11;
const F_SENARAI: i32 = 12;
const F_DAFTAR: i32 = 21;
const F_TETAP: i32 = 22;
const CB_PALAM: i32 = 1;
const TEMPOH_VSYNC: i32 = 3;
const OK: i32 = 0;
const MOD_SALAH: i32 = 1;
const UTAMA: u64 = 0;
// ID mod kadar tinggi ialah nombor Hz itu sendiri; ID MediaTek bermula dari 0 dan paling banyak dua

// ---- kernel: videox/cusrom_hz.h ----
#[repr(C)]
#[derive(Default, Clone, Copy, Debug, PartialEq)]
pub struct Req {
    pub cmd: u32,
    pub val: u32,
    /// Kadar tertinggi yang ditawarkan; 60 = asal sahaja.
    pub max: u32,
    pub hz: u32,
    pub seq: u32,
}
const AMBIL: u32 = 0;
const TETAP: u32 = 1;
const TUNGGU: u32 = 2;
/// _IOWR('O', 250, struct cusrom_hz_req)
const IOCTL: u32 = (3 << 30) | ((size_of::<Req>() as u32) << 16) | ((b'O' as u32) << 8) | 250;
const _: () = assert!(IOCTL == 0xc014_4ffa);

/// Panggilan ke kernel; diganti dalam ujian hos.
pub type Kernel = fn(&mut Req) -> bool;
static KERNEL: AtomicUsize = AtomicUsize::new(0);

fn kernel(cmd: u32, val: u32) -> Option<Req> {
    let mut r = Req { cmd, val, ..Default::default() };
    let f = KERNEL.load(Acquire);
    if f == 0 {
        return None;
    }
    // SAFETY: hanya pasang() menulis nilai ini, dan sentiasa sebuah `Kernel`.
    let f: Kernel = unsafe { std::mem::transmute::<usize, Kernel>(f) };
    f(&mut r).then_some(r)
}

static FD: std::sync::OnceLock<c_int> = std::sync::OnceLock::new();

fn ioctl_nod(r: &mut Req) -> bool {
    let fd = *FD.get_or_init(|| unsafe { libc::open(NOD.as_ptr().cast(), libc::O_RDONLY | libc::O_CLOEXEC) });
    if fd < 0 {
        return false;
    }
    loop {
        if unsafe { libc::ioctl(fd, IOCTL as _, r as *mut Req) } == 0 {
            return true;
        }
        if std::io::Error::last_os_error().raw_os_error() != Some(libc::EINTR) {
            return false;
        }
    }
}

/// Kadar tinggi yang ditawarkan sekarang, jika ada.
fn tinggi() -> Option<u32> {
    kernel(AMBIL, 0).map(|r| r.max).filter(|&m| m > 60)
}

fn tempoh(hz: u32) -> i32 {
    (1_000_000_000 / hz) as i32
}

// ---- fungsi HWC MediaTek ----
static ASAL_FUNGSI: AtomicUsize = AtomicUsize::new(0);

unsafe fn asal(d: *mut Peranti, id: i32) -> Fungsi {
    let f = ASAL_FUNGSI.load(Acquire);
    if f == 0 {
        return null();
    }
    std::mem::transmute::<usize, DapatFungsi>(f)(d, id)
}

macro_rules! panggil {
    ($d:expr, $id:expr, $t:ty, $($a:expr),*) => {{
        std::mem::transmute::<Fungsi, $t>(asal($d, $id))($d, $($a),*)
    }};
}

unsafe extern "C" fn mod_aktif(d: *mut Peranti, p: u64, keluar: *mut u32) -> i32 {
    let e = panggil!(d, F_MOD_AKTIF, ModAktif, p, keluar);
    if e == OK && p == UTAMA && !keluar.is_null() {
        if let Some(r) = kernel(AMBIL, 0) {
            if r.max > 60 && r.hz == r.max {
                *keluar = r.hz;
            }
        }
    }
    e
}

unsafe extern "C" fn atribut(d: *mut Peranti, p: u64, m: u32, a: i32, keluar: *mut i32) -> i32 {
    // mod kadar tinggi masih boleh ditanya sebaik ia ditarik balik: jawab, jangan gagalkan SurfaceFlinger
    if p != UTAMA || (m != 75 && m != 90) {
        return panggil!(d, F_ATRIBUT, Atribut, p, m, a, keluar);
    }
    if a == TEMPOH_VSYNC && !keluar.is_null() {
        *keluar = tempoh(m);
        return OK;
    }
    // saiz dan ketumpatan sama dengan mod asal
    let Some(m0) = mod_asal(d) else { return MOD_SALAH };
    panggil!(d, F_ATRIBUT, Atribut, p, m0, a, keluar)
}

unsafe fn mod_asal(d: *mut Peranti) -> Option<u32> {
    let mut n = 1u32;
    let mut m = 0u32;
    (panggil!(d, F_SENARAI, SenaraiMod, UTAMA, &mut n, &mut m) == OK && n >= 1).then_some(m)
}

static DIJANJI: AtomicU32 = AtomicU32::new(0);

unsafe extern "C" fn senarai(d: *mut Peranti, p: u64, n: *mut u32, mods: *mut u32) -> i32 {
    let ruang = if n.is_null() { 0 } else { *n };
    let e = panggil!(d, F_SENARAI, SenaraiMod, p, n, mods);
    if e != OK || p != UTAMA || n.is_null() {
        return e;
    }
    if mods.is_null() {
        // Pemanggil memperuntukkan tepat sebanyak ini dan mungkin tidak menyemak bilangan kedua: kedua-dua
        // jawapan mesti sama walaupun tawaran kernel berubah di antaranya.
        let t = tinggi().unwrap_or(0);
        DIJANJI.store(t, Release);
        *n += (t != 0) as u32;
    } else {
        let t = DIJANJI.load(Acquire);
        if t != 0 && *n < ruang {
            *mods.add(*n as usize) = t;
            *n += 1;
        }
    }
    e
}

unsafe extern "C" fn tetap_mod(d: *mut Peranti, p: u64, m: u32) -> i32 {
    if p != UTAMA {
        return panggil!(d, F_TETAP, TetapMod, p, m);
    }
    if m == 75 || m == 90 {
        // HWC MediaTek kekal pada mod asalnya: ia mengira tempoh sebenar daripada fence
        return if kernel(TETAP, m).is_some() { OK } else { MOD_SALAH };
    }
    let e = panggil!(d, F_TETAP, TetapMod, p, m);
    if e == OK {
        kernel(TETAP, 60);
    }
    e
}

static PALAM: AtomicUsize = AtomicUsize::new(0);
static PALAM_DATA: AtomicPtr<c_void> = AtomicPtr::new(null_mut());

unsafe extern "C" fn daftar(d: *mut Peranti, jenis: i32, data: *mut c_void, f: Fungsi) -> i32 {
    if jenis == CB_PALAM {
        PALAM.store(0, Release);
        PALAM_DATA.store(data, Release);
        PALAM.store(f as usize, Release);
    }
    panggil!(d, F_DAFTAR, Daftar, jenis, data, f)
}

/// Tawaran kernel berubah: "palam semula" paparan utama supaya SurfaceFlinger membaca senarai mod sekali lagi.
fn umum() {
    let f = PALAM.load(Acquire);
    if f != 0 {
        unsafe { std::mem::transmute::<usize, Palam>(f)(PALAM_DATA.load(Acquire), UTAMA, 1) }
    }
}

fn pantau(mut seq: u32) {
    loop {
        match kernel(TUNGGU, seq) {
            Some(r) => {
                seq = r.seq;
                umum();
            }
            // jangan berpusing jika kernel menolak
            None => std::thread::sleep(std::time::Duration::from_secs(5)),
        }
    }
}

unsafe extern "C" fn fungsi(d: *mut Peranti, id: i32) -> Fungsi {
    let f = asal(d, id);
    if f.is_null() {
        return f;
    }
    match id {
        F_MOD_AKTIF => mod_aktif as ModAktif as Fungsi,
        F_ATRIBUT => atribut as Atribut as Fungsi,
        F_SENARAI => senarai as SenaraiMod as Fungsi,
        F_DAFTAR => daftar as Daftar as Fungsi,
        F_TETAP => tetap_mod as TetapMod as Fungsi,
        _ => f,
    }
}

/// Pasang lapisan pada peranti MediaTek. `false` = kernel tanpa sokongan: peranti tidak disentuh langsung.
pub unsafe fn pasang(d: *mut Peranti, k: Kernel) -> bool {
    KERNEL.store(k as usize, Release);
    let Some(r) = kernel(AMBIL, 0) else { return false };
    let Some(f) = (*d).fungsi else { return false };
    if std::thread::Builder::new().name("cusrom-hz".into()).spawn(move || pantau(r.seq)).is_err() {
        return false;
    }
    ASAL_FUNGSI.store(f as usize, Release);
    (*d).fungsi = Some(fungsi);
    true
}

unsafe extern "C" fn buka(_: *const Modul, nama: *const c_char, keluar: *mut *mut Peranti) -> c_int {
    let h = libc::dlopen(ASAL.as_ptr().cast(), libc::RTLD_NOW);
    if h.is_null() {
        return -libc::ENOENT;
    }
    let m = libc::dlsym(h, c"HMI".as_ptr()) as *mut Modul;
    if m.is_null() || (*m).kaedah.is_null() {
        return -libc::EINVAL;
    }
    (*m).dso = h; // seperti libhardware
    let e = ((*(*m).kaedah).buka)(m, nama, keluar);
    // antara muka HWC2 sahaja (versi 2.x); selain itu biarkan
    if e == 0 && !keluar.is_null() && !(*keluar).is_null() && (**keluar).versi >> 24 == 2 {
        pasang(*keluar, ioctl_nod);
    }
    e
}

static KAEDAH: Kaedah = Kaedah { buka };

/// Simbol yang dicari libhardware (HAL_MODULE_INFO_SYM). Boleh ditulis: libhardware mengisi `dso`.
#[no_mangle]
pub static mut HMI: Modul = Modul {
    tag: 0x4857_4d54, // 'HWMT'
    api: 0x0100,
    hal: 0x0100,
    id: c"hwcomposer".as_ptr(),
    nama: c"CusRom HWC (60/75/90 Hz)".as_ptr(),
    pengarang: c"CusRom".as_ptr(),
    kaedah: &KAEDAH,
    dso: null_mut(),
    simpanan: [0; 25],
};

#[cfg(test)]
mod ujian;
