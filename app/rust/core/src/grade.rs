//! Gaya warna pada foto: halasi, LUT 3D 33x33x33 dan butiran. Sepadan dengan shader pratonton dan
//! `Saver.grade` / `Looks.sample` Java.
use crate::par;
use crate::stack::{argb, jround};

const N: usize = 33;

struct Halo {
    mask: Vec<f32>,
    sw: usize,
    sh: usize,
    amount: f32,
}

pub struct Grade {
    w: usize,
    halo: Option<Halo>,
    /// RGB float supaya pencampuran tidak menukar jenis setiap piksel.
    lut: Option<Vec<[f32; 3]>>,
    mix: f32,
    grain: f32,
}

/// Kabur kotak satu saluran, 3 laluan, jejari 3 (purata integer, tepi diapit).
fn box_blur(px: &mut [i32], w: usize, h: usize) {
    const R: i32 = 3;
    let mut tmp = vec![0i32; px.len()];
    let line = |src: &[i32], dst: &mut [i32], at: &dyn Fn(usize) -> usize, n: usize| {
        for i in 0..n {
            let s: i32 =
                (-R..=R).map(|k| src[at((i as i32 + k).clamp(0, n as i32 - 1) as usize)]).sum();
            dst[at(i)] = s / (2 * R + 1);
        }
    };
    for _ in 0..3 {
        for y in 0..h {
            line(px, &mut tmp, &|i| y * w + i, w);
        }
        for x in 0..w {
            line(&tmp, px, &|i| i * w + x, h);
        }
    }
}

impl Halo {
    /// Topeng highlight kabur dari imej 1/8.
    fn new(small: &[i32], sw: usize, sh: usize, amount: f32) -> Option<Halo> {
        if sw < 2 || sh < 2 || small.len() != sw * sh {
            return None;
        }
        let mut m: Vec<i32> = small
            .iter()
            .map(|p| {
                let m = ((p >> 16) & 255).max((p >> 8) & 255).max(p & 255);
                let t = ((m as f32 / 255.0 - 0.78) / 0.22).clamp(0.0, 1.0);
                jround(t * t * (3.0 - 2.0 * t) * 255.0)
            })
            .collect();
        box_blur(&mut m, sw, sh);
        Some(Halo { mask: m.iter().map(|&v| v as f32 / 255.0).collect(), sw, sh, amount })
    }

    #[inline]
    fn apply(&self, x: usize, y: usize, c: [i32; 3]) -> [i32; 3] {
        let (hy, hx) = ((y as f32 / 8.0).min(self.sh as f32 - 1.001), (x as f32 / 8.0).min(self.sw as f32 - 1.001));
        let (iy, ix) = (hy as usize, hx as usize);
        let (fy, fx) = (hy - iy as f32, hx - ix as f32);
        let i = iy * self.sw + ix;
        let m = &self.mask;
        let v = (m[i] * (1.0 - fx) + m[i + 1] * fx) * (1.0 - fy)
            + (m[i + self.sw] * (1.0 - fx) + m[i + self.sw + 1] * fx) * fy;
        let k = v * self.amount * 0.45 * 255.0;
        [
            (c[0] + jround(k)).min(255),
            (c[1] + jround(k * 0.28)).min(255),
            (c[2] + jround(k * 0.12)).min(255),
        ]
    }
}

#[inline]
fn sample(lut: &[[f32; 3]], c: [i32; 3], mix: f32) -> [i32; 3] {
    let f = c.map(|v| v as f32 * (N - 1) as f32 / 255.0);
    let lo = f.map(|v| v as usize);
    let hi = lo.map(|v| (v + 1).min(N - 1));
    let d = [f[0] - lo[0] as f32, f[1] - lo[1] as f32, f[2] - lo[2] as f32];
    let at = |b: usize, g: usize, r: usize| &lut[(b * N + g) * N + r];
    let p = [
        at(lo[2], lo[1], lo[0]), at(lo[2], lo[1], hi[0]), at(lo[2], hi[1], lo[0]), at(lo[2], hi[1], hi[0]),
        at(hi[2], lo[1], lo[0]), at(hi[2], lo[1], hi[0]), at(hi[2], hi[1], lo[0]), at(hi[2], hi[1], hi[0]),
    ];
    std::array::from_fn(|ch| {
        let lerp = |a: f32, b: f32, t: f32| a + (b - a) * t;
        let e = |i: usize| lerp(p[i][ch], p[i + 1][ch], d[0]);
        let v = lerp(lerp(e(0), e(2), d[1]), lerp(e(4), e(6), d[1]), d[2]);
        let src = c[ch] as f32;
        jround(src + (v - src) * mix).clamp(0, 255)
    })
}

#[inline]
fn grain(x: usize, y: usize, c: [i32; 3], amount: f32) -> [i32; 3] {
    let mut h = (x as u32 >> 1).wrapping_mul(73856093) ^ (y as u32 >> 1).wrapping_mul(19349663);
    h ^= h >> 13;
    h = h.wrapping_mul(0x5bd1e995);
    h ^= h >> 15;
    let n = (h & 1023) as f32 / 1023.0 - 0.5;
    let l = (0.299 * c[0] as f32 + 0.587 * c[1] as f32 + 0.114 * c[2] as f32) / 255.0;
    let d = jround(n * amount * 0.16 * 255.0 * (1.0 - (l - 0.5).abs() * 1.2));
    c.map(|v| (v + d).clamp(0, 255))
}

impl Grade {
    /// `lut`: RGB8 33^3; `halo`: (imej 1/8 ARGB, lebar, tinggi, kekuatan).
    pub fn new(
        w: usize,
        lut: Option<&[u8]>,
        mix: f32,
        grain: f32,
        halo: Option<(&[i32], usize, usize, f32)>,
    ) -> Option<Grade> {
        if w == 0 || lut.is_some_and(|l| l.len() != N * N * N * 3) {
            return None;
        }
        Some(Grade {
            w,
            halo: match halo {
                Some((px, sw, sh, amount)) => Some(Halo::new(px, sw, sh, amount)?),
                None => None,
            },
            lut: lut.map(|l| {
                l.chunks_exact(3).map(|c| [c[0].into(), c[1].into(), c[2].into()]).collect()
            }),
            mix,
            grain,
        })
    }

    /// Gred baris ARGB di tempat, bermula di baris `y0`.
    pub fn rows(&self, y0: usize, px: &mut [i32]) -> bool {
        if !px.len().is_multiple_of(self.w) {
            return false;
        }
        par::rows(px, self.w, || (), |_, r, line| {
            let y = y0 + r;
            for (x, p) in line.iter_mut().enumerate() {
                let mut c = [(*p >> 16) & 255, (*p >> 8) & 255, *p & 255];
                if let Some(h) = &self.halo {
                    c = h.apply(x, y, c);
                }
                if let Some(l) = &self.lut {
                    c = sample(l, c, self.mix);
                }
                if self.grain > 0.0 {
                    c = grain(x, y, c, self.grain);
                }
                *p = argb(c[0], c[1], c[2]);
            }
        });
        true
    }
}
