//! Peranti MediaTek palsu (satu mod 60 Hz, 1080x2340) dan kernel palsu dengan peraturan yang sama seperti cusrom_hz.c.
use super::*;
use std::sync::{Condvar, Mutex};
use std::time::Duration;

struct K {
    max: u32,
    hz: u32,
    seq: u32,
    sokong: bool,
}
static K: Mutex<K> = Mutex::new(K { max: 60, hz: 60, seq: 1, sokong: true });
static CV: Condvar = Condvar::new();
static PALAMAN: Mutex<Vec<(usize, u64, i32)>> = Mutex::new(Vec::new());
static CV2: Condvar = Condvar::new();

fn kernel_palsu(r: &mut Req) -> bool {
    let mut k = K.lock().unwrap();
    if !k.sokong {
        return false;
    }
    match r.cmd {
        AMBIL => {}
        TETAP if r.val == 60 || r.val == k.max => k.hz = r.val,
        TUNGGU => k = CV.wait_while(k, |k| k.seq == r.val).unwrap(),
        _ => return false,
    }
    (r.max, r.hz, r.seq) = (k.max, k.hz, k.seq);
    true
}
fn tawar(max: u32) {
    let mut k = K.lock().unwrap();
    (k.max, k.hz, k.seq) = (max, 60, k.seq + 1);
    CV.notify_all();
}

unsafe extern "C" fn m_aktif(_: *mut Peranti, p: u64, o: *mut u32) -> i32 {
    if p != 0 { return 2 }
    *o = 0;
    OK
}
unsafe extern "C" fn m_atribut(_: *mut Peranti, _: u64, m: u32, a: i32, o: *mut i32) -> i32 {
    if m != 0 { return MOD_SALAH }
    *o = match a { 1 => 1080, 2 => 2340, 3 => 16_655_562, _ => -1 };
    OK
}
unsafe extern "C" fn m_senarai(_: *mut Peranti, _: u64, n: *mut u32, m: *mut u32) -> i32 {
    if !m.is_null() { *m = 0 }
    *n = 1;
    OK
}
unsafe extern "C" fn m_daftar(_: *mut Peranti, _: i32, _: *mut c_void, _: Fungsi) -> i32 { OK }
unsafe extern "C" fn m_tetap(_: *mut Peranti, _: u64, m: u32) -> i32 { if m == 0 { OK } else { MOD_SALAH } }
unsafe extern "C" fn m_lain() {}
unsafe extern "C" fn m_fungsi(_: *mut Peranti, id: i32) -> Fungsi {
    match id {
        7 => m_aktif as ModAktif as Fungsi,
        11 => m_atribut as Atribut as Fungsi,
        12 => m_senarai as SenaraiMod as Fungsi,
        21 => m_daftar as Daftar as Fungsi,
        22 => m_tetap as TetapMod as Fungsi,
        20 => m_lain as unsafe extern "C" fn() as Fungsi,
        _ => null(),
    }
}
unsafe extern "C" fn palam(data: *mut c_void, p: u64, s: i32) {
    PALAMAN.lock().unwrap().push((data as usize, p, s));
    CV2.notify_all();
}
fn palaman(n: usize) {
    let (g, t) = CV2.wait_timeout_while(PALAMAN.lock().unwrap(), Duration::from_secs(5), |v| v.len() < n).unwrap();
    assert!(!t.timed_out());
    assert_eq!(g.len(), n);
    assert_eq!(g[n - 1], (0x55, 0, 1));
}

/// Seperti HwcHal 2.1: tanya bilangan, peruntukkan, tanya isi, bilangan kedua diabaikan.
unsafe fn mods(d: *mut Peranti) -> Vec<u32> {
    let f: SenaraiMod = std::mem::transmute((*d).fungsi.unwrap()(d, 12));
    let mut n = 0;
    assert_eq!(f(d, 0, &mut n, null_mut()), OK);
    let mut v = vec![0xdead; n as usize];
    assert_eq!(f(d, 0, &mut n, v.as_mut_ptr()), OK);
    v
}
unsafe fn attr(d: *mut Peranti, m: u32, a: i32) -> (i32, i32) {
    let f: Atribut = std::mem::transmute((*d).fungsi.unwrap()(d, 11));
    let mut o = 0;
    (f(d, 0, m, a, &mut o), o)
}
unsafe fn aktif(d: *mut Peranti) -> u32 {
    let f: ModAktif = std::mem::transmute((*d).fungsi.unwrap()(d, 7));
    let mut o = 9;
    assert_eq!(f(d, 0, &mut o), OK);
    o
}
unsafe fn tetap(d: *mut Peranti, m: u32) -> i32 {
    let f: TetapMod = std::mem::transmute((*d).fungsi.unwrap()(d, 22));
    f(d, 0, m)
}

#[test]
fn kitaran_penuh() {
    unsafe {
        let mut p: Peranti = std::mem::zeroed();
        p.fungsi = Some(m_fungsi);
        let d = &mut p as *mut Peranti;
        // kernel tanpa sokongan: peranti tidak disentuh
        K.lock().unwrap().sokong = false;
        assert!(!pasang(d, kernel_palsu));
        assert!((*d).fungsi.unwrap() as usize == m_fungsi as DapatFungsi as usize);
        K.lock().unwrap().sokong = true;
        assert!(pasang(d, kernel_palsu));
        let f = (*d).fungsi.unwrap();
        assert_eq!(f(d, 20), m_lain as unsafe extern "C" fn() as Fungsi);
        assert!(f(d, 40).is_null());
        let reg: Daftar = std::mem::transmute(f(d, 21));
        reg(d, 1, 0x55 as *mut c_void, palam as Palam as Fungsi);

        // lalai: sama dengan MediaTek
        assert_eq!(mods(d), [0]);
        assert_eq!(aktif(d), 0);
        assert_eq!(tetap(d, 90), MOD_SALAH);
        assert_eq!(tetap(d, 0), OK);

        // 90 ditawarkan terus, tanpa mula semula
        tawar(90);
        palaman(1);
        assert_eq!(mods(d), [0, 90]);
        assert_eq!(aktif(d), 0);
        assert_eq!(attr(d, 90, 3), (OK, 11_111_111));
        assert_eq!(attr(d, 90, 1), (OK, 1080));
        assert_eq!(attr(d, 90, 2), (OK, 2340));
        assert_eq!(attr(d, 0, 3), (OK, 16_655_562));
        assert_eq!(tetap(d, 90), OK);
        assert_eq!(aktif(d), 90);
        assert_eq!(tetap(d, 75), MOD_SALAH);
        assert_eq!(tetap(d, 0), OK);
        assert_eq!((aktif(d), K.lock().unwrap().hz), (0, 60));

        // tukar terus ke 75, kemudian tawaran ditarik balik di antara dua soalan
        tawar(75);
        palaman(2);
        assert_eq!(attr(d, 75, 3), (OK, 13_333_333));
        let s: SenaraiMod = std::mem::transmute(f(d, 12));
        let mut n = 0;
        s(d, 0, &mut n, null_mut());
        assert_eq!(n, 2);
        tawar(60);
        palaman(3);
        let mut v = [7u32; 3];
        s(d, 0, &mut n, v.as_mut_ptr());
        assert_eq!((n, v), (2, [0, 75, 7]));
        assert_eq!(mods(d), [0]);
        assert_eq!(tetap(d, 75), MOD_SALAH);
        assert_eq!(aktif(d), 0);
    }
}
