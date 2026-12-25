//! "Auto-confirm PIN" (terus buka bila PIN betul) untuk PIN 4 digit; asal Android hanya >= 6 digit.
//!
//! SATU nombor sahaja diubah: `MIN_AUTO_PIN_REQUIREMENT_LENGTH`, dikompil sebagai
//! `const/4 vX, #6` + `if-lt/ge/gt/le`, ditukar ke `#4`, dan hanya dalam kaedah yang disenaraikan
//! dengan bilangan tapak yang tepat. Selain itu: batal, ROM dibina tanpa patch.
use crate::dex::Dex;
use crate::zip::Zip;
use crate::{batal, Res};

const OLD: u16 = 6;
const NEW: u16 = 4;

/// system_server: panjang PIN disimpan. Kaedah dikenal pasti melalui panggilan ke `CALLEE`.
const MANAGER: &str = "Lcom/android/server/locksettings/SyntheticPasswordManager;";
const CALLEE: &[u8] = b"isAutoPinConfirmSettingEnabled";

/// Settings: pilihan "Auto-confirm" dipapar/kekal untuk PIN >= 4 dan ditanda lalai untuk PIN 4 digit.
/// (kelas, kaedah, bilangan tapak dijangka)
const SETTINGS: [(&str, &[&str], usize); 2] = [
    (
        "Lcom/android/settings/password/ChooseLockPassword$ChooseLockPasswordFragment;",
        &["isAutoPinConfirmPossible", "setAutoPinConfirmOption"],
        2,
    ),
    (
        "Lcom/android/settings/security/screenlock/AutoPinConfirmPreferenceController;",
        &["isPinLengthEligibleForAutoConfirmation"],
        1,
    ),
];

/// Tapak `const/4 vX, #value` yang terus diikuti perbandingan if menggunakan vX: [(offset, kaedah)].
fn sites(d: &Dex, class: usize, value: u16, pick: &dyn Fn(&Dex, usize, &[usize]) -> bool) -> Vec<(usize, String)> {
    let mut out = Vec::new();
    for (midx, off) in d.class_code(class) {
        let code = d.code(off);
        let pcs = code.pcs();
        let calls: Vec<usize> = pcs
            .iter()
            .filter(|&&p| matches!(code.op(p), 0x6e..=0x72 | 0x74..=0x78))
            .map(|&p| code.ins[p + 1].into())
            .collect();
        if !pick(d, midx, &calls) {
            continue;
        }
        for w in pcs.windows(2) {
            let (u, next) = (code.ins[w[0]], code.ins[w[1]]);
            let reg = u >> 8 & 0xf;
            if u & 0xff == 0x12
                && u >> 12 == value
                && matches!(next as u8, 0x32..=0x37)
                && [next >> 8 & 0xf, next >> 12].contains(&reg)
            {
                out.push((code.start + 2 * w[0], String::from_utf8_lossy(d.method_name(midx)).into_owned()));
            }
        }
    }
    out
}

fn apply(d: &mut Dex, sites: &[(usize, String)]) {
    for (off, _) in sites {
        let u = d.u16_at(*off);
        d.put16(*off, u & 0x0fff | NEW << 12);
    }
    d.fix_checksums();
}

pub fn services(src: &str, dst: &str) -> Res {
    let zip = Zip::open(src)?;
    let calls = |d: &Dex, _: usize, calls: &[usize]| calls.iter().any(|&m| d.method_name(m) == CALLEE);
    let mut any = false;
    for (i, e) in zip.entries.iter().enumerate().filter(|(_, e)| e.is_dex()) {
        any = true;
        let mut d = Dex::new(zip.read(e)?)?;
        let Some(class) = d.find_class(MANAGER) else { continue };
        let found = sites(&d, class, OLD, &calls);
        println!("[dexpatch] {}: kelas dijumpai, tapak calon: {found:?}", e.name);
        if found.len() != 1 {
            return batal(format!("dijangka 1 tapak, jumpa {}", found.len()));
        }
        apply(&mut d, &found);
        let d = Dex::new(d.b)?;
        if !d.checksums_ok() || sites(&d, class, NEW, &calls).len() != 1 || !sites(&d, class, OLD, &calls).is_empty() {
            return batal("pengesahan selepas patch gagal");
        }
        std::fs::write(dst, zip.rewrite(i, &d.b)?)?;
        println!("[dexpatch] OK: {}() had PIN {OLD} -> {NEW} dalam {}", found[0].1, e.name);
        return Ok(());
    }
    if any {
        batal(format!("kelas {MANAGER} tidak dijumpai"))
    } else {
        batal("jar tiada classes.dex (mungkin di-strip oleh dexpreopt)")
    }
}

/// Tapak lama untuk setiap sasaran Settings dalam satu dex.
fn settings_sites(d: &Dex) -> [Vec<(usize, String)>; 2] {
    SETTINGS.map(|(class, methods, _)| {
        let named = |d: &Dex, m: usize, _: &[usize]| methods.iter().any(|n| n.as_bytes() == d.method_name(m));
        d.find_class(class).map(|c| sites(d, c, OLD, &named)).unwrap_or_default()
    })
}

pub fn settings(src: &str, dst: &str) -> Res {
    let mut zip = Zip::open(src)?;
    let mut done = [0; 2];
    for i in 0..zip.entries.len() {
        let e = &zip.entries[i];
        if !e.is_dex() {
            continue;
        }
        let mut d = Dex::new(zip.read(e)?)?;
        let found = settings_sites(&d);
        for (n, f) in done.iter_mut().zip(&found) {
            *n += f.len();
        }
        let found = found.concat();
        if found.is_empty() {
            continue;
        }
        println!("[dexpatch] {}: {:?}", e.name, found.iter().map(|f| &f.1).collect::<Vec<_>>());
        apply(&mut d, &found);
        zip.replace(i, &d.b)?;
    }
    for ((class, _, want), n) in SETTINGS.iter().zip(done) {
        if n != *want {
            return batal(format!("{class} dijangka {want} tapak, jumpa {n}"));
        }
    }
    let check = zip.recheck()?;
    for e in check.entries.iter().filter(|e| e.is_dex()) {
        let d = Dex::new(check.read(e)?)?;
        if !d.checksums_ok() || settings_sites(&d).iter().any(|s| !s.is_empty()) {
            return batal(format!("semakan akhir {}", e.name));
        }
    }
    std::fs::write(dst, &zip.buf)?;
    println!("[dexpatch] OK: settings, PIN {OLD} -> {NEW}, susun atur zip & tandatangan dikekalkan");
    Ok(())
}
