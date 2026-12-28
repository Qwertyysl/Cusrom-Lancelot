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
    lut: Option<Vec<[f32; 4]>>,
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

    /// Baris `y` bagi topeng penuh saiz, dalam unit cahaya yang ditambah.
    fn baris(&self, y: usize, xs: &[(usize, f32)], out: &mut [f32]) {
        let hy = (y as f32 / 8.0).min(self.sh as f32 - 1.001);
        let fy = hy - hy as usize as f32;
        let (a, b) = self.mask[hy as usize * self.sw..].split_at(self.sw);
        for (o, &(i, fx)) in out.iter_mut().zip(xs) {
            let v = (a[i] * (1.0 - fx) + a[i + 1] * fx) * (1.0 - fy) + (b[i] * (1.0 - fx) + b[i + 1] * fx) * fy;
            *o = v * self.amount * 0.45 * 255.0;
        }
    }
}

#[inline]
fn sample(lut: &[[f32; 4]; N * N * N], titik: &[(usize, usize, f32); 256], c: [i32; 3], mix: f32) -> [i32; 3] {
    let [(r0, r1, dr), (g0, g1, dg), (b0, b1, db)] = c.map(|v| titik[(v & 255) as usize]);
    let at = |b: usize, g: usize, r: usize| lut[((b * N + g) * N + r).min(N * N * N - 1)];
    // empat unsur setiap titik (yang keempat tidak dipakai): satu daftar SIMD setiap langkah
    let lerp = |a: [f32; 4], b: [f32; 4], t: f32| -> [f32; 4] { std::array::from_fn(|i| a[i] + (b[i] - a[i]) * t) };
    let e = |b: usize, g: usize| lerp(at(b, g, r0), at(b, g, r1), dr);
    let v = lerp(lerp(e(b0, g0), e(b0, g1), dg), lerp(e(b1, g0), e(b1, g1), dg), db);
    let src = [c[0] as f32, c[1] as f32, c[2] as f32, 0.0];
    let o: [i32; 4] = std::array::from_fn(|i| jround(src[i] + (v[i] - src[i]) * mix).clamp(0, 255));
    [o[0], o[1], o[2]]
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
                l.chunks_exact(3).map(|c| [c[0].into(), c[1].into(), c[2].into(), 0.0]).collect()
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
        // kedudukan setiap lajur dan setiap tahap warna dikira sekali sahaja
        let xs: Vec<(usize, f32)> = self.halo.iter().flat_map(|h| {
            (0..self.w).map(|x| {
                let hx = (x as f32 / 8.0).min(h.sw as f32 - 1.001);
                (hx as usize, hx - hx as usize as f32)
            })
        }).collect();
        let titik: [(usize, usize, f32); 256] = std::array::from_fn(|v| {
            let f = v as f32 * (N - 1) as f32 / 255.0;
            (f as usize, (f as usize + 1).min(N - 1), f - f as usize as f32)
        });
        let lut = self.lut.as_deref().and_then(|l| <&[[f32; 4]; N * N * N]>::try_from(l).ok());
        par::rows(px, self.w, || vec![0f32; xs.len()], |cahaya, r, line| {
            let y = y0 + r;
            if let Some(h) = &self.halo {
                h.baris(y, &xs, cahaya);
                for (p, &k) in line.iter_mut().zip(&*cahaya) {
                    let tambah = |s: u32, k: f32| (((*p >> s) & 255) + jround(k)).min(255);
                    *p = argb(tambah(16, k), tambah(8, k * 0.28), tambah(0, k * 0.12));
                }
            }
            if let Some(l) = lut {
                for p in line.iter_mut() {
                    let c = sample(l, &titik, [(*p >> 16) & 255, (*p >> 8) & 255, *p & 255], self.mix);
                    *p = argb(c[0], c[1], c[2]);
                }
            }
            if self.grain > 0.0 {
                for (x, p) in line.iter_mut().enumerate() {
                    let c = grain(x, y, [(*p >> 16) & 255, (*p >> 8) & 255, *p & 255], self.grain);
                    *p = argb(c[0], c[1], c[2]);
                }
            }
        });
        true
    }
}
