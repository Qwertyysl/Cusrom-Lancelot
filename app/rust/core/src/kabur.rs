//! Kabur kotak tiga laluan (hampir Gaussian) pada piksel RGBA pradarab, di tempat. Latar skrin kunci dikira sekali sahaja.

/// Satu garisan `n` piksel berjarak `langkah` bait bermula `at`; `t` ialah salinan kerja.
fn garis(px: &mut [u8], at: usize, langkah: usize, n: usize, r: usize, t: &mut Vec<[u32; 4]>) {
    t.clear();
    t.extend((0..n).map(|i| { let o = at + i * langkah; [px[o] as u32, px[o + 1] as u32, px[o + 2] as u32, px[o + 3] as u32] }));
    let d = (2 * r + 1) as u32;
    let mut s = [d / 2; 4];
    for k in 0..=2 * r { let v = t[k.saturating_sub(r).min(n - 1)]; for c in 0..4 { s[c] += v[c]; } }
    for i in 0..n {
        let o = at + i * langkah;
        let (masuk, keluar) = (t[(i + r + 1).min(n - 1)], t[i.saturating_sub(r)]);
        for c in 0..4 { px[o + c] = (s[c] / d) as u8; s[c] = s[c] + masuk[c] - keluar[c]; }
    }
}

pub fn kabur(px: &mut [u8], w: usize, h: usize, stride: usize, r: usize) -> bool {
    if w == 0 || h == 0 || r == 0 || stride < w * 4 || px.len() < stride * (h - 1) + w * 4 { return false; }
    let mut t = Vec::with_capacity(w.max(h));
    for _ in 0..3 {
        for y in 0..h { garis(px, y * stride, 4, w, r, &mut t); }
        for x in 0..w { garis(px, x * 4, stride, h, r, &mut t); }
    }
    true
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn rata_kekal_dan_jumlah_terjaga() {
        let (w, h, s) = (21, 17, 21 * 4 + 8);
        let mut a = vec![77u8; s * h];
        assert!(kabur(&mut a, w, h, s, 2) && a.iter().all(|&v| v == 77));
        let mut b = vec![0u8; s * h];
        for c in 0..4 { b[8 * s + 10 * 4 + c] = 255; }
        assert!(kabur(&mut b, w, h, s, 2));
        let p = |x: usize, y: usize| b[y * s + x * 4] as i32;
        assert!(p(10, 8) > p(12, 8) && p(12, 8) > 0 && p(8, 8) == p(12, 8) && p(10, 6) == p(12, 8) && p(18, 8) == 0);
        // pradarab: warna tidak pernah melebihi alfa
        assert!(b.chunks(s).all(|r| r[..w * 4].chunks(4).all(|q| q[0] <= q[3])));
        assert!(!kabur(&mut b, w, h + 1, s, 2) && kabur(&mut [9, 9, 9, 9], 1, 1, 4, 2));
    }
}
