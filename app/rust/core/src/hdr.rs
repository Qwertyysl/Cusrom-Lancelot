//! HDR gaya Pixel (HDR+): beberapa bingkai gelap dipuratakan, kemudian bayang diangkat dengan
//! pemetaan nada setempat (upsampling bilateral bersama). Penerangan langkah: `HdrPlus.java`.
use crate::par;
use crate::stack::{argb, jround, zeroed, Plane, Rules, Stack};
use std::fmt::Write;

const CELL: usize = 32;
/// Ketepatan indeks LUT gamma (1/16 tahap).
const GQ: usize = 16;
const OUTQ: usize = 4096;
/// Beza log2 dikuantum 1/32 stop.
const WQ: usize = 32;
const SIGMA: f64 = 0.4f32 as f64; // stop
const SELF_W: f32 = 0.04;
const LOG2_E: f64 = 1.4426950408889634;

struct Tables {
    degamma: Vec<f32>,
    engamma: Vec<u8>,
    range: Vec<f32>,
    log2m: Vec<f32>,
    exp2f: Vec<f32>,
}

impl Tables {
    fn new() -> Tables {
        let lut = |n: usize, f: &dyn Fn(f64) -> f64| -> Vec<f32> {
            (0..=n).map(|i| f(i as f64) as f32).collect()
        };
        Tables {
            degamma: lut(255 * GQ, &|i| {
                let v = i / (255 * GQ) as f64;
                if v <= 0.04045 { v / 12.92 } else { ((v + 0.055) / 1.055).powf(2.4) }
            }),
            engamma: (0..=OUTQ)
                .map(|i| {
                    let l = i as f64 / OUTQ as f64;
                    let g = if l <= 0.0031308 { l * 12.92 } else { 1.055 * l.powf(1.0 / 2.4) - 0.055 };
                    let g = g + 0.08 * g * (1.0 - g) * (2.0 * g - 1.0); // kontras S ringan
                    (g.clamp(0.0, 1.0) * 255.0 + 0.5).floor() as u8
                })
                .collect(),
            range: lut(8 * WQ, &|i| {
                let d = i / WQ as f64;
                (-d * d / (2.0 * SIGMA * SIGMA)).exp()
            }),
            log2m: lut(1024, &|i| (1.0 + i / 1024.0).ln() * LOG2_E),
            exp2f: lut(1024, &|i| 2f64.powf(i / 1024.0)),
        }
    }

    /// Nilai gamma 0..255 -> linear 0..1.
    #[inline]
    fn linear(&self, v: f32) -> f32 {
        self.degamma[((v * GQ as f32 + 0.5) as i32).clamp(0, 255 * GQ as i32) as usize]
    }

    #[inline]
    fn encode(&self, l: f32) -> i32 {
        self.engamma[((l * OUTQ as f32 + 0.5) as i32).clamp(0, OUTQ as i32) as usize].into()
    }

    #[inline]
    fn weight(&self, d: f32) -> f32 {
        self.range.get((d.abs() * WQ as f32) as usize).copied().unwrap_or(0.0)
    }

    #[inline]
    fn log2(&self, v: f32) -> f32 {
        let v = if v > 1e-6 { v } else { 1e-6 };
        let bits = v.to_bits();
        let e = ((bits >> 23) & 255) as i32 - 127;
        let m = f32::from_bits((bits & 0x7F_FFFF) | 0x3F80_0000);
        e as f32 + self.log2m[((m - 1.0) * 1024.0 + 0.5) as usize]
    }

    #[inline]
    fn exp2(&self, v: f32) -> f32 {
        let i = v.floor();
        self.exp2f[((v - i) * 1024.0 + 0.5) as usize] * 2f32.powi(i as i32)
    }
}

/// Lengkung nada: luminans linear bingkai gelap -> luminans linear keluaran. Monoton.
fn tone(lum: f64, ev: f64) -> f64 {
    let white = 2f64.powf(ev); // putih bingkai (1.0) kekal putih
    let mut x = lum.max(1e-6) * white;
    // kawasan gelap dicerahkan ke arah kelabu tengah 0.18, had 4x
    if x < 0.18 {
        x *= (0.18 / x).powf(0.35).min(4.0);
    }
    x * (1.0 + x / (white * white)) / (1.0 + x)
}

/// log2 gandaan lengkung nada untuk log2 luminans `l`.
fn gain(l: f64, ev: f64) -> f32 {
    let lum = 2f64.powf(l);
    ((tone(lum, ev) / lum).ln() * LOG2_E) as f32
}

/// Jadual gandaan setempat, sedia selepas `finish`.
struct Local {
    gw: usize,
    gh: usize,
    /// (purata log2 luminans, log2 gandaan) setiap sel.
    cells: Vec<(f32, f32)>,
    /// log2 gandaan untuk log2 luminans piksel (1/64 stop, -24..+1).
    own: Vec<f32>,
    uv: Vec<[u16; 2]>,
}

pub struct Hdr {
    st: Stack,
    t: Tables,
    /// Bingkai yang sedang diisi.
    y: Vec<u8>,
    u: Vec<u8>,
    v: Vec<u8>,
    local: Option<Local>,
    ev: f64,
    gains: (f32, f32),
    note: String,
}

#[inline]
fn rgb(y: f32, u: f32, v: f32) -> [f32; 3] {
    [y + 1.402 * v, y - 0.344136 * u - 0.714136 * v, y + 1.772 * u]
}

#[inline]
fn luma(c: [f32; 3]) -> f32 {
    0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2]
}

impl Hdr {
    pub fn new(w: usize, h: usize) -> Option<Hdr> {
        if !w.is_multiple_of(2) || !h.is_multiple_of(2) {
            return None;
        }
        // bingkai gelap: beza hingar lebih kecil, ambang lebih ketat dari mod malam
        let st = Stack::new(w, h, Rules { luma: 20, chroma: 16, sticky: true, mean_small: true })?;
        Some(Hdr {
            y: zeroed(w * h)?,
            u: zeroed(w * h / 4)?,
            v: zeroed(w * h / 4)?,
            st,
            t: Tables::new(),
            local: None,
            ev: 0.0,
            gains: (99.0, 0.0),
            note: String::new(),
        })
    }

    pub fn frames(&self) -> u32 {
        self.st.n
    }

    /// Baris ARGB (bermula di `y0`, genap, bilangan baris genap) ke dalam bingkai semasa (JFIF).
    pub fn rows(&mut self, y0: usize, px: &[i32]) -> bool {
        let w = self.st.w;
        let n = px.len() / w;
        if !y0.is_multiple_of(2) || !n.is_multiple_of(2) || px.len() != n * w || y0 + n > self.st.h {
            return false;
        }
        let cw = w / 2;
        let ys = self.y[y0 * w..(y0 + n) * w].chunks_mut(2 * w);
        let cs = y0 / 2 * cw..(y0 + n) / 2 * cw;
        let us = self.u[cs.clone()].chunks_mut(cw);
        let vs = self.v[cs].chunks_mut(cw);
        par::each(px.chunks(2 * w).zip(ys).zip(us.zip(vs)), || (), |_, ((px, y), (u, v))| {
            for (o, &p) in y.iter_mut().zip(px) {
                let [r, g, b] = channels(p);
                *o = (0.299 * r + 0.587 * g + 0.114 * b + 0.5) as u8; // `as` mengapit ke 255
            }
            for x in 0..cw {
                let (mut su, mut sv) = (0i32, 0i32);
                for i in [2 * x, 2 * x + 1, w + 2 * x, w + 2 * x + 1] {
                    let [r, g, b] = channels(px[i]);
                    su += (-0.168736 * r - 0.331264 * g + 0.5 * b) as i32;
                    sv += (0.5 * r - 0.418688 * g - 0.081312 * b) as i32;
                }
                u[x] = (128 + jround(su as f32 / 4.0)).clamp(0, 255) as u8;
                v[x] = (128 + jround(sv as f32 / 4.0)).clamp(0, 255) as u8;
            }
        });
        true
    }

    /// Gabungkan bingkai semasa ke dalam timbunan.
    pub fn add(&mut self) -> bool {
        let (w, cw) = (self.st.w, self.st.cw);
        let p = |data, rs| Plane { data, rs, ps: 1 };
        let Some(a) = self.st.add(p(&self.y, w), p(&self.u, cw), p(&self.v, cw)) else {
            return false;
        };
        if self.st.n > 1 {
            let _ = write!(self.note, " b{}({},{} tolak {}%)", self.st.n, a.dx, a.dy, a.rejected);
        }
        true
    }

    /// `ev` = berapa stop bingkai digelapkan. Selepas ini `render` boleh dipanggil.
    pub fn finish(&mut self, ev: f64) -> bool {
        if self.st.n == 0 {
            return false;
        }
        // bingkai semasa tidak diperlukan lagi
        (self.y, self.u, self.v) = Default::default();
        let (st, t) = (&self.st, &self.t);
        let (w, h, cw) = (st.w, st.h, st.cw);
        let (gw, gh) = (w.div_ceil(CELL), h.div_ceil(CELL));
        let inv = 1.0 / st.n as f32;
        // grid purata log2 luminans (sampel setiap 2 px)
        let mut base = vec![0f32; gw * gh];
        par::rows(&mut base, gw, || (), |_, gy, row| {
            let mut cnt = vec![0f32; gw];
            for y in (gy * CELL..((gy + 1) * CELL).min(h)).step_by(2) {
                for x in (0..w).step_by(2) {
                    let ci = y / 2 * cw + x / 2;
                    let c = rgb(
                        f32::from(st.y[y * w + x]) * inv,
                        f32::from(st.u[ci]) * inv - 128.0,
                        f32::from(st.v[ci]) * inv - 128.0,
                    );
                    row[x / CELL] += t.log2(luma(c.map(|v| t.linear(v))));
                    cnt[x / CELL] += 1.0;
                }
            }
            for (b, c) in row.iter_mut().zip(cnt) {
                *b = if c > 0.0 { *b / c } else { -10.0 };
            }
        });
        let base = blur_grid(&blur_grid(&base, gw, gh), gw, gh);
        let Some(uv) = st.smooth_uv() else { return false };
        self.local = Some(Local {
            gw,
            gh,
            cells: base.iter().map(|&b| (b, gain(b.into(), ev))).collect(),
            own: (0..=25 * 64).map(|i| gain(f64::from(i) / 64.0 - 24.0, ev)).collect(),
            uv,
        });
        self.ev = ev;
        true
    }

    /// Baris ARGB keluaran bermula di `y0`.
    pub fn render(&mut self, y0: usize, out: &mut [i32]) -> bool {
        let (st, t) = (&self.st, &self.t);
        let (w, cw) = (st.w, st.cw);
        let Some(l) = &self.local else { return false };
        if !out.len().is_multiple_of(w) || y0 + out.len() / w > st.h {
            return false;
        }
        let inv = 1.0 / st.n as f32;
        let gains = par::rows(out, w, || (99f32, 0f32), |mm, r, line| {
            let y = y0 + r;
            let (r0, r1, fy) = cell(y, l.gh);
            let (top, bot) = (&l.cells[r0 * l.gw..][..l.gw], &l.cells[r1 * l.gw..][..l.gw]);
            let ys = &st.y[y * w..][..w];
            let uv = &l.uv[y / 2 * cw..][..cw];
            for (x, o) in line.iter_mut().enumerate() {
                let [u, v] = uv[x / 2].map(|c| f32::from(c) * inv - 128.0);
                let lin = rgb(f32::from(ys[x]) * inv, u, v).map(|v| t.linear(v));
                let pl = t.log2(luma(lin));
                let (c0, c1, fx) = cell(x, l.gw);
                // gandaan piksel sendiri (untuk piksel yang jauh berbeza dari semua sel berjiran)
                let oi = ((pl + 24.0) * 64.0 + 0.5) as usize;
                let og = l.own[oi.min(l.own.len() - 1)];
                let near = [
                    (top[c0], (1.0 - fx) * (1.0 - fy)),
                    (top[c1], fx * (1.0 - fy)),
                    (bot[c0], (1.0 - fx) * fy),
                    (bot[c1], fx * fy),
                ];
                let (mut sw, mut sg) = (0f32, 0f32);
                for ((b, g), k) in near {
                    let k = k * t.weight(pl - b);
                    sw += k;
                    sg += k * g;
                }
                let g = t.exp2((sg + SELF_W * og) / (sw + SELF_W));
                *mm = (mm.0.min(g), mm.1.max(g));
                let mut c = lin.map(|v| v * g);
                // terlebih putih: skala bersama (warna kekal), bukan klip setiap saluran
                let mx = c[0].max(c[1]).max(c[2]);
                if mx > 1.0 {
                    c = c.map(|v| v / mx);
                }
                let [r, g, b] = c.map(|v| t.encode(v));
                *o = argb(r, g, b);
            }
        });
        for g in gains {
            self.gains = (self.gains.0.min(g.0), self.gains.1.max(g.1));
        }
        true
    }

    /// Ringkasan untuk log.
    pub fn note(&self) -> String {
        format!("{} ev={:.2} gandaan {:.2}..{:.2}", self.note, self.ev, self.gains.0, self.gains.1)
    }
}

/// Dua sel berjiran dan pecahan antaranya untuk kedudukan piksel `p`.
#[inline]
fn cell(p: usize, n: usize) -> (usize, usize, f32) {
    let g = (p as f32 + 0.5) / CELL as f32 - 0.5;
    let i = (g.floor() as i32).clamp(0, n as i32 - 1) as usize;
    (i, (i + 1).min(n - 1), (g - i as f32).clamp(0.0, 1.0))
}

#[inline]
fn channels(p: i32) -> [f32; 3] {
    [16, 8, 0].map(|s| ((p >> s) & 255) as f32)
}

fn blur_grid(a: &[f32], gw: usize, gh: usize) -> Vec<f32> {
    let mut out = Vec::with_capacity(a.len());
    for y in 0..gh {
        for x in 0..gw {
            let (mut s, mut c) = (0f32, 0f32);
            for yy in y.saturating_sub(1)..=(y + 1).min(gh - 1) {
                for xx in x.saturating_sub(1)..=(x + 1).min(gw - 1) {
                    let k = if yy == y && xx == x { 2.0 } else { 1.0 };
                    s += a[yy * gw + xx] * k;
                    c += k;
                }
            }
            out.push(s / c);
        }
    }
    out
}
