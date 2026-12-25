//! Sorok cip rakam skrin SystemUI supaya hanya island CusRom memaparkan rakaman. Cip kekal 'Active'
//! (cip "share to app" bagi unjuran yang sama terus ditekan), cuma `isHidden = true`.
//!
//! Dalam ScreenRecordChipViewModel, setiap `new OngoingActivityChipModel$Active(..., MASK)`
//! (konstruktor sintetik Kotlin dengan nilai lalai) mendapat isHidden 0 -> 1 dan bit 'guna nilai
//! lalai' untuk isHidden dipadam dari MASK. Bit dan kedudukan argumen dibaca dari kod konstruktor
//! itu sendiri. Mesti tepat dua tapak (Starting + Recording); selain itu: batal.
use crate::dex::{Code, Dex};
use crate::zip::Zip;
use crate::{batal, Res};
use std::collections::HashSet;

const VIEW_MODEL: &[u8] = b"Lcom/android/systemui/statusbar/chips/screenrecord/ui/viewmodel/ScreenRecordChipViewModel";
const ACTIVE: &str = "Lcom/android/systemui/statusbar/chips/ui/model/OngoingActivityChipModel$Active;";
const WANT_SITES: usize = 2;

/// invoke-direct/range.
const INVOKE_DIRECT_RANGE: u8 = 0x76;

struct Ctor {
    params: Vec<Vec<u8>>,
    /// Kedudukan argumen isHidden dan mask (this = 0).
    hidden: usize,
    mask: usize,
    bit: u16,
}

fn is_wide(p: &[&[u8]]) -> bool {
    p.iter().any(|t| *t == b"J" || *t == b"D")
}

fn ctor(d: &Dex) -> Option<Ctor> {
    let (mut full, mut synth) = (None, None);
    for (midx, off) in d.class_code(d.find_class(ACTIVE)?) {
        if d.method_name(midx) == b"<init>" {
            let params = d.signature(midx).1;
            let slot = if params.last() == Some(&&b"I"[..]) { &mut synth } else { &mut full };
            *slot = Some((midx, d.code(off), params));
        }
    }
    let ((full_idx, full, fp), (_, synth, sp)) = (full?, synth?);
    if is_wide(&fp) || is_wide(&sp) {
        return None;
    }
    // konstruktor penuh: iput-boolean param mana -> this.isHidden
    let this = full.regs - full.params;
    let mut k = 0;
    for pc in full.pcs() {
        let u = usize::from(full.ins[pc]);
        if u & 0xff == 0x5c && u >> 12 == this && d.field(full.ins[pc + 1].into()).1 == b"isHidden" {
            k = (u >> 8 & 0xf).checked_sub(this)?;
        }
    }
    if k == 0 || fp[k - 1] != b"Z" {
        return None;
    }
    // konstruktor sintetik: panggilan ke konstruktor penuh menunjukkan daftar yang membawa isHidden
    let (this, mask_reg, pcs) = (synth.regs - synth.params, synth.regs - 1, synth.pcs());
    let call = pcs.iter().rfind(|&&pc| {
        synth.op(pc) == INVOKE_DIRECT_RANGE
            && usize::from(synth.ins[pc + 1]) == full_idx
            && usize::from(synth.ins[pc] >> 8) == fp.len() + 1
    })?;
    let hidden_reg = usize::from(synth.ins[call + 2]) + k;
    // and-int/lit16 vT, vMask, BIT ; if-eqz vT ; move vHidden, ...
    let mut bit = 0u16;
    for w in pcs.windows(3) {
        let [a, b, c] = [w[0], w[1], w[2]].map(|pc| usize::from(synth.ins[pc]));
        let dst = match c & 0xff {
            0x01 => c >> 8 & 0xf,
            0x02 => c >> 8,
            _ => continue,
        };
        if a & 0xff == 0xd5 && a >> 12 == mask_reg && b & 0xff == 0x38 && b >> 8 == a >> 8 & 0xf && dst == hidden_reg {
            bit = synth.ins[w[0] + 1];
        }
    }
    let hidden = hidden_reg.checked_sub(this)?;
    if !bit.is_power_of_two() || hidden == 0 || *sp.get(hidden - 1)? != b"Z" {
        return None;
    }
    Some(Ctor { mask: sp.len(), params: sp.iter().map(|p| p.to_vec()).collect(), hidden, bit })
}

/// (daftar pertama, bilangan) yang ditulis oleh arahan; anggaran konservatif.
fn writes(code: &Code, pc: usize) -> (usize, usize) {
    let u = usize::from(code.ins[pc]);
    let (a4, a8) = (u >> 8 & 0xf, u >> 8);
    let wide = |r, w: bool| (r, if w { 2 } else { 1 });
    match code.op(pc) {
        op @ (0x01 | 0x07 | 0x12 | 0x20 | 0x21 | 0x23 | 0x52..=0x58 | 0x7b..=0x8f | 0xb0..=0xd7) => wide(
            a4,
            matches!(op, 0x53 | 0x7d | 0x80 | 0x81 | 0x83 | 0x85 | 0x86 | 0x88..=0x8c | 0xbb..=0xc5 | 0xcb..=0xcf),
        ),
        op @ (0x02 | 0x08 | 0x0a | 0x0c | 0x0d | 0x13..=0x15 | 0x1a..=0x1c | 0x1f | 0x22 | 0x44..=0x4a
        | 0x60..=0x66 | 0x90..=0xaf | 0xd8..=0xe2 | 0xfe | 0xff) => {
            wide(a8, matches!(op, 0x45 | 0x61 | 0x9b..=0xa5 | 0xab..=0xaf))
        }
        0x04 => (a4, 2),
        0x05 | 0x0b | 0x16..=0x19 => (a8, 2),
        op @ (0x03 | 0x06 | 0x09) => wide(code.ins[pc + 1].into(), op == 0x06),
        _ => (0, 0),
    }
}

/// return, throw, goto, switch, cmp dan if: penghujung blok lurus.
fn ends_block(op: u8) -> bool {
    matches!(op, 0x0e..=0x11 | 0x27..=0x3d)
}

/// Semua sasaran lompatan dalam kaedah.
fn jump_targets(code: &Code, pcs: &[usize]) -> HashSet<usize> {
    let mut out = HashSet::new();
    for &pc in pcs {
        let i16_at = |p: usize| isize::from(code.ins[p] as i16);
        let mut add = |rel: isize| out.insert(pc.wrapping_add_signed(rel));
        match code.op(pc) {
            0x28 => {
                add((code.ins[pc] as i16 >> 8).into());
            }
            0x29 | 0x32..=0x3d => {
                add(i16_at(pc + 1));
            }
            0x2a => {
                add(code.i32_at(pc + 1) as isize);
            }
            op @ (0x2b | 0x2c) => {
                let table = pc.wrapping_add_signed(code.i32_at(pc + 1) as isize);
                let n = usize::from(code.ins[table + 1]);
                let first = table + if op == 0x2b { 4 } else { 2 + 2 * n };
                for j in 0..n {
                    add(code.i32_at(first + 2 * j) as isize);
                }
            }
            _ => {}
        }
    }
    out
}

/// Nilai const/16 yang masih berada dalam `reg` sebelum arahan ke-`i`: (offset bait, nilai).
fn const_before(code: &Code, pcs: &[usize], i: usize, jumps: &HashSet<usize>, reg: usize) -> Option<(usize, u16)> {
    for &p in pcs[..i].iter().rev() {
        if ends_block(code.op(p)) {
            return None;
        }
        let (first, n) = writes(code, p);
        if (first..first + n).contains(&reg) {
            return (code.op(p) == 0x13).then(|| (code.start + 2 * p, code.ins[p + 1]));
        }
        if jumps.contains(&p) {
            return None;
        }
    }
    None
}

struct Site {
    hidden: (usize, u16),
    mask: (usize, u16),
    method: String,
}

fn sites(d: &Dex, ctor: &Ctor) -> Res<Vec<Site>> {
    let mut out = Vec::new();
    for class in (0..d.class_n).filter(|&c| d.class_name(c).starts_with(VIEW_MODEL)) {
        for (midx, off) in d.class_code(class) {
            let code = d.code(off);
            let pcs = code.pcs();
            let jumps = jump_targets(&code, &pcs);
            for (i, &pc) in pcs.iter().enumerate() {
                if code.op(pc) != INVOKE_DIRECT_RANGE || usize::from(code.ins[pc] >> 8) != ctor.params.len() + 1 {
                    continue;
                }
                let callee = code.ins[pc + 1].into();
                let (class, params) = d.signature(callee);
                if class != ACTIVE.as_bytes() || d.method_name(callee) != b"<init>" || params != ctor.params {
                    continue;
                }
                let base = usize::from(code.ins[pc + 2]);
                let value = |arg| const_before(&code, &pcs, i, &jumps, base + arg);
                let method = String::from_utf8_lossy(d.method_name(midx)).into_owned();
                let (Some(hidden), Some(mask)) = (value(ctor.hidden), value(ctor.mask)) else {
                    return batal(format!("{method}: nilai tak ditakrif oleh const/16 dalam blok lurus"));
                };
                out.push(Site { hidden, mask, method });
            }
        }
    }
    Ok(out)
}

pub fn patch(src: &str, dst: &str) -> Res {
    let mut zip = Zip::open(src)?;
    let mut found = None;
    for e in zip.entries.iter().filter(|e| e.is_dex()) {
        found = ctor(&Dex::new(zip.read(e)?)?);
        if found.is_some() {
            break;
        }
    }
    let Some(ctor) = found else {
        return batal("konstruktor OngoingActivityChipModel$Active tidak sepadan");
    };
    println!("[sysuipatch] konstruktor: isHidden arg {}, mask arg {}, bit {:#x}", ctor.hidden, ctor.mask, ctor.bit);
    let mut total = 0;
    for i in 0..zip.entries.len() {
        let e = &zip.entries[i];
        if !e.is_dex() {
            continue;
        }
        let mut d = Dex::new(zip.read(e)?)?;
        let found = sites(&d, &ctor)?;
        if found.is_empty() {
            continue;
        }
        for s in &found {
            let (hidden, mask) = (s.hidden.1, s.mask.1);
            if hidden != 0 || mask & ctor.bit == 0 {
                return batal(format!("{}: isHidden={hidden} mask={mask:#x} (bit {:#x})", s.method, ctor.bit));
            }
            d.put16(s.hidden.0 + 2, 1);
            d.put16(s.mask.0 + 2, mask & !ctor.bit);
            println!("[sysuipatch] {}: {}: isHidden 0 -> 1, mask {mask:#x} -> {:#x}", e.name, s.method, mask & !ctor.bit);
        }
        total += found.len();
        d.fix_checksums();
        zip.replace(i, &d.b)?;
    }
    if total != WANT_SITES {
        return batal(format!("dijangka {WANT_SITES} tapak, jumpa {total}"));
    }
    let (check, mut ok) = (zip.recheck()?, 0);
    for e in check.entries.iter().filter(|e| e.is_dex()) {
        let d = Dex::new(check.read(e)?)?;
        if !d.checksums_ok() {
            return batal(format!("checksum {}", e.name));
        }
        ok += sites(&d, &ctor)?.iter().filter(|s| s.hidden.1 == 1 && s.mask.1 & ctor.bit == 0).count();
    }
    if ok != WANT_SITES {
        return batal("pengesahan selepas patch gagal");
    }
    std::fs::write(dst, &zip.buf)?;
    println!("[sysuipatch] OK: cip rakam skrin SystemUI disembunyikan, susun atur zip & tandatangan dikekalkan");
    Ok(())
}
