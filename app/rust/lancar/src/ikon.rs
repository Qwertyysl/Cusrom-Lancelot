//! Ikon: bentuk (topeng tepi halus), plat untuk ikon lama, dan warna tema.

/// Liputan titik (x, y) dalam -1..1; `px` = saiz satu piksel dalam unit itu.
fn liputan(bentuk: u8, x: f32, y: f32, px: f32) -> f32 {
    let (x, y) = (x.abs(), y.abs());
    let d = match bentuk {
        0 => (x * x + y * y).sqrt() - 1.0,
        1 => {   // superelips: tepi rata, sudut selanjar
            let (a, b) = (x.powi(4), y.powi(4));
            let f = a * x + b * y - 1.0;
            let g = 5.0 * (a * a + b * b).sqrt();
            if g < 1e-4 { -1.0 } else { f / g }
        }
        _ => {
            const R: f32 = 0.28;
            let (qx, qy) = (x - 1.0 + R, y - 1.0 + R);
            (qx.max(0.0).powi(2) + qy.max(0.0).powi(2)).sqrt() + qx.max(qy).min(0.0) - R
        }
    };
    (0.5 - d / px).clamp(0.0, 1.0)
}

/// Piksel RGBA pradarab, `n` x `n`, `lebar` piksel setiap baris.
pub fn topeng(p: &mut [i32], n: usize, lebar: usize, bentuk: u8) {
    let px = 2.0 / n as f32;
    let suku: Vec<u32> = (0..n * n.div_ceil(2)).map(|i| {
        let c = |k: usize| (k as f32 + 0.5) * px - 1.0;
        (liputan(bentuk, c(i % n), c(i / n), px) * 256.0) as u32
    }).collect();
    for y in 0..n {
        let s = &suku[y.min(n - 1 - y) * n..][..n];
        for (v, &a) in p[y * lebar..][..n].iter_mut().zip(s) {
            if a == 256 { continue; }
            // dua saluran sekali gus
            let u = *v as u32;
            let (rb, ga) = ((u & 0xff00ff) * a >> 8 & 0xff00ff, (u >> 8 & 0xff00ff) * a & 0xff00ff00);
            *v = (rb | ga) as i32;
        }
    }
}

/// Ikon lama tanpa latar: warna plat daripada purata warnanya yang dicerahkan, supaya ikon itu tetap jelas.
pub fn plat(p: &[i32], n: usize, lebar: usize) -> [u8; 3] {
    let (mut s, mut w) = ([0u64; 3], 0u64);
    for y in (0..n).step_by(3) { for &v in p[y * lebar..][..n].iter().step_by(3) {
        let [r, g, b, a] = v.to_le_bytes();
        if a > 200 { s[0] += r as u64; s[1] += g as u64; s[2] += b as u64; w += 1; }
    } }
    if w == 0 { return [240; 3]; }
    s.map(|v| (v as f32 / w as f32 * 0.14 + 255.0 * 0.86) as u8)
}
