//! Suntingan foto: pelarasan dan penapis terus pada RGBA8. Kesan setempat (bayang, sorotan, ketajaman) memakai
//! peta terang yang dikira sekali; selebihnya piksel demi piksel, jadi satu laluan sahaja walaupun semua dipakai.
use crate::par;

/// Susunan nilai dalam `Params::new` (semuanya -1..1 kecuali yang dinyatakan).
pub const COUNT: usize = 14;

pub struct Params {
    exposure: f32,
    contrast: f32,
    highlights: f32,
    shadows: f32,
    warmth: f32,
    tint: f32,
    saturation: f32,
    vibrance: f32,
    sharp: f32,
    fade: f32,
    grain: f32,
    look: &'static Look,
    /// Kekuatan penapis 0..1.
    amount: f32,
}

/// Gaya: kontras, tepu, hangat, pudar, warna bayang dan sorotan (tambah pada gamma), mono.
struct Look {
    contrast: f32,
    sat: f32,
    warm: f32,
    fade: f32,
    low: [f32; 3],
    high: [f32; 3],
    mono: bool,
}

const fn look(contrast: f32, sat: f32, warm: f32, fade: f32, low: [f32; 3], high: [f32; 3], mono: bool) -> Look {
    Look { contrast, sat, warm, fade, low, high, mono }
}

const Z: [f32; 3] = [0.0; 3];
/// 0 = asal. Susunan sama dengan nama dalam EditActivity.
static LOOKS: [Look; 12] = [
    look(0.0, 0.0, 0.0, 0.0, Z, Z, false),
    look(0.22, 0.35, 0.02, 0.0, Z, Z, false),                                          // Terang
    look(0.06, 0.08, 0.30, 0.0, [0.02, 0.0, -0.02], [0.03, 0.015, -0.02], false),      // Hangat
    look(0.08, 0.02, -0.28, 0.0, [-0.02, 0.0, 0.03], [-0.01, 0.01, 0.02], false),      // Sejuk
    look(0.14, -0.08, 0.10, 0.35, [-0.015, 0.02, 0.03], [0.04, 0.02, -0.03], false),   // Filem
    look(-0.12, -0.25, 0.04, 0.70, [0.02, 0.02, 0.03], [0.02, 0.01, 0.0], false),      // Pudar
    look(0.18, 0.10, 0.16, 0.10, [-0.03, 0.015, 0.05], [0.07, 0.025, -0.05], false),   // Senja
    look(0.10, 0.06, -0.06, 0.15, [-0.02, 0.03, 0.0], [0.01, 0.03, -0.02], false),     // Hutan
    look(-0.02, 0.05, 0.05, 0.25, [0.03, -0.005, 0.02], [0.05, 0.0, 0.025], false),    // Mawar
    look(0.08, 0.0, 0.0, 0.10, Z, Z, true),                                            // Mono
    look(0.42, 0.0, 0.0, 0.0, Z, Z, true),                                             // Noir
    look(0.04, 0.0, 0.0, 0.30, [0.06, 0.02, -0.03], [0.05, 0.015, -0.06], true),       // Sepia
];

impl Params {
    pub fn new(v: &[f32]) -> Option<Params> {
        let v: &[f32; COUNT] = v.try_into().ok()?;
        if v.iter().any(|x| !x.is_finite()) {
            return None;
        }
        let c = v.map(|x| x.clamp(-1.0, 1.0));
        Some(Params {
            exposure: c[0],
            contrast: c[1],
            highlights: c[2],
            shadows: c[3],
            warmth: c[4],
            tint: c[5],
            saturation: c[6],
            vibrance: c[7],
            sharp: c[8].max(0.0),
            fade: c[9].max(0.0),
            grain: c[10].max(0.0),
            look: LOOKS.get(v[11].max(0.0) as usize)?,
            amount: c[12].max(0.0),
        })
    }

    fn idle(&self) -> bool {
        let p = [
            self.exposure, self.contrast, self.highlights, self.shadows, self.warmth, self.tint, self.saturation, self.vibrance,
            self.sharp, self.fade, self.grain,
        ];
        p.iter().all(|&v| v == 0.0) && (self.amount == 0.0 || std::ptr::eq(self.look, &LOOKS[0]))
    }
}

fn to_linear(v: f32) -> f32 {
    if v <= 0.04045 { v / 12.92 } else { ((v + 0.055) / 1.055).powf(2.4) }
}

fn to_gamma(v: f32) -> f32 {
    if v <= 0.003_130_8 { v * 12.92 } else { 1.055 * v.powf(1.0 / 2.4) - 0.055 }
}

fn luma(p: &[u8]) -> f32 {
    (p[0] as f32 * 0.299 + p[1] as f32 * 0.587 + p[2] as f32 * 0.114) / 255.0
}

/// Terang kabur bersaiz kecil: asas untuk mengangkat bayang tanpa meratakan butiran.
struct Base {
    w: usize,
    h: usize,
    d: Vec<f32>,
}

const STEP: usize = 16;

impl Base {
    fn new(px: &[u8], stride: usize, w: usize, h: usize) -> Base {
        let step = STEP.min(w.min(h).div_ceil(8)).max(1);
        let (bw, bh) = (w.div_ceil(step), h.div_ceil(step));
        let mut d = vec![0f32; bw * bh];
        par::rows(&mut d, bw, || (), |_, y, row| {
            for (x, o) in row.iter_mut().enumerate() {
                let (mut s, mut n) = (0f32, 0f32);
                for yy in (y * step..((y + 1) * step).min(h)).step_by((step / 4).max(1)) {
                    for xx in (x * step..((x + 1) * step).min(w)).step_by((step / 4).max(1)) {
                        s += luma(&px[yy * stride + xx * 4..]);
                        n += 1.0;
                    }
                }
                *o = s / n;
            }
        });
        let r = (bw.min(bh) / 24).max(1);
        for _ in 0..2 {
            d = crate::subject::boxed(&d, bw, bh, r);
        }
        Base { w: bw, h: bh, d }
    }
}

/// Terapkan pada gambar `px` (RGBA8 legap, jarak baris `stride` bait) di tempatnya.
pub fn apply(p: &Params, px: &mut [u8], stride: usize, w: usize, h: usize) -> bool {
    if w < 2 || h < 2 || stride < w * 4 || px.len() < stride * (h - 1) + w * 4 {
        return false;
    }
    if p.idle() {
        return true;
    }
    let (lk, am) = (p.look, p.amount);
    let warm = p.warmth + lk.warm * am;
    // imbangan putih dalam cahaya linear, luminans kelabu kekal
    let g = [1.0 + 0.32 * warm + 0.10 * p.tint, 1.0 - 0.16 * p.tint, 1.0 - 0.36 * warm + 0.10 * p.tint];
    let k = 1.0 / (0.2126 * g[0] + 0.7152 * g[1] + 0.0722 * g[2]);
    let ev = 2f32.powf(p.exposure * 1.8);
    let lut: [Vec<f32>; 3] = g.map(|g| {
        let top = g * k * ev;
        (0..256)
            .map(|i| {
                let v = to_linear(i as f32 / 255.0) * top;
                // bahu lembut: sorotan yang diterangkan dimampatkan supaya putih kekal putih, bukan terpotong mendadak
                const S: f32 = 0.6;
                let v = if top > 1.0 && v > S {
                    let (t, m) = ((v - S) / (top - S), (top - S) / (1.0 - S));
                    S + (1.0 - S) * t * m / (1.0 + (m - 1.0) * t)
                } else {
                    v
                };
                to_gamma(v)
            })
            .collect()
    });
    let local = p.highlights != 0.0 || p.shadows != 0.0;
    let base = local.then(|| Base::new(px, stride, w, h));
    let y8: Vec<u8> = if p.sharp > 0.0 {
        let mut y8 = vec![0u8; w * h];
        let src = &*px;
        par::rows(&mut y8, w, || (), |_, y, row| {
            for (o, q) in row.iter_mut().zip(src[y * stride..].chunks_exact(4)) {
                *o = (luma(q) * 255.0 + 0.5) as u8;
            }
        });
        y8
    } else {
        vec![]
    };
    let contrast = p.contrast * 0.55 + lk.contrast * am;
    let fade = p.fade * 0.16 + lk.fade * am * 0.12;
    let sat = (1.0 + p.saturation) * (1.0 + lk.sat * am);
    let mono = if lk.mono { am } else { 0.0 };
    let (low, high) = (lk.low.map(|v| v * am), lk.high.map(|v| v * am));
    let sharp = p.sharp * 1.6;
    let grain = p.grain * 0.09;
    par::each(px.chunks_mut(stride).take(h).enumerate(), || (), |_, (y, row)| {
        for x in 0..w {
            let q = &mut row[x * 4..x * 4 + 4];
            let mut c = [lut[0][q[0] as usize], lut[1][q[1] as usize], lut[2][q[2] as usize]];
            if let Some(b) = &base {
                let (fx, fy) = ((x as f32 + 0.5) * b.w as f32 / w as f32 - 0.5, (y as f32 + 0.5) * b.h as f32 / h as f32 - 0.5);
                let (fx, fy) = (fx.clamp(0.0, b.w as f32 - 1.0), fy.clamp(0.0, b.h as f32 - 1.0));
                let (x0, y0) = (fx as usize, fy as usize);
                let (x1, y1) = ((x0 + 1).min(b.w - 1), (y0 + 1).min(b.h - 1));
                let (tx, ty) = (fx - x0 as f32, fy - y0 as f32);
                let at = |y: usize| b.d[y * b.w + x0] * (1.0 - tx) + b.d[y * b.w + x1] * tx;
                let l = at(y0) * (1.0 - ty) + at(y1) * ty;
                let dark = (1.0 - l / 0.62).clamp(0.0, 1.0);
                let lite = ((l - 0.38) / 0.62).clamp(0.0, 1.0);
                let m = 1.0 + p.shadows * 0.9 * dark * dark * (3.0 - 2.0 * dark) * 0.8 + p.highlights * 0.42 * lite * lite * (3.0 - 2.0 * lite);
                c = c.map(|v| v * m);
            }
            if sharp > 0.0 {
                let i = y * w + x;
                let (l, r) = (if x > 0 { i - 1 } else { i }, if x + 1 < w { i + 1 } else { i });
                let (t, d) = (if y > 0 { i - w } else { i }, if y + 1 < h { i + w } else { i });
                let m = y8[i] as f32;
                let e = m - (y8[l] as f32 + y8[r] as f32 + y8[t] as f32 + y8[d] as f32) * 0.25;
                // hingar halus (< 2 tahap) tidak ditajamkan, tepi kuat dihadkan supaya tiada halo
                let e = (e.abs() - 2.0).max(0.0).min(26.0) * e.signum() / 255.0 * sharp;
                c = c.map(|v| v + e);
            }
            c = c.map(|v| {
                let v = v.clamp(0.0, 1.0);
                // lengkung S licin yang tetap pada 0, 0.5 dan 1
                v + contrast * 4.0 * v * (1.0 - v) * (v - 0.5)
            });
            let l = c[0] * 0.299 + c[1] * 0.587 + c[2] * 0.114;
            let top = c[0].max(c[1]).max(c[2]);
            let spread = top - c[0].min(c[1]).min(c[2]);
            let s = sat * (1.0 + p.vibrance * 0.9 * (1.0 - spread).max(0.0)) * (1.0 - mono);
            let n = if grain > 0.0 { noise(x as u32, y as u32) * grain * (1.0 - (l * 2.0 - 1.0).powi(2) * 0.6) } else { 0.0 };
            for i in 0..3 {
                let v = l + (c[i] - l) * s;
                let v = v + low[i] * (1.0 - l) + high[i] * l;
                let v = v * (1.0 - fade) + fade * 0.55 + n;
                q[i] = (v * 255.0 + 0.5).clamp(0.0, 255.0) as u8;
            }
        }
    });
    true
}

fn noise(x: u32, y: u32) -> f32 {
    let mut h = x.wrapping_mul(0x9E37_79B1) ^ y.wrapping_mul(0x85EB_CA77);
    h = (h ^ (h >> 15)).wrapping_mul(0x2C1B_3C6D);
    h ^= h >> 13;
    (h & 0xFFFF) as f32 / 32768.0 - 1.0
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ramp(w: usize, h: usize) -> Vec<u8> {
        (0..w * h).flat_map(|i| { let v = (i % w * 255 / (w - 1)) as u8; [v, v, v, 255] }).collect()
    }

    fn run(set: &[(usize, f32)], px: &[u8], w: usize, h: usize) -> Vec<u8> {
        let mut v = [0f32; COUNT];
        set.iter().for_each(|&(i, x)| v[i] = x);
        let mut o = px.to_vec();
        assert!(apply(&Params::new(&v).unwrap(), &mut o, w * 4, w, h));
        o
    }

    #[test]
    fn tanpa_pelarasan_kekal() {
        let px = ramp(256, 8);
        assert_eq!(run(&[(11, 5.0)], &px, 256, 8), px); // penapis dengan kekuatan 0
        // laluan penuh dengan kesan hampir sifar: tidak lebih 1 tahap berbeza
        let o = run(&[(0, 1e-6)], &px, 256, 8);
        assert!(o.iter().zip(&px).all(|(a, b)| a.abs_diff(*b) <= 1));
    }

    #[test]
    fn arah_dan_kelicinan() {
        let (w, h) = (256, 64);
        let px = ramp(w, h);
        for set in [vec![(0, 1.0)], vec![(0, -1.0)], vec![(1, 1.0)], vec![(1, -1.0)], vec![(9, 1.0)], vec![(11, 10.0), (12, 1.0)]] {
            let o = run(&set, &px, w, h);
            let row: Vec<u8> = o[..w * 4].chunks(4).map(|p| p[1]).collect();
            assert!(row.windows(2).all(|p| p[1] >= p[0]), "tidak monoton: {set:?}");
        }
        let mean = |v: &[u8]| v.chunks(4).map(|p| p[1] as u64).sum::<u64>();
        assert!(mean(&run(&[(0, 0.5)], &px, w, h)) > mean(&px) && mean(&run(&[(0, -0.5)], &px, w, h)) < mean(&px));
        // bayang: bahagian gelap naik, bahagian cerah kekal
        let o = run(&[(3, 1.0)], &px, w, h);
        assert!(o[30 * 4] > px[30 * 4] + 5 && o[250 * 4].abs_diff(px[250 * 4]) <= 1);
    }

    #[test]
    fn warna() {
        let px: Vec<u8> = [200u8, 90, 60, 255].repeat(64 * 64);
        let g = run(&[(6, -1.0)], &px, 64, 64);
        assert!(g[0].abs_diff(g[1]) <= 1 && g[1].abs_diff(g[2]) <= 1 && g[3] == 255);
        let hot = run(&[(4, 1.0)], &px, 64, 64);
        assert!(hot[0] > px[0] && hot[2] < px[2]);
        for f in 0..LOOKS.len() {
            run(&[(11, f as f32), (12, 1.0), (8, 1.0), (10, 1.0)], &px, 64, 64);
        }
        assert!(Params::new(&[0.0; 3]).is_none());
        let mut v = [0.0; COUNT];
        v[11] = 99.0;
        assert!(Params::new(&v).is_none());
    }
}
