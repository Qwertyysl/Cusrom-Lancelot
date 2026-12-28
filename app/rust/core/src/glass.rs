//! Latar kaca: gambar skrin dikecilkan, dikaburkan dan diwarnakan sekali semasa panel dibuka.
//!
//! Hasilnya beberapa ratus piksel sahaja; GPU membesarkannya dengan penapisan bilinear sebagai satu
//! tekstur legap, jadi tiada kabur masa nyata pada setiap bingkai.

/// Warna latar kaca. `tint` 0xRRGGBB dicampur sebanyak `mix` (0..=1), kemudian kecerahan 0..=255 dipetakan
/// ke `lo..=hi` supaya teks sentiasa kontras walau apa pun gambarnya, dan kepekatan warna didarab `chroma`.
#[derive(Clone, Copy)]
pub struct Look {
    pub tint: u32,
    pub mix: f32,
    pub lo: f32,
    pub hi: f32,
    pub chroma: f32,
}

impl Look {
    /// Tiada perubahan warna.
    pub const PLAIN: Look = Look { tint: 0, mix: 0.0, lo: 0.0, hi: 255.0, chroma: 1.0 };
}

fn luma(p: &[f32; 3]) -> f32 {
    0.2126 * p[0] + 0.7152 * p[1] + 0.0722 * p[2]
}

/// `src` RGBA8888 (`w` x `h`, `stride` bait sebaris) -> `out` RGBA8888 padat `ow` x `oh`, legap.
/// `radius` = jejari kabur dalam piksel keluaran. Pulang false jika saiz tidak masuk akal.
#[allow(clippy::too_many_arguments)]
pub fn backdrop(
    src: &[u8], w: usize, h: usize, stride: usize, out: &mut [u8], ow: usize, oh: usize, radius: usize, look: Look,
) -> bool {
    if ow == 0 || oh == 0 || w < ow || h < oh || stride < w * 4 {
        return false;
    }
    if src.len() < stride * (h - 1) + w * 4 || out.len() < ow * oh * 4 {
        return false;
    }
    let mut px = shrink(src, w, h, stride, ow, oh);
    // tiga laluan kotak = hampir Gauss
    let mut tmp = vec![[0f32; 3]; ow * oh];
    for _ in 0..3 {
        blur_rows(&px, &mut tmp, ow, radius);
        transpose(&tmp, &mut px, ow, oh);
        blur_rows(&px, &mut tmp, oh, radius);
        transpose(&tmp, &mut px, oh, ow);
    }
    let t = [(look.tint >> 16 & 255) as f32, (look.tint >> 8 & 255) as f32, (look.tint & 255) as f32];
    let mix = look.mix.clamp(0.0, 1.0);
    let gain = (look.hi - look.lo) / 255.0;
    for (o, p) in out.chunks_exact_mut(4).zip(&px) {
        let m: [f32; 3] = std::array::from_fn(|c| p[c] + (t[c] - p[c]) * mix);
        let l = luma(&m);
        let l2 = look.lo + l * gain;
        for c in 0..3 {
            o[c] = (l2 + (m[c] - l) * look.chroma + 0.5).clamp(0.0, 255.0) as u8;
        }
        o[3] = 255;
    }
    true
}

/// Purata kotak; paling banyak 4x4 sampel sekotak (kabur selepas ini menutup selebihnya).
fn shrink(src: &[u8], w: usize, h: usize, stride: usize, ow: usize, oh: usize) -> Vec<[f32; 3]> {
    const TAPS: usize = 4;
    let at = |i: usize, t: usize, n: usize, on: usize| ((2 * TAPS * i + 2 * t + 1) * n) / (2 * TAPS * on);
    let mut px = Vec::with_capacity(ow * oh);
    for y in 0..oh {
        let rows: [&[u8]; TAPS] = std::array::from_fn(|t| {
            let o = at(y, t, h, oh) * stride;
            &src[o..o + w * 4]
        });
        for x in 0..ow {
            let mut s = [0u32; 3];
            for t in 0..TAPS {
                let i = at(x, t, w, ow) * 4;
                for r in &rows {
                    for c in 0..3 {
                        s[c] += r[i + c] as u32;
                    }
                }
            }
            px.push(s.map(|v| v as f32 / (TAPS * TAPS) as f32));
        }
    }
    px
}

/// Kabur kotak mendatar dengan jumlah bergerak; tepi diulang.
fn blur_rows(src: &[[f32; 3]], dst: &mut [[f32; 3]], w: usize, r: usize) {
    let k = 1.0 / (2 * r + 1) as f32;
    for (s, d) in src.chunks_exact(w).zip(dst.chunks_exact_mut(w)) {
        let mut sum = [0f32; 3];
        for c in 0..3 {
            sum[c] = s[0][c] * r as f32 + (0..=r).map(|i| s[i.min(w - 1)][c]).sum::<f32>();
        }
        for x in 0..w {
            d[x] = sum.map(|v| v * k);
            let (a, b) = (&s[(x + r + 1).min(w - 1)], &s[x.saturating_sub(r)]);
            for c in 0..3 {
                sum[c] += a[c] - b[c];
            }
        }
    }
}

/// `src` w x h -> `dst` h x w.
fn transpose(src: &[[f32; 3]], dst: &mut [[f32; 3]], w: usize, h: usize) {
    for y in 0..h {
        for x in 0..w {
            dst[x * h + y] = src[y * w + x];
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const PLAIN: Look = Look::PLAIN;

    fn flat(w: usize, h: usize, stride: usize, c: [u8; 4]) -> Vec<u8> {
        let mut v = vec![0xAA; stride * h];
        for y in 0..h {
            for x in 0..w {
                v[y * stride + x * 4..][..4].copy_from_slice(&c);
            }
        }
        v
    }

    #[test]
    fn flat_stays_flat_and_padding_is_ignored() {
        let src = flat(120, 260, 128 * 4, [40, 90, 200, 0]);
        let mut out = vec![0; 10 * 20 * 4];
        assert!(backdrop(&src, 120, 260, 128 * 4, &mut out, 10, 20, 3, PLAIN));
        assert!(out.chunks_exact(4).all(|p| p == [40, 90, 200, 255]));
    }

    #[test]
    fn tint_and_chroma() {
        let src = flat(64, 64, 256, [100, 100, 200, 255]);
        let mut out = vec![0; 8 * 8 * 4];
        assert!(backdrop(&src, 64, 64, 256, &mut out, 8, 8, 1, Look { tint: 0xFF0000, mix: 1.0, ..PLAIN }));
        assert_eq!(out[..4], [255, 0, 0, 255]);
        assert!(backdrop(&src, 64, 64, 256, &mut out, 8, 8, 1, Look { chroma: 0.0, ..PLAIN }));
        assert!(out[0] == out[1] && out[1] == out[2]);
    }

    /// Nisbah kontras WCAG antara dua warna sRGB.
    fn contrast(a: [f32; 3], b: [f32; 3]) -> f32 {
        let rel = |c: [f32; 3]| {
            luma(&c.map(|v| {
                let v = v / 255.0;
                if v <= 0.04045 { v / 12.92 } else { ((v + 0.055) / 1.055).powf(2.4) }
            }))
        };
        let (a, b) = (rel(a) + 0.05, rel(b) + 0.05);
        if a > b { a / b } else { b / a }
    }

    /// Nilai yang dipakai Glass.java: teks utama >= 4.5 dan teks kedua >= 3.5 atas kaca dan atas jubin,
    /// untuk semua warna gambar.
    #[test]
    fn text_stays_readable_on_any_picture() {
        let dark = (Look { tint: 0x1B1B1F, mix: 0.25, lo: 14.0, hi: 62.0, chroma: 0.42 }, [227.0; 3], [199.0; 3], 0.13);
        let light = (Look { tint: 0xFBF8FD, mix: 0.25, lo: 196.0, hi: 247.0, chroma: 0.42 }, [27.0; 3], [70.0; 3], 0.50);
        let mut out = [0u8; 4];
        for (look, text, sub, tile) in [dark, light] {
            for i in 0..512usize {
                let c = [(i & 7) * 36, (i >> 3 & 7) * 36, (i >> 6) * 36].map(|v| v as u8);
                let src = [c[0], c[1], c[2], 255].repeat(16);
                assert!(backdrop(&src, 4, 4, 16, &mut out, 1, 1, 0, look));
                let bg: [f32; 3] = std::array::from_fn(|k| out[k] as f32);
                for bg in [bg, bg.map(|v| v + (255.0 - v) * tile)] {
                    assert!(contrast(text, bg) >= 4.5, "{c:?} {bg:?} {}", contrast(text, bg));
                    assert!(contrast(sub, bg) >= 3.5, "{c:?} {bg:?} {}", contrast(sub, bg));
                }
            }
        }
    }

    #[test]
    fn blur_spreads_symmetrically_and_keeps_energy() {
        // garis putih menegak di tengah
        let (w, h, ow, oh) = (240, 160, 31, 20);
        let mut src = flat(w, h, w * 4, [0, 0, 0, 255]);
        for y in 0..h {
            for x in 116..124 {
                src[(y * w + x) * 4..][..3].fill(255);
            }
        }
        let mut sharp = vec![0; ow * oh * 4];
        let mut soft = sharp.clone();
        assert!(backdrop(&src, w, h, w * 4, &mut sharp, ow, oh, 0, PLAIN));
        assert!(backdrop(&src, w, h, w * 4, &mut soft, ow, oh, 3, PLAIN));
        let row = |v: &[u8]| (0..ow).map(|x| v[(9 * ow + x) * 4] as i32).collect::<Vec<_>>();
        let (a, b) = (row(&sharp), row(&soft));
        assert!(b.iter().max() < a.iter().max() && b[10] > 0);
        assert!((0..ow).all(|x| (b[x] - b[ow - 1 - x]).abs() <= 1), "{b:?}");
        assert!((a.iter().sum::<i32>() - b.iter().sum::<i32>()).abs() < 20);
    }

    #[test]
    fn wide_radius_and_bad_sizes() {
        let src = flat(50, 50, 200, [9, 9, 9, 255]);
        let mut out = vec![0; 4 * 4 * 4];
        assert!(backdrop(&src, 50, 50, 200, &mut out, 4, 4, 40, PLAIN));
        assert_eq!(out[0], 9);
        assert!(!backdrop(&src, 50, 50, 199, &mut out, 4, 4, 1, PLAIN));
        assert!(!backdrop(&src[..9000], 50, 50, 200, &mut out, 4, 4, 1, PLAIN));
        assert!(!backdrop(&src, 50, 50, 200, &mut out, 0, 4, 1, PLAIN));
        assert!(!backdrop(&src, 50, 50, 200, &mut out, 5, 4, 1, PLAIN));
    }
}
