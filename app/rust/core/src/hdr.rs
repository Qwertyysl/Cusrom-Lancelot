//! HDR gaya Pixel (HDR+): beberapa bingkai gelap dipuratakan, kemudian bayang diangkat dengan
//! pemetaan nada setempat (upsampling bilateral bersama). Penerangan langkah: `HdrPlus.java`.
use crate::par;
use crate::stack::{argb, jround, zeroed, Plane, Rules, Stack};
use std::f64::consts::LOG2_E;
use std::fmt::Write;

const CELL: usize = 32;
/// Ketepatan indeks LUT gamma (1/16 tahap).
const GQ: usize = 16;
const OUTQ: usize = 4096;
/// Beza log2 dikuantum 1/32 stop.
const WQ: usize = 32;
const SIGMA: f64 = 0.4f32 as f64; // stop
const SELF_W: f32 = 0.04;

struct Tables {
    // saiz tetap: indeks yang dihadkan tidak memerlukan semakan sempadan
    degamma: Box<[f32; 255 * GQ + 1]>,
    engamma: Box<[u8; OUTQ + 1]>,
}

impl Tables {
    fn new() -> Tables {
        Tables {
            degamma: Box::new(std::array::from_fn(|i| {
                let v = i as f64 / (255 * GQ) as f64;
                (if v <= 0.04045 { v / 12.92 } else { ((v + 0.055) / 1.055).powf(2.4) }) as f32
            })),
            engamma: Box::new(std::array::from_fn(|i| {
                let l = i as f64 / OUTQ as f64;
                let g = if l <= 0.0031308 { l * 12.92 } else { 1.055 * l.powf(1.0 / 2.4) - 0.055 };
                let g = g + 0.08 * g * (1.0 - g) * (2.0 * g - 1.0); // kontras S ringan
                (g.clamp(0.0, 1.0) * 255.0 + 0.5).floor() as u8
            })),
        }
    }

    /// Nilai gamma 0..255 -> linear 0..1.
    #[inline]
    fn linear(&self, v: f32) -> f32 {
        self.degamma[((v * GQ as f32 + 0.5) as i32).clamp(0, 255 * GQ as i32) as usize]
    }

    /// `linear` / `encode` bagi SPAN piksel: indeks dikira serentak, jadual dibaca kemudian.
    #[inline]
    fn linear_span(&self, v: &[f32; SPAN]) -> [f32; SPAN] {
        v.map(|v| ((v * GQ as f32 + 0.5) as i32).clamp(0, 255 * GQ as i32)).map(|i| self.degamma[(i as usize).min(255 * GQ)])
    }

    #[inline]
    fn encode_span(&self, l: &[f32; SPAN]) -> [i32; SPAN] {
        l.map(|l| ((l * OUTQ as f32 + 0.5) as i32).clamp(0, OUTQ as i32)).map(|i| self.engamma[(i as usize).min(OUTQ)].into())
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

/// Piksel setiap langkah render(); mesti membahagi CELL / 2.
const SPAN: usize = 16;

/// log2 (polinomial darjah 5 pada mantissa, ralat < 2e-5). `v` positif dan biasa.
#[inline]
fn log2(v: f32) -> f32 {
    let bits = v.to_bits();
    let e = (bits >> 23) as i32 - 127;
    let m = f32::from_bits((bits & 0x7F_FFFF) | 0x3F80_0000);
    let p = 0.043_928_628 * m - 0.409_475_6;
    e as f32 + ((((p * m + 1.610_177_6) * m - 3.520_218_8) * m + 5.069_756_3) * m - 2.794_153_7)
}

/// 2^v (polinomial darjah 4 pada pecahan, ralat relatif < 4e-6); terlalu kecil = 2^-126.
#[inline]
fn exp2(v: f32) -> f32 {
    let v = v.clamp(-126.0, 126.0);
    let i = (v + 127.0) as i32; // v + 127 >= 1, jadi pemotongan = lantai
    let f = v + 127.0 - i as f32;
    let p = ((0.013_683_983 * f + 0.051_717_736) * f + 0.241_621_32) * f + 0.692_969_55;
    f32::from_bits((i as u32) << 23) * (p * f + 1.000_003_6)
}

/// Berat julat Gaussian untuk beza `d` stop. Beza dibulatkan ke bawah seperti jadual asal (HdrPlus.java).
#[inline]
fn weight(d: f32) -> f32 {
    let d = (d.abs() * WQ as f32) as i32 as f32 / WQ as f32;
    exp2(d * d * (-LOG2_E / (2.0 * SIGMA * SIGMA)) as f32)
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
        self.fill(y0, n, px, w, channels);
        true
    }

    /// Bingkai penuh terus dari bitmap RGBA (`stride` piksel setiap baris; boleh lebih besar daripada w x h).
    pub fn frame(&mut self, px: &[i32], stride: usize) -> bool {
        if stride < self.st.w || px.len() < stride * self.st.h {
            return false;
        }
        self.fill(0, self.st.h, px, stride, |p| [0, 8, 16].map(|s| ((p >> s) & 255) as f32));
        true
    }

    fn fill(&mut self, y0: usize, n: usize, px: &[i32], stride: usize, rgb: impl Fn(i32) -> [f32; 3] + Sync) {
        let w = self.st.w;
        let cw = w / 2;
        let ys = self.y[y0 * w..(y0 + n) * w].chunks_mut(2 * w);
        let cs = y0 / 2 * cw..(y0 + n) / 2 * cw;
        let us = self.u[cs.clone()].chunks_mut(cw);
        let vs = self.v[cs].chunks_mut(cw);
        par::each(px.chunks(2 * stride).zip(ys).zip(us.zip(vs)), || (), |_, ((px, y), (u, v))| {
            let (pa, pb) = (&px[..w], &px[stride..][..w]);
            let (ya, yb) = y.split_at_mut(w);
            // blok SPAN x 2 piksel: kecerahan dan jumlah warna dikira serentak, kemudian dipasangkan
            for x0 in (0..cw).step_by(SPAN / 2) {
                let m = (cw - x0).min(SPAN / 2);
                let (mut su, mut sv) = ([0i32; SPAN], [0i32; SPAN]);
                for (row, out) in [(pa, &mut *ya), (pb, &mut *yb)] {
                    let mut p = [0i32; SPAN];
                    p[..2 * m].copy_from_slice(&row[2 * x0..][..2 * m]);
                    let mut l = [0u8; SPAN];
                    for x in 0..SPAN {
                        let [r, g, b] = rgb(p[x]);
                        // 0.5..=255.5: penukaran terus sama dengan `as u8`
                        l[x] = (0.299 * r + 0.587 * g + 0.114 * b + 0.5) as i32 as u8;
                        su[x] += (-0.168736 * r - 0.331264 * g + 0.5 * b) as i32;
                        sv[x] += (0.5 * r - 0.418688 * g - 0.081312 * b) as i32;
                    }
                    out[2 * x0..][..2 * m].copy_from_slice(&l[..2 * m]);
                }
                for (o, s) in [(&mut *u, &su), (&mut *v, &sv)] {
                    let mut c = [0u8; SPAN / 2];
                    for (c, s) in c.iter_mut().zip(s.as_chunks::<2>().0) {
                        *c = (128 + jround((s[0] + s[1]) as f32 / 4.0)).clamp(0, 255) as u8;
                    }
                    o[x0..][..m].copy_from_slice(&c[..m]);
                }
            }
        });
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
                    row[x / CELL] += log2(luma(c.map(|v| t.linear(v))).max(1e-6));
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
        let w = self.st.w;
        if !out.len().is_multiple_of(w) || y0 + out.len() / w > self.st.h {
            return false;
        }
        self.draw(y0, out, w, |[r, g, b]| argb(r, g, b))
    }

    /// Hasil penuh terus ke bitmap RGBA (`stride` piksel setiap baris).
    pub fn render_frame(&mut self, out: &mut [i32], stride: usize) -> bool {
        if stride < self.st.w || out.len() < stride * self.st.h {
            return false;
        }
        let n = stride * self.st.h;
        self.draw(0, &mut out[..n], stride, |[r, g, b]| argb(b, g, r))
    }

    fn draw(&mut self, y0: usize, out: &mut [i32], stride: usize, pack: impl Fn([i32; 3]) -> i32 + Sync) -> bool {
        let (st, t) = (&self.st, &self.t);
        let (w, cw) = (st.w, st.cw);
        let Some(l) = &self.local else { return false };
        let inv = 1.0 / st.n as f32;
        let gains = par::rows(out, stride, || (99f32, 0f32), |mm, r, line| {
            let y = y0 + r;
            let (r0, r1, fy) = cell(y, l.gh);
            let (top, bot) = (&l.cells[r0 * l.gw..][..l.gw], &l.cells[r1 * l.gw..][..l.gw]);
            let ys = &st.y[y * w..][..w];
            let uv = &l.uv[y / 2 * cw..][..cw];
            // sel berjiran sama untuk setiap SPAN piksel (sempadan sel jatuh pada gandaan CELL / 2), jadi gelung
            // di bawah tiada jadual kecuali gamma dan boleh divektorkan oleh pengkompil
            for (i, o) in line[..w].chunks_mut(SPAN).enumerate() {
                let x0 = i * SPAN;
                let n = o.len();
                let mut lin = [[0f32; SPAN]; 3];
                let (mut py, mut pu, mut pv) = ([0u16; SPAN], [0u16; SPAN], [0u16; SPAN]);
                py[..n].copy_from_slice(&ys[x0..][..n]);
                for (i, c) in uv[x0 / 2..][..n.div_ceil(2)].iter().enumerate() {
                    (pu[2 * i], pu[2 * i + 1], pv[2 * i], pv[2 * i + 1]) = (c[0], c[0], c[1], c[1]);
                }
                for x in 0..SPAN {
                    let [u, v] = [pu[x], pv[x]].map(|c| f32::from(c) * inv - 128.0);
                    [lin[0][x], lin[1][x], lin[2][x]] = rgb(f32::from(py[x]) * inv, u, v);
                }
                lin.iter_mut().for_each(|l| *l = t.linear_span(l));
                let mut pl = [0f32; SPAN];
                for x in 0..SPAN {
                    pl[x] = log2(luma([lin[0][x], lin[1][x], lin[2][x]]).max(1e-6));
                }
                // gandaan piksel sendiri (untuk piksel yang jauh berbeza dari semua sel berjiran)
                let (mut sw, mut sg) = ([SELF_W; SPAN], [0f32; SPAN]);
                for x in 0..n {
                    let oi = ((pl[x] + 24.0) * 64.0 + 0.5) as usize;
                    sg[x] = SELF_W * l.own[oi.min(l.own.len() - 1)];
                }
                let (c0, c1, _) = cell(x0, l.gw);
                let mut fx = [0f32; SPAN];
                for (x, f) in fx.iter_mut().enumerate() {
                    let g = ((x0 + x) as f32 + 0.5) / CELL as f32 - 0.5;
                    *f = (g - c0 as f32).clamp(0.0, 1.0);
                }
                for ((b, g), right, ky) in
                    [(top[c0], 0f32, 1.0 - fy), (top[c1], 1.0, 1.0 - fy), (bot[c0], 0.0, fy), (bot[c1], 1.0, fy)]
                {
                    for x in 0..SPAN {
                        let k = ky * (1.0 - right - fx[x] + 2.0 * right * fx[x]) * weight(pl[x] - b);
                        sw[x] += k;
                        sg[x] += k * g;
                    }
                }
                let mut gn = [0f32; SPAN];
                for x in 0..SPAN {
                    gn[x] = exp2(sg[x] / sw[x]);
                }
                for g in &gn[..n] {
                    *mm = (mm.0.min(*g), mm.1.max(*g));
                }
                for x in 0..SPAN {
                    let c = [lin[0][x] * gn[x], lin[1][x] * gn[x], lin[2][x] * gn[x]];
                    // terlebih putih: skala bersama (warna kekal), bukan klip setiap saluran
                    let k = 1.0 / c[0].max(c[1]).max(c[2]).max(1.0);
                    for i in 0..3 {
                        lin[i][x] = c[i] * k;
                    }
                }
                let e = [t.encode_span(&lin[0]), t.encode_span(&lin[1]), t.encode_span(&lin[2])];
                for (x, o) in o.iter_mut().enumerate() {
                    *o = pack([e[0][x], e[1][x], e[2][x]]);
                }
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
