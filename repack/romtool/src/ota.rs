//! Tandatangan "whole-file" zip OTA (format `signapk -w`). CMS dibuat oleh `openssl`.
//!
//! Komen EOCD = CMS SignedData (DER, detached, SHA-256) + footer [jumlah, 0xFFFF, jumlah].
//! Data ditandatangani = seluruh fail sehingga (tidak termasuk) medan panjang komen EOCD.
use crate::Res;
use sha2::{Digest, Sha256};
use std::process::Command;

const EOCD: &[u8] = b"PK\x05\x06";

fn has_eocd(b: &[u8]) -> bool {
    b.windows(4).any(|w| w == EOCD)
}

pub fn sign(src: &str, dst: &str, key: &str, cert: &str) -> Res {
    let mut data = std::fs::read(src)?;
    let n = data.len();
    if n < 22 || &data[n - 22..n - 18] != EOCD || data[n - 2..] != [0, 0] {
        return Err("zip mesti tanpa komen (EOCD di hujung fail)".into());
    }
    data.truncate(n - 2);
    let t = tempfile::tempdir()?;
    let (dp, sp) = (t.path().join("d"), t.path().join("s"));
    std::fs::write(&dp, &data)?;
    let st = Command::new("openssl")
        .args(["cms", "-sign", "-binary", "-noattr", "-nosmimecap", "-md", "sha256", "-in"])
        .arg(&dp)
        .args(["-signer", cert, "-inkey", key, "-outform", "DER", "-out"])
        .arg(&sp)
        .status()?;
    if !st.success() {
        return Err("openssl cms gagal".into());
    }
    let mut comment = std::fs::read(&sp)?;
    let total = u16::try_from(comment.len() + 6).map_err(|_| "tandatangan terlalu besar")?;
    for v in [total, 0xFFFF, total] {
        comment.extend(v.to_le_bytes());
    }
    if has_eocd(&comment) {
        return Err("tandatangan mengandungi penanda EOCD (jarang) — jana semula kunci".into());
    }
    data.extend(total.to_le_bytes());
    data.extend(comment);
    std::fs::write(dst, &data)?;
    println!("[sign] {dst}: {n} -> {} bait", data.len());
    Ok(())
}

pub fn verify(path: &str, cert: &str) -> Res {
    let b = std::fs::read(path)?;
    let n = b.len();
    if n < 28 || b[n - 4..n - 2] != [0xff, 0xff] {
        return Err("tiada footer tandatangan".into());
    }
    let u16_at = |o: usize| usize::from(u16::from_le_bytes([b[o], b[o + 1]]));
    let (sig, comment) = (u16_at(n - 6), u16_at(n - 2));
    if sig <= 6 || sig > comment || comment + 22 > n {
        return Err("footer rosak".into());
    }
    let eocd = n - comment - 22;
    if &b[eocd..eocd + 4] != EOCD {
        return Err("EOCD tidak di tempat dijangka".into());
    }
    if has_eocd(&b[eocd + 4..]) {
        return Err("penanda EOCD dalam komen".into());
    }
    let signed = &b[..eocd + 20];
    let t = tempfile::tempdir()?;
    let (dp, sp) = (t.path().join("d"), t.path().join("s"));
    std::fs::write(&dp, signed)?;
    std::fs::write(&sp, &b[n - sig..n - 6])?;
    let r = Command::new("openssl")
        .args(["cms", "-verify", "-binary", "-inform", "DER", "-in"])
        .arg(&sp)
        .arg("-content")
        .arg(&dp)
        .args(["-certfile", cert, "-CAfile", cert, "-purpose", "any", "-out", "/dev/null"])
        .output()?;
    let hash: String = Sha256::digest(signed)[..8].iter().map(|x| format!("{x:02x}")).collect();
    let msg = String::from_utf8_lossy(&r.stderr);
    println!("[verify] sha256(data)={hash}… {}", msg.trim());
    if r.status.success() { Ok(()) } else { Err("tandatangan tidak sah".into()) }
}
