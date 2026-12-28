//! Mod malam gaya "Night Sight": purata beberapa bingkai YUV resolusi penuh, kemudian dicerahkan
//! dengan lengkung filmik. Penerangan langkah: `Night.java`.
use crate::par;
use crate::stack::{argb, Plane, Rules, Stack};
use std::fmt::Write;

/// Piksel setiap langkah render().
const SPAN: usize = 32;

struct Tone {
    /// Jumlah Y -> tahap keluaran.
    level: Vec<u8>,
    /// Gandaan setempat untuk warna.
    ratio: Vec<f32>,
    uv: Vec<[u16; 2]>,
}

pub struct Night {
    st: Stack,
    tone: Option<Tone>,
    note: String,
}

/// Lengkung filmik (Reinhard dengan titik putih `w`).
fn filmic(x: f64, w: f64) -> f64 {
    x * (1.0 + x / (w * w)) / (1.0 + x)
}

impl Night {
    pub fn new(w: usize, h: usize) -> Option<Night> {
        let rules = Rules { luma: 28, chroma: 20, sticky: false, mean_small: false };
        Some(Night { st: Stack::new(w, h, rules)?, tone: None, note: String::new() })
    }

    pub fn add(&mut self, y: Plane, u: Plane, v: Plane) -> bool {
        let Some(a) = self.st.add(y, u, v) else { return false };
        if self.st.n > 1 {
            let _ = write!(self.note, " b{}({},{} tolak {}%)", self.st.n, a.dx, a.dy, a.rejected);
        }
        true
    }

    /// `lift` (0..1) = betapa gelap adegan. Selepas ini `render` boleh dipanggil.
    pub fn finish(&mut self, lift: f32) -> bool {
        let st = &self.st;
        if st.n == 0 {
            return false;
        }
        let max = 255 * st.n as usize;
        // histogram Y (jumlah) untuk titik hitam (persentil 0.5%) dan purata
        let (mut hist, mut sum) = ([0usize; 256], 0u64);
        for &y in st.y.iter().step_by(7) {
            let v = usize::from(y) * 255 / max;
            hist[v] += 1;
            sum += v as u64;
        }
        let samples = st.y.len().div_ceil(7);
        let mut acc = 0;
        let black = hist
            .iter()
            .position(|&n| {
                acc += n;
                acc > samples / 200
            })
            .unwrap_or(0)
            .min(24) as f64;
        let mean = (sum as f64 / samples as f64 - black).max(1.0) / (255.0 - black);
        let target = 0.30 + 0.06 * f64::from(lift);
        // gandaan dicari supaya purata SELEPAS lengkung filmik mencapai sasaran (had 6x)
        let (mut gain, mut hi) = (1f64, 6f64);
        for _ in 0..30 {
            let g = (gain + hi) / 2.0;
            if filmic(mean * g, g) < target { gain = g } else { hi = g }
        }
        // LUT atas jumlah Y: ketepatan 8 + log2(n) bit
        let bl = black / 255.0;
        let (level, ratio) = (0..=max)
            .map(|i| {
                let v = (i as f64 / max as f64 - bl).max(0.0) / (1.0 - bl);
                let y = filmic(v * gain, gain);
                // kontras S ringan di tengah supaya tidak pudar
                let y = (y + 0.10 * y * (1.0 - y) * (2.0 * y - 1.0)).clamp(0.0, 1.0);
                let x = i as f64 / max as f64;
                let r = if x <= 0.004 { 1.0 } else { y / x };
                ((y * 255.0 + 0.5).floor() as u8, r.min(1.6) as f32)
            })
            .unzip();
        let _ = write!(
            self.note,
            " bingkai={} hitam={black} purata={mean:.3} gandaan={gain:.2}",
            st.n
        );
        let Some(uv) = st.smooth_uv() else { return false };
        self.tone = Some(Tone { level, ratio, uv });
        true
    }

    /// Baris ARGB keluaran bermula di `y0`.
    pub fn render(&self, y0: usize, out: &mut [i32]) -> bool {
        let st = &self.st;
        let (w, cw) = (st.w, st.cw);
        let Some(t) = &self.tone else { return false };
        if !out.len().is_multiple_of(w) || y0 + out.len() / w > st.h {
            return false;
        }
        let n = st.n as f32;
        par::rows(out, w, || (), |_, r, line| {
            let y = y0 + r;
            let ys = &st.y[y * w..][..w];
            let uv = &t.uv[(y / 2).min(st.ch - 1) * cw..][..cw];
            // jadual dahulu, kemudian aritmetik sahaja: gelung kedua divektorkan
            for (i, o) in line.chunks_mut(SPAN).enumerate() {
                let (mut lum, mut k, mut u, mut v) = ([0i32; SPAN], [0f32; SPAN], [0f32; SPAN], [0f32; SPAN]);
                for x in 0..o.len() {
                    let s = usize::from(ys[i * SPAN + x]);
                    (lum[x], k[x]) = (i32::from(t.level[s]), t.ratio[s]);
                    let c = uv[((i * SPAN + x) / 2).min(cw - 1)];
                    (u[x], v[x]) = (f32::from(c[0]), f32::from(c[1]));
                }
                let mut p = [0i32; SPAN];
                for x in 0..SPAN {
                    // tepu ikut gandaan setempat, dikurangkan sedikit dalam bayang (hingar)
                    let (lum, k) = (lum[x], k[x] * if lum[x] < 40 { 0.75 } else { 0.95 });
                    let [u, v] = [u[x], v[x]].map(|c| ((c / n - 128.0) * k) as i32 as f32);
                    let r = lum + (1.402 * v) as i32;
                    let g = lum - (0.344 * u + 0.714 * v) as i32;
                    let b = lum + (1.772 * u) as i32;
                    p[x] = argb(r.clamp(0, 255), g.clamp(0, 255), b.clamp(0, 255));
                }
                o.copy_from_slice(&p[..o.len()]);
            }
        });
        true
    }

    /// Ringkasan untuk log.
    pub fn note(&self) -> &str {
        &self.note
    }
}
