//! Warna label ikon home ikut tema sistem, bukan wallpaper.
//!
//! `Themes.getActivityThemeRes` memilih satu daripada enam tema aktiviti ikut petunjuk warna
//! wallpaper. Pemalar ID tema dalam kaedah itu ditukar supaya tema cerah sentiasa
//! `AppTheme.DarkText` dan tema gelap sentiasa `AppTheme.Dark`.
//!
//! R8 boleh menamakan semula atau meng-inline kaedah itu, jadi ia dikenal pasti melalui isinya:
//! kaedah yang memuatkan KEENAM-ENAM ID (`const`, atau `sget` medan `R$style`), setiap satu tepat
//! sekali. ID dibaca dari resources.arsc APK itu sendiri. Selain 1..=3 kaedah: batal.
use crate::dex::Dex;
use crate::zip::Zip;
use crate::{batal, Res};
use std::collections::HashMap;

const LIGHT: &str = "AppTheme.DarkText";
const DARK: &str = "AppTheme.Dark";
/// (gaya, gantiannya).
const STYLES: [(&str, &str); 6] = [
    ("AppTheme", LIGHT),
    ("AppTheme.DarkMainColor", LIGHT),
    (LIGHT, LIGHT),
    (DARK, DARK),
    ("AppTheme.Dark.DarkMainColor", DARK),
    ("AppTheme.Dark.DarkText", DARK),
];
const MAX_METHODS: usize = 3;

fn u16_at(b: &[u8], o: usize) -> usize {
    u16::from_le_bytes([b[o], b[o + 1]]).into()
}

fn u32_at(b: &[u8], o: usize) -> usize {
    u32::from_le_bytes([b[o], b[o + 1], b[o + 2], b[o + 3]]) as usize
}

/// Rentetan dalam ResStringPool pada `off`.
fn pool(b: &[u8], off: usize) -> Res<Vec<String>> {
    if u16_at(b, off) != 1 {
        return batal("resources.arsc: bukan string pool");
    }
    let (head, n) = (off + u16_at(b, off + 2), u32_at(b, off + 8));
    let (utf8, start) = (u32_at(b, off + 16) & 0x100 != 0, off + u32_at(b, off + 20));
    Ok((0..n)
        .map(|i| {
            let mut p = start + u32_at(b, head + 4 * i);
            if utf8 {
                let mut len = 0;
                for _ in 0..2 {
                    // panjang utf16, kemudian panjang utf8
                    len = b[p].into();
                    p += 1;
                    if len & 0x80 != 0 {
                        len = (len & 0x7f) << 8 | usize::from(b[p]);
                        p += 1;
                    }
                }
                String::from_utf8_lossy(&b[p..p + len]).into_owned()
            } else {
                let mut len = u16_at(b, p);
                p += 2;
                if len & 0x8000 != 0 {
                    len = (len & 0x7fff) << 16 | u16_at(b, p);
                    p += 2;
                }
                let units: Vec<u16> = (0..len).map(|k| u16_at(b, p + 2 * k) as u16).collect();
                String::from_utf16_lossy(&units)
            }
        })
        .collect())
}

/// {nama gaya: id} untuk pakej 0x7f.
fn style_ids(b: &[u8]) -> Res<HashMap<String, u32>> {
    if u16_at(b, 0) != 2 {
        return batal("bukan resources.arsc");
    }
    let mut ids = HashMap::new();
    let (mut p, size) = (u16_at(b, 2), u32_at(b, 4));
    while p < size {
        let (head, len) = (u16_at(b, p + 2), u32_at(b, p + 4));
        if len == 0 {
            return batal("resources.arsc: chunk kosong");
        }
        if u16_at(b, p) == 0x200 && u32_at(b, p + 8) == 0x7f {
            package(&b[p..p + len], head, &mut ids)?;
        }
        p += len;
    }
    Ok(ids)
}

fn package(b: &[u8], head: usize, ids: &mut HashMap<String, u32>) -> Res {
    let types = pool(b, u32_at(b, 268))?;
    let keys = pool(b, u32_at(b, 276))?;
    let type_base = if head >= 288 { u32_at(b, 284) } else { 0 };
    let mut q = head;
    while q < b.len() {
        let (h, len) = (u16_at(b, q + 2), u32_at(b, q + 4));
        if len == 0 {
            return batal("resources.arsc: chunk kosong");
        }
        let tid = usize::from(b[q + 8]);
        if u16_at(b, q) == 0x201 && types.get(tid.wrapping_sub(1 + type_base)).is_some_and(|t| t == "style") {
            let flags = b[q + 9];
            for i in 0..u32_at(b, q + 12) {
                let (idx, off) = if flags & 1 != 0 {
                    let o = q + h + 4 * i; // jarang: (indeks, offset/4)
                    (u16_at(b, o), Some(u16_at(b, o + 2) * 4))
                } else if flags & 2 != 0 {
                    (i, Some(u16_at(b, q + h + 2 * i)).filter(|&o| o != 0xffff).map(|o| o * 4))
                } else {
                    (i, Some(u32_at(b, q + h + 4 * i)).filter(|&o| o != 0xffff_ffff))
                };
                let Some(off) = off else { continue };
                let e = q + u32_at(b, q + 16) + off;
                let key = if u16_at(b, e + 2) & 8 != 0 { u16_at(b, e) } else { u32_at(b, e + 4) };
                let id = (0x7f << 24 | tid << 16 | idx) as u32;
                if *ids.entry(keys[key].clone()).or_insert(id) != id {
                    return batal(format!("resources.arsc: id bercanggah untuk {}", keys[key]));
                }
            }
        }
        q += len;
    }
    Ok(())
}

#[derive(Clone, Copy, PartialEq, Debug)]
enum Kind {
    Const,
    /// const/high16: tidak boleh dipatch.
    High16,
    Sget,
}

struct Site<'a> {
    style: &'a str,
    kind: Kind,
    /// Offset bait arahan dalam dex.
    at: usize,
}

struct Scan<'a> {
    /// [(indeks kaedah, rujukan gaya)] untuk kaedah yang merujuk mana-mana gaya.
    methods: Vec<(usize, Vec<Site<'a>>)>,
    fields: HashMap<&'a str, u16>,
}

fn scan<'a>(d: &Dex, ids: &'a HashMap<String, u32>) -> Scan<'a> {
    let by_id: HashMap<u32, &str> = ids.iter().map(|(k, v)| (*v, k.as_str())).collect();
    let mut by_field = HashMap::new();
    for i in 0..d.field_n {
        let (class, name) = d.field(i);
        if class.ends_with(b"/R$style;") && name.starts_with(b"AppTheme") {
            let name = String::from_utf8_lossy(name).replace('_', ".");
            if let (Some((k, _)), Ok(i)) = (ids.get_key_value(&name), u16::try_from(i)) {
                by_field.insert(i, k.as_str());
            }
        }
    }
    let mut methods = Vec::new();
    for (midx, off) in (0..d.class_n).flat_map(|c| d.class_code(c)) {
        let code = d.code(off);
        let sites: Vec<_> = code
            .pcs()
            .into_iter()
            .filter_map(|pc| {
                let (style, kind) = match code.op(pc) {
                    0x14 => (*by_id.get(&(code.i32_at(pc + 1) as u32))?, Kind::Const),
                    0x15 => (*by_id.get(&(u32::from(code.ins[pc + 1]) << 16))?, Kind::High16),
                    0x60 => (*by_field.get(&code.ins[pc + 1])?, Kind::Sget),
                    _ => return None,
                };
                Some(Site { style, kind, at: code.start + 2 * pc })
            })
            .collect();
        if !sites.is_empty() {
            methods.push((midx, sites));
        }
    }
    Scan { methods, fields: by_field.into_iter().map(|(i, n)| (n, i)).collect() }
}

/// Kaedah yang memuatkan keenam-enam gaya.
fn targets<'s, 'a>(s: &'s Scan<'a>) -> Res<Vec<&'s (usize, Vec<Site<'a>>)>> {
    let mut out = Vec::new();
    for m in &s.methods {
        if !STYLES.iter().all(|(n, _)| m.1.iter().any(|x| x.style == *n)) {
            continue;
        }
        if m.1.len() != STYLES.len() {
            return batal(format!("kaedah #{} ada rujukan gaya tambahan/berulang", m.0));
        }
        out.push(m);
    }
    Ok(out)
}

/// Bilangan kaedah yang sudah dipatch: tiga rujukan setiap tema gantian, tiada yang lain.
fn patched(s: &Scan) -> usize {
    let count = |v: &[Site], n| v.iter().filter(|x| x.style == n).count();
    s.methods.iter().filter(|(_, v)| v.len() == 6 && count(v, LIGHT) == 3 && count(v, DARK) == 3).count()
}

fn patch_dex(d: &mut Dex, ids: &HashMap<String, u32>) -> Res<usize> {
    let s = scan(d, ids);
    let (tg, before) = (targets(&s)?, patched(&s));
    for (midx, sites) in &tg {
        for x in sites {
            let Some((_, new)) = STYLES.iter().find(|(old, new)| *old == x.style && old != new) else { continue };
            match x.kind {
                Kind::Const => d.b[x.at + 2..x.at + 6].copy_from_slice(&ids[*new].to_le_bytes()),
                Kind::Sget => match s.fields.get(new) {
                    Some(&f) => d.put16(x.at + 2, f),
                    None => return batal(format!("medan R$style untuk {new} tiada dalam dex")),
                },
                Kind::High16 => return batal(format!("{} dimuat dengan const/high16", x.style)),
            }
        }
        println!("[launcherpatch] kaedah #{midx} ({})", String::from_utf8_lossy(d.method_name(*midx)));
    }
    if !tg.is_empty() {
        let after = scan(d, ids);
        if !targets(&after)?.is_empty() || patched(&after) != before + tg.len() {
            return batal("semakan selepas patch gagal");
        }
        d.fix_checksums();
    }
    Ok(tg.len())
}

pub fn patch(src: &str, dst: &str) -> Res {
    let mut zip = Zip::open(src)?;
    let ids = style_ids(&zip.find("resources.arsc")?)?;
    let mut uniq: Vec<u32> = STYLES.iter().filter_map(|(n, _)| ids.get(*n).copied()).collect();
    uniq.sort_unstable();
    uniq.dedup();
    if uniq.len() != STYLES.len() {
        return batal("gaya AppTheme* tiada atau id tidak unik dalam resources.arsc");
    }
    let mut total = 0;
    for i in 0..zip.entries.len() {
        if !zip.entries[i].is_dex() {
            continue;
        }
        let mut d = Dex::new(zip.read(&zip.entries[i])?)?;
        let n = patch_dex(&mut d, &ids)?;
        if n > 0 {
            zip.replace(i, &d.b)?;
            total += n;
        }
    }
    if !(1..=MAX_METHODS).contains(&total) {
        return batal(format!("dijangka 1..{MAX_METHODS} kaedah sasaran, jumpa {total}"));
    }
    let check = zip.recheck()?;
    for e in check.entries.iter().filter(|e| e.is_dex()) {
        let d = Dex::new(check.read(e)?)?;
        if !d.checksums_ok() || !targets(&scan(&d, &ids))?.is_empty() {
            return batal(format!("semakan akhir {}", e.name));
        }
    }
    std::fs::write(dst, &zip.buf)?;
    println!("[launcherpatch] OK: {total} kaedah dipatch; label home ikut tema sistem");
    Ok(())
}
