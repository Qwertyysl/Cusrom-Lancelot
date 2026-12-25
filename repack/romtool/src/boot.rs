//! boot.img (header v2, lancelot) dan vbmeta.img.
use crate::Res;
use sha1::{Digest, Sha1};

fn u32_at(b: &[u8], o: usize) -> usize {
    u32::from_le_bytes([b[o], b[o + 1], b[o + 2], b[o + 3]]) as usize
}

fn put32(b: &mut [u8], o: usize, v: usize) {
    b[o..o + 4].copy_from_slice(&(v as u32).to_le_bytes());
}

const HEADER: usize = 1660;
const ID: usize = 576;
const DTBO_OFFSET: usize = 1636;
/// (nama, offset medan saiz dalam header), mengikut susunan dalam imej.
const SECTIONS: [(&str, usize); 5] =
    [("kernel", 8), ("ramdisk", 16), ("second", 24), ("recovery_dtbo", 1632), ("dtb", 1648)];

struct Boot<'a> {
    header: Vec<u8>,
    page: usize,
    secs: [&'a [u8]; 5],
}

fn parse(d: &[u8]) -> Res<Boot<'_>> {
    if !d.starts_with(b"ANDROID!") || d.len() < HEADER {
        return Err("bukan boot.img Android".into());
    }
    let ver = u32_at(d, 40);
    if ver != 2 {
        return Err(format!("header v{ver} — alat ini hanya untuk v2 (lancelot)").into());
    }
    let page = u32_at(d, 36);
    if page < HEADER || !page.is_power_of_two() {
        return Err(format!("saiz page pelik: {page}").into());
    }
    let mut off = page; // header ambil satu page
    let mut secs = [&d[..0]; 5];
    for (s, (name, field)) in secs.iter_mut().zip(SECTIONS) {
        let size = u32_at(d, field);
        *s = d.get(off..off + size).ok_or_else(|| format!("{name} melepasi hujung imej"))?;
        off += size.next_multiple_of(page);
    }
    Ok(Boot { header: d[..HEADER].to_vec(), page, secs })
}

fn build(b: &Boot, total: usize) -> Res<Vec<u8>> {
    let mut h = b.header.clone();
    let mut sha = Sha1::new();
    let (mut body, mut dtbo) = (Vec::new(), 0);
    for (i, (s, (_, field))) in b.secs.iter().zip(SECTIONS).enumerate() {
        sha.update(s);
        sha.update((s.len() as u32).to_le_bytes());
        put32(&mut h, field, s.len());
        if i == 3 {
            dtbo = b.page + body.len();
        }
        body.extend_from_slice(s);
        body.resize(body.len().next_multiple_of(b.page), 0);
    }
    h[ID..ID + 32].fill(0);
    h[ID..ID + 20].copy_from_slice(&sha.finalize());
    if !b.secs[3].is_empty() {
        // offset mutlak recovery_dtbo berubah bila saiz kernel/ramdisk berubah
        h[DTBO_OFFSET..DTBO_OFFSET + 8].copy_from_slice(&(dtbo as u64).to_le_bytes());
    }
    h.resize(b.page, 0);
    h.append(&mut body);
    if h.len() > total {
        return Err(format!("boot.img baru ({}) lebih besar dari partition ({total})", h.len()).into());
    }
    // AVB footer lama sengaja dibuang; vbmeta di-set --disable-verification oleh langkah repack
    h.resize(total, 0);
    Ok(h)
}

pub fn info(path: &str) -> Res {
    let d = std::fs::read(path)?;
    let b = parse(&d)?;
    println!("header v2  page {}  fail {} bait", b.page, d.len());
    for (s, (name, _)) in b.secs.iter().zip(SECTIONS) {
        println!("  {name:14} {:>10} bait", s.len());
    }
    let cmd = String::from_utf8_lossy(&d[64..576]);
    println!("  cmdline: {}", cmd.trim_end_matches('\0'));
    let avb = d.len() >= 64 && d[d.len() - 64..].starts_with(b"AVBf");
    println!("  AVB footer: {}", if avb { "ada" } else { "tiada" });
    Ok(())
}

pub fn replace_kernel(boot: &str, kernel: &str, out: &str) -> Res {
    let (d, k) = (std::fs::read(boot)?, std::fs::read(kernel)?);
    let mut b = parse(&d)?;
    if !k.starts_with(&[0x1f, 0x8b]) {
        return Err("kernel bukan Image.gz (gzip) — lancelot guna Image.gz".into());
    }
    let old = b.secs[0].len();
    b.secs[0] = &k;
    std::fs::write(out, build(&b, d.len())?)?;
    println!("[boot] kernel {old} -> {} bait, ditulis {out}", k.len());
    Ok(())
}

pub fn vbmeta_flags(path: &str, out: Option<&str>, disable: bool) -> Res {
    let mut d = std::fs::read(path)?;
    if !d.starts_with(b"AVB0") || d.len() < 124 {
        return Err("bukan vbmeta.img".into());
    }
    let mut flags = u32::from_be_bytes([d[120], d[121], d[122], d[123]]);
    println!("[vbmeta] flags sekarang: {flags} (1=hashtree off, 2=verification off)");
    if let Some(out) = out {
        if disable {
            flags |= 2;
        }
        d[120..124].copy_from_slice(&flags.to_be_bytes());
        std::fs::write(out, d)?;
        println!("[vbmeta] flags baru: {flags} -> {out}");
    }
    Ok(())
}
