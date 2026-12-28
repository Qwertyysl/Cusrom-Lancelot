//! Timbunan bingkai YUV 4:2:0: penjajaran global ke bingkai pertama dan purata dengan penolakan
//! piksel yang bergerak. Dikongsi oleh HDR+ dan mod malam.
use crate::par;

/// Satu satah imej. `ps` = jarak piksel, `rs` = jarak baris (bait), seperti `Image.Plane`.
#[derive(Clone, Copy)]
pub struct Plane<'a> {
    pub data: &'a [u8],
    pub rs: usize,
    pub ps: usize,
}

impl Plane<'_> {
    /// Satah cukup besar untuk w x h? (baris terakhir boleh lebih pendek daripada `rs`)
    pub fn fits(&self, w: usize, h: usize) -> bool {
        w > 0 && h > 0 && self.ps > 0 && (h - 1) * self.rs + (w - 1) * self.ps < self.data.len()
    }

    #[inline]
    fn at(&self, x: usize, y: usize) -> u8 {
        self.data[y * self.rs + x * self.ps]
    }
}

/// Beza antara HDR+ dan malam.
pub struct Rules {
    /// Beza luma/kroma maksimum dari rujukan sebelum piksel ditolak.
    pub luma: i32,
    pub chroma: i32,
    /// Sisihan hanya digunakan jika jelas lebih baik daripada titik mula (hingar tidak menggerakkan).
    pub sticky: bool,
    /// Imej kecil dari purata blok 8x8 (jika tidak: satu sampel di tengah blok).
    pub mean_small: bool,
}

pub struct Stack {
    pub w: usize,
    pub h: usize,
    pub cw: usize,
    pub ch: usize,
    pub n: u32,
    /// Jumlah setiap piksel atas semua bingkai.
    pub y: Vec<u16>,
    pub u: Vec<u16>,
    pub v: Vec<u16>,
    rules: Rules,
    ref_y: Vec<u8>,
    /// (U, V) rujukan.
    ref_uv: Vec<[u8; 2]>,
    ref_small: Vec<u8>,
}

pub struct Added {
    pub dx: i32,
    pub dy: i32,
    /// Peratus piksel luma yang ditolak.
    pub rejected: u64,
}

/// Vektor sifar; None jika memori tidak cukup (bukan abort).
pub fn zeroed<T: Clone + Default>(n: usize) -> Option<Vec<T>> {
    let mut v = Vec::new();
    v.try_reserve_exact(n).ok()?;
    v.resize(n, T::default());
    Some(v)
}

/// Anjakan (x, y) dalam piksel.
type Shift = (i32, i32);

/// Anjakan dengan SAD terkecil dalam +-r sekitar `c` (susunan imbasan sama seperti versi Java:
/// seri dimenangi oleh yang pertama).
fn search(c: Shift, r: i32, sticky: bool, sad: impl Fn(Shift) -> u64 + Sync) -> Shift {
    let all: Vec<Shift> =
        (c.1 - r..=c.1 + r).flat_map(|oy| (c.0 - r..=c.0 + r).map(move |ox| (ox, oy))).collect();
    let mut cost = vec![0u64; all.len()];
    par::rows(&mut cost, 1, || (), |_, i, o| o[0] = sad(all[i]));
    let best = (0..all.len()).min_by_key(|&i| cost[i]).unwrap_or(0);
    let centre = cost[all.len() / 2];
    if sticky && cost[best] as f64 >= centre as f64 * 0.97 {
        return c;
    }
    all[best]
}

impl Stack {
    pub fn new(w: usize, h: usize, rules: Rules) -> Option<Stack> {
        // sempadan penjajaran (64 px + anjakan 39 px) memerlukan imej yang munasabah besar
        if w < 256 || h < 256 || w.checked_mul(h).is_none_or(|p| p > 1 << 28) {
            return None;
        }
        let (cw, ch) = (w / 2, h / 2);
        Some(Stack {
            w,
            h,
            cw,
            ch,
            n: 0,
            y: zeroed(w * h)?,
            u: zeroed(cw * ch)?,
            v: zeroed(cw * ch)?,
            rules,
            ref_y: zeroed(w * h)?,
            ref_uv: zeroed(cw * ch)?,
            ref_small: Vec::new(),
        })
    }

    fn small(&self, y: Plane) -> Vec<u8> {
        let (sw, sh) = (self.w / 8, self.h / 8);
        let mut out = vec![0u8; sw * sh];
        for (sy, row) in out.chunks_exact_mut(sw).enumerate() {
            for (sx, o) in row.iter_mut().enumerate() {
                *o = if self.rules.mean_small {
                    let sum: u32 = (0..8)
                        .flat_map(|j| (0..8).map(move |i| (i, j)))
                        .map(|(i, j)| u32::from(y.at(sx * 8 + i, sy * 8 + j)))
                        .sum();
                    (sum >> 6) as u8
                } else {
                    y.at(sx * 8 + 4, sy * 8 + 4)
                };
            }
        }
        out
    }

    /// Tambah satu bingkai. None jika satah lebih kecil daripada saiz imej.
    pub fn add(&mut self, y: Plane, u: Plane, v: Plane) -> Option<Added> {
        let (w, h, cw, ch) = (self.w, self.h, self.cw, self.ch);
        if !y.fits(w, h) || !u.fits(cw, ch) || !v.fits(cw, ch) || self.n >= 257 {
            return None;
        }
        if self.n == 0 {
            self.ref_small = self.small(y);
            for (r, o) in self.ref_y.chunks_exact_mut(w).enumerate() {
                for (x, o) in o.iter_mut().enumerate() {
                    *o = y.at(x, r);
                }
            }
            for (r, o) in self.ref_uv.chunks_exact_mut(cw).enumerate() {
                for (x, o) in o.iter_mut().enumerate() {
                    *o = [u.at(x, r), v.at(x, r)];
                }
            }
            for (o, &r) in self.y.iter_mut().zip(&self.ref_y) {
                *o = r.into();
            }
            for ((ou, ov), r) in self.u.iter_mut().zip(&mut self.v).zip(&self.ref_uv) {
                (*ou, *ov) = (r[0].into(), r[1].into());
            }
            self.n = 1;
            return Some(Added { dx: 0, dy: 0, rejected: 0 });
        }
        let (dx, dy) = self.align(y);
        let ref_y = &self.ref_y;
        let limit = self.rules.luma;
        let rej = par::rows(&mut self.y, w, || 0u64, |rej, r, acc| {
            let sy = (r as i32 + dy).clamp(0, h as i32 - 1) as usize;
            let rf = &ref_y[r * w..][..w];
            if y.ps == 1 {
                // lajur yang mempunyai piksel sepadan; tepi yang terkeluar mengambil rujukan
                let (a, b) = ((-dx).clamp(0, w as i32) as usize, (w as i32 - dx).clamp(0, w as i32) as usize);
                let src = &y.data[(sy * y.rs).wrapping_add_signed(a as isize + dx as isize)..][..b - a];
                let mut n = 0u32;
                for ((o, &v), &rf) in acc[a..b].iter_mut().zip(src).zip(&rf[a..b]) {
                    let jauh = i32::from(v.abs_diff(rf)) > limit;
                    *o += u16::from(if jauh { rf } else { v });
                    n += u32::from(jauh);
                }
                *rej += u64::from(n);
                for x in (0..a).chain(b..w) {
                    acc[x] += u16::from(rf[x]);
                }
                return;
            }
            for ((x, a), &rf) in acc.iter_mut().enumerate().zip(rf) {
                let sx = x as i32 + dx;
                let mut val = if sx < 0 || sx >= w as i32 { rf } else { y.at(sx as usize, sy) };
                if (i32::from(val) - i32::from(rf)).abs() > limit {
                    val = rf;
                    *rej += 1;
                }
                *a += u16::from(val);
            }
        });
        let (cdx, cdy) = (dx / 2, dy / 2);
        let limit = self.rules.chroma;
        let uv = self.u.chunks_mut(cw).zip(self.v.chunks_mut(cw)).zip(self.ref_uv.chunks(cw));
        par::each(uv.enumerate(), || (), |_, (r, ((au, av), rf))| {
            let sy = (r as i32 + cdy).clamp(0, ch as i32 - 1) as usize;
            for (x, ((au, av), rf)) in au.iter_mut().zip(av).zip(rf).enumerate() {
                let sx = x as i32 + cdx;
                let mut p = *rf;
                if sx >= 0 && sx < cw as i32 {
                    let q = [u.at(sx as usize, sy), v.at(sx as usize, sy)];
                    if q.iter().zip(rf).all(|(a, b)| (i32::from(*a) - i32::from(*b)).abs() <= limit) {
                        p = q;
                    }
                }
                *au += u16::from(p[0]);
                *av += u16::from(p[1]);
            }
        });
        self.n += 1;
        let rejected = rej.iter().sum::<u64>() * 100 / (w as u64 * h as u64);
        Some(Added { dx, dy, rejected })
    }

    /// Anjakan piksel penuh yang menjajarkan bingkai ini ke rujukan: kasar pada 1/8, kemudian halus.
    fn align(&self, y: Plane) -> Shift {
        let (w, h) = (self.w, self.h);
        let (sw, sh) = (w / 8, h / 8);
        let (small, rf) = (self.small(y), &self.ref_small);
        let sticky = self.rules.sticky;
        let c = search((0, 0), 4, sticky, |(ox, oy)| {
            let mut sad = 0u64;
            for r in (8..sh - 8).step_by(2) {
                let a = &rf[r * sw + 8..r * sw + sw - 8];
                let from = (r as i32 + oy) as usize * sw + (8 + ox) as usize;
                let b = &small[from..from + sw - 16];
                sad += a.iter().zip(b).step_by(2).map(|(a, b)| u64::from(a.abs_diff(*b))).sum::<u64>();
            }
            sad
        });
        search((c.0 * 8, c.1 * 8), 7, sticky, |(ox, oy)| {
            let mut sad = 0u64;
            for r in (64..h - 64).step_by(16) {
                let sy = (r as i32 + oy) as usize;
                for x in (64..w - 64).step_by(16) {
                    let b = y.at((x as i32 + ox) as usize, sy);
                    sad += u64::from(self.ref_y[r * w + x].abs_diff(b));
                }
            }
            sad
        })
    }

    /// Kroma (U, V) dilicinkan 3x3: hingar warna masih kasar selepas purata bingkai.
    pub fn smooth_uv(&self) -> Option<Vec<[u16; 2]>> {
        let (cw, ch) = (self.cw, self.ch);
        let mut out = zeroed::<[u16; 2]>(cw * ch)?;
        par::rows(&mut out, cw, || (), |_, y, row| {
            let ys = y.saturating_sub(1)..=(y + 1).min(ch - 1);
            for (x, o) in row.iter_mut().enumerate() {
                let (x0, x1) = (x.saturating_sub(1), (x + 1).min(cw - 1));
                let (mut s, mut c) = ([0u32; 2], 0);
                for yy in ys.clone() {
                    for i in yy * cw + x0..=yy * cw + x1 {
                        s[0] += u32::from(self.u[i]);
                        s[1] += u32::from(self.v[i]);
                        c += 1;
                    }
                }
                *o = [(s[0] / c) as u16, (s[1] / c) as u16];
            }
        });
        Some(out)
    }
}

/// `Math.round(float)` Java: floor(x + 0.5), bukan jauh dari sifar.
#[inline]
pub fn jround(v: f32) -> i32 {
    // bahagian pecahan tepat dalam f32, jadi hasilnya sama dengan laluan f64 dan boleh divektorkan
    let i = v as i32;
    let f = v - i as f32;
    i + i32::from(f >= 0.5) - i32::from(f < -0.5)
}

/// ARGB legap dari saluran 0..=255.
#[inline]
pub fn argb(r: i32, g: i32, b: i32) -> i32 {
    (0xff00_0000u32 as i32) | (r << 16) | (g << 8) | b
}
