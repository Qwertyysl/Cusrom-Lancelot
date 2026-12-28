//! Subjek gambar untuk Galeri (buang latar): rangkaian U^2-Net kecil (app/Gallery/res/raw/subjek.bin, dijana oleh app/model/tukar.py) dijalankan terus di sini, tanpa
//! pustaka ML, kemudian tepi topeng dikemaskan mengikut gambar (penapis berpandu).
use crate::par;

/// Sisi masukan rangkaian.
pub const SIDE: usize = 320;
const LANE: usize = 8;

#[derive(Debug, Clone)]
enum Op {
    Conv { cin: usize, cout: usize, k: usize, dil: usize, relu: bool, w: Vec<f32>, b: Vec<f32> },
    Pool,
    Resize(usize),
    Concat,
    Add,
}

struct Step {
    out: usize,
    ins: Vec<usize>,
    op: Op,
}

#[derive(Clone, Default)]
struct Tensor {
    ch: usize,
    side: usize,
    d: Vec<f32>,
}

pub struct Net {
    steps: Vec<Step>,
    /// langkah terakhir yang membaca setiap tensor
    last: Vec<usize>,
}

fn half(h: u16) -> f32 {
    let (s, e, m) = ((h as u32 >> 15) << 31, (h >> 10 & 31) as i32, (h & 1023) as f32);
    let v = if e == 0 { m * 2f32.powi(-24) } else { (1.0 + m / 1024.0) * 2f32.powi(e - 15) };
    f32::from_bits(v.to_bits() | s)
}

/// a * b + c; arahan fmla pada ARM, biasa pada hos (libm fma perisian sangat perlahan).
#[inline(always)]
fn fma(a: f32, b: f32, c: f32) -> f32 {
    if cfg!(any(target_arch = "aarch64", target_feature = "fma")) { a.mul_add(b, c) } else { a * b + c }
}

impl Net {
    pub fn parse(b: &[u8]) -> Option<Net> {
        let u = |o: usize| Some(u32::from_le_bytes(b.get(o..o + 4)?.try_into().ok()?) as usize);
        if b.get(..4)? != b"CRS1" {
            return None;
        }
        let (nt, no) = (u(4)?, u(8)?);
        if nt > 4096 || no > 4096 {
            return None;
        }
        let (mut o, mut steps) = (12, Vec::with_capacity(no));
        for _ in 0..no {
            let (code, out, a) = (u(o)?, u(o + 4)?, u(o + 8)?);
            let (ins, op, words) = match code {
                1 => {
                    let v = (u(o + 12)?, u(o + 16)?, u(o + 20)?, u(o + 24)?);
                    if v.0 > 1024 || v.1 > 1024 || !matches!(v.2, 1 | 3) || !(1..=16).contains(&v.3) {
                        return None;
                    }
                    (vec![a], Op::Conv { cin: v.0, cout: v.1, k: v.2, dil: v.3, relu: u(o + 28)? != 0, w: vec![], b: vec![] }, 8)
                }
                2 => (vec![a], Op::Pool, 8),
                3 => (vec![a], Op::Resize(u(o + 12).filter(|s| (1..=SIDE).contains(s))?), 8),
                4 if a <= 16 => ((0..a).map(|i| u(o + 12 + 4 * i)).collect::<Option<_>>()?, Op::Concat, (3 + a).div_ceil(8) * 8),
                5 => (vec![a, u(o + 12)?], Op::Add, 8),
                _ => return None,
            };
            if out == 0 || out >= nt || ins.iter().any(|&i| i >= out) {
                return None;
            }
            steps.push(Step { out, ins, op });
            o += words * 4;
        }
        let mut take = |n: usize| {
            let v = b.get(o..o + 2 * n)?.chunks_exact(2).map(|c| half(u16::from_le_bytes([c[0], c[1]]))).collect();
            o += 2 * n;
            Some(v)
        };
        for s in &mut steps {
            if let Op::Conv { cin, cout, k, w, b, .. } = &mut s.op {
                *w = take(*cin * *cout * *k * *k)?;
                *b = take(*cout)?;
            }
        }
        let mut last = vec![0; nt];
        for (i, s) in steps.iter().enumerate() {
            s.ins.iter().for_each(|&t| last[t] = i);
        }
        (steps.last()?.out == nt - 1).then_some(Net { steps, last })
    }

    /// `x`: 3 x SIDE x SIDE ternormal. Pulang peta sebelum sigmoid, SIDE x SIDE.
    pub fn run(&self, x: Vec<f32>) -> Option<Vec<f32>> {
        let mut t: Vec<Tensor> = vec![Tensor::default(); self.last.len()];
        t[0] = Tensor { ch: 3, side: SIDE, d: x };
        for (i, s) in self.steps.iter().enumerate() {
            let a = &t[s.ins[0]];
            if a.d.len() != a.ch * a.side * a.side || a.d.is_empty() {
                return None;
            }
            let r = match &s.op {
                Op::Conv { cin, cout, k, dil, relu, w, b } if *cin == a.ch => conv(a, *cout, *k, *dil, *relu, w, b),
                Op::Conv { .. } => return None,
                Op::Pool => pool(a),
                Op::Resize(n) => resize(a, *n),
                Op::Concat | Op::Add if s.ins.iter().any(|&i| t[i].side != a.side) => return None,
                Op::Concat => Tensor {
                    ch: s.ins.iter().map(|&i| t[i].ch).sum(),
                    side: a.side,
                    d: s.ins.iter().flat_map(|&i| t[i].d.iter().copied()).collect(),
                },
                Op::Add => Tensor { d: a.d.iter().zip(&t[s.ins[1]].d).map(|(p, q)| p + q).collect(), ..*a },
            };
            t[s.out] = r;
            s.ins.iter().filter(|&&j| self.last[j] == i).for_each(|&j| t[j].d = Vec::new());
        }
        t.pop().filter(|r| r.ch == 1 && r.side == SIDE).map(|r| r.d)
    }
}

/// Konvolusi: setiap baris keluaran, jiran disusun dalam panel 8 lajur, kemudian 4 saluran keluar serentak.
fn conv(a: &Tensor, cout: usize, k: usize, dil: usize, relu: bool, w: &[f32], b: &[f32]) -> Tensor {
    let (n, taps) = (a.side, a.ch * k * k);
    let pad = dil * (k / 2);
    let mut out = vec![0f32; cout * n * n];
    // baris y bagi semua saluran keluaran ditulis oleh satu thread sahaja
    let mut rows: Vec<Vec<&mut [f32]>> = (0..n).map(|_| Vec::with_capacity(cout)).collect();
    for (i, r) in out.chunks_exact_mut(n).enumerate() {
        rows[i % n].push(r);
    }
    // pemberat: 4 saluran keluar bersebelahan
    let mut pw = vec![0f32; cout.div_ceil(4) * 4 * taps];
    for (o, wo) in w.chunks_exact(taps).enumerate() {
        for (t, v) in wo.iter().enumerate() {
            pw[(o / 4 * taps + t) * 4 + o % 4] = *v;
        }
    }
    par::each(
        rows.into_iter().enumerate(),
        || (vec![0f32; n + 2 * pad + LANE], vec![[0f32; LANE]; taps * n.div_ceil(LANE)]),
        |(line, panel), (y, mut dst)| {
            for t in 0..taps {
                let (c, ky, kx) = (t / (k * k), t / k % k, t % k);
                let sy = (y + ky * dil).wrapping_sub(pad);
                if kx == 0 {
                    line.fill(0.0);
                    if sy < n {
                        line[pad..pad + n].copy_from_slice(&a.d[(c * n + sy) * n..][..n]);
                    }
                }
                for (p, s) in line[kx * dil..][..n.div_ceil(LANE) * LANE.min(n)].chunks(LANE).enumerate() {
                    panel[p * taps + t][..s.len()].copy_from_slice(s);
                }
            }
            for (g, group) in dst.chunks_mut(4).enumerate() {
                let kw = &pw[g * taps * 4..][..taps * 4];
                for (p, pan) in panel.chunks_exact(taps).enumerate() {
                    let mut acc = [[0f32; LANE]; 4];
                    for (v, q) in pan.iter().zip(kw.chunks_exact(4)) {
                        for (r, &m) in acc.iter_mut().zip(q) {
                            for (x, &s) in r.iter_mut().zip(v) {
                                *x = fma(m, s, *x);
                            }
                        }
                    }
                    for (j, row) in group.iter_mut().enumerate() {
                        let end = n.min((p + 1) * LANE);
                        for (d, v) in row[p * LANE..end].iter_mut().zip(acc[j]) {
                            let v = v + b[g * 4 + j];
                            *d = if relu { v.max(0.0) } else { v };
                        }
                    }
                }
            }
        },
    );
    Tensor { ch: cout, side: n, d: out }
}

fn pool(a: &Tensor) -> Tensor {
    let (n, m) = (a.side, a.side.div_ceil(2));
    let mut d = vec![0f32; a.ch * m * m];
    par::rows(&mut d, m, || (), |_, i, row| {
        let (c, y) = (i / m, i % m);
        let (r0, r1) = (&a.d[(c * n + 2 * y) * n..][..n], &a.d[(c * n + (2 * y + 1).min(n - 1)) * n..][..n]);
        for (x, o) in row.iter_mut().enumerate() {
            let (p, q) = (2 * x, (2 * x + 1).min(n - 1));
            *o = r0[p].max(r0[q]).max(r1[p]).max(r1[q]);
        }
    });
    Tensor { ch: a.ch, side: m, d }
}

/// Titik sampel bilinear (pusat piksel) bagi setiap kedudukan keluaran.
fn taps(from: usize, to: usize) -> Vec<(usize, usize, f32)> {
    let k = from as f32 / to as f32;
    (0..to)
        .map(|i| {
            let p = ((i as f32 + 0.5) * k - 0.5).clamp(0.0, (from - 1) as f32);
            (p as usize, (p as usize + 1).min(from - 1), p.fract())
        })
        .collect()
}

fn resize(a: &Tensor, m: usize) -> Tensor {
    if m == a.side {
        return a.clone();
    }
    let (n, t) = (a.side, taps(a.side, m));
    let mut d = vec![0f32; a.ch * m * m];
    par::rows(&mut d, m, || (), |_, i, row| {
        let (c, (y0, y1, fy)) = (i / m, t[i % m]);
        let (r0, r1) = (&a.d[(c * n + y0) * n..][..n], &a.d[(c * n + y1) * n..][..n]);
        for (o, &(x0, x1, fx)) in row.iter_mut().zip(&t) {
            let (u, v) = (r0[x0] + (r0[x1] - r0[x0]) * fx, r1[x0] + (r1[x1] - r1[x0]) * fx);
            *o = u + (v - u) * fy;
        }
    });
    Tensor { ch: a.ch, side: m, d }
}

/// Gambar RGBA -> topeng 0..=255 saiz `w` x `h`. None jika model rosak atau tiada subjek yang jelas.
pub fn detect(net: &Net, px: &[u8], w: usize, h: usize, stride: usize) -> Option<Vec<u8>> {
    if w < 16 || h < 16 || stride < w * 4 || px.len() < stride * (h - 1) + w * 4 {
        return None;
    }
    // purata kawasan ke 320x320
    let mut x = vec![0f32; 3 * SIDE * SIDE];
    for oy in 0..SIDE {
        let (y0, y1) = (oy * h / SIDE, ((oy + 1) * h / SIDE).max(oy * h / SIDE + 1));
        for ox in 0..SIDE {
            let (x0, x1) = (ox * w / SIDE, ((ox + 1) * w / SIDE).max(ox * w / SIDE + 1));
            let mut s = [0u32; 3];
            for y in y0..y1 {
                for p in px[y * stride + x0 * 4..y * stride + x1 * 4].chunks_exact(4) {
                    (0..3).for_each(|c| s[c] += p[c] as u32);
                }
            }
            let k = 1.0 / ((y1 - y0) * (x1 - x0)) as f32;
            (0..3).for_each(|c| x[(c * SIDE + oy) * SIDE + ox] = s[c] as f32 * k);
        }
    }
    let top = x.iter().fold(1f32, |a, &b| a.max(b));
    for (c, (m, s)) in [(0.485, 0.229), (0.456, 0.224), (0.406, 0.225)].into_iter().enumerate() {
        x[c * SIDE * SIDE..][..SIDE * SIDE].iter_mut().for_each(|v| *v = (*v / top - m) / s);
    }
    let mut r = net.run(x)?;
    r.iter_mut().for_each(|v| *v = 1.0 / (1.0 + (-*v).exp()));
    let (lo, hi) = r.iter().fold((1f32, 0f32), |(l, u), &v| (l.min(v), u.max(v)));
    if !(hi > 0.5) {
        return None;
    }
    r.iter_mut().for_each(|v| *v = (*v - lo) / (hi - lo));
    let (tx, ty) = (taps(SIDE, w), taps(SIDE, h));
    let mut out = vec![0u8; w * h];
    par::rows(&mut out, w, || (), |_, y, row| {
        let (y0, y1, fy) = ty[y];
        for (o, &(x0, x1, fx)) in row.iter_mut().zip(&tx) {
            let g = |y: usize| r[y * SIDE + x0] + (r[y * SIDE + x1] - r[y * SIDE + x0]) * fx;
            *o = ((g(y0) + (g(y1) - g(y0)) * fy) * 255.0 + 0.5) as u8;
        }
    });
    Some(out)
}

/// Purata kotak jejari `r` (tepi dipotong), dua laluan.
pub(crate) fn boxed(src: &[f32], w: usize, h: usize, r: usize) -> Vec<f32> {
    let pass = |src: &[f32], w: usize, h: usize| {
        // baris -> lajur (transpos), jadi dua panggilan memberi susunan asal
        let mut mid = vec![0f32; w * h];
        par::rows(&mut mid, w, || (), |_, y, row| {
            let s = &src[y * w..][..w];
            let mut acc: f32 = s[..r.min(w)].iter().sum();
            for x in 0..w {
                if x + r < w {
                    acc += s[x + r];
                }
                if x > r {
                    acc -= s[x - r - 1];
                }
                row[x] = acc / ((x + r).min(w - 1) - x.saturating_sub(r) + 1) as f32;
            }
        });
        let mut out = vec![0f32; w * h];
        par::rows(&mut out, h, || (), |_, x, col| {
            col.iter_mut().enumerate().for_each(|(y, o)| *o = mid[y * w + x]);
        });
        out
    };
    pass(&pass(src, w, h), h, w)
}

/// Kemaskan tepi topeng mengikut warna gambar (penapis berpandu warna, He dkk.) dan jadikan bahagian dalam/luar pejal.
pub fn refine(px: &[u8], stride: usize, mask: &mut [u8], w: usize, h: usize, r: usize) -> bool {
    if r == 0 || w < 8 || h < 8 || mask.len() != w * h || stride < w * 4 || px.len() < stride * h {
        return false;
    }
    let ch = |c: usize| -> Vec<f32> {
        (0..w * h).map(|i| px[i / w * stride + i % w * 4 + c] as f32 / 255.0).collect()
    };
    let i = [ch(0), ch(1), ch(2)];
    let p: Vec<f32> = mask.iter().map(|&v| v as f32 / 255.0).collect();
    let mul = |a: &[f32], b: &[f32]| boxed(&a.iter().zip(b).map(|(x, y)| x * y).collect::<Vec<_>>(), w, h, r);
    let mi = [boxed(&i[0], w, h, r), boxed(&i[1], w, h, r), boxed(&i[2], w, h, r)];
    let mp = boxed(&p, w, h, r);
    let ip = [mul(&i[0], &p), mul(&i[1], &p), mul(&i[2], &p)];
    let ii = [mul(&i[0], &i[0]), mul(&i[0], &i[1]), mul(&i[0], &i[2]), mul(&i[1], &i[1]), mul(&i[1], &i[2]), mul(&i[2], &i[2])];
    let mut co = [vec![0f32; w * h], vec![0f32; w * h], vec![0f32; w * h], vec![0f32; w * h]];
    const E: f32 = 4e-4;
    for n in 0..w * h {
        let m = [mi[0][n], mi[1][n], mi[2][n]];
        let c = [ip[0][n] - m[0] * mp[n], ip[1][n] - m[1] * mp[n], ip[2][n] - m[2] * mp[n]];
        let (a, b, d) = (ii[0][n] - m[0] * m[0] + E, ii[1][n] - m[0] * m[1], ii[2][n] - m[0] * m[2]);
        let (e, f, g) = (ii[3][n] - m[1] * m[1] + E, ii[4][n] - m[1] * m[2], ii[5][n] - m[2] * m[2] + E);
        // songsang matriks simetri 3x3
        let (q0, q1, q2) = (e * g - f * f, d * f - b * g, b * f - d * e);
        let det = a * q0 + b * q1 + d * q2;
        let k = if det.abs() > 1e-12 { 1.0 / det } else { 0.0 };
        let v = [
            (q0 * c[0] + q1 * c[1] + q2 * c[2]) * k,
            (q1 * c[0] + (a * g - d * d) * c[1] + (b * d - a * f) * c[2]) * k,
            (q2 * c[0] + (b * d - a * f) * c[1] + (a * e - b * b) * c[2]) * k,
        ];
        (0..3).for_each(|j| co[j][n] = v[j]);
        co[3][n] = mp[n] - v[0] * m[0] - v[1] * m[1] - v[2] * m[2];
    }
    let co = co.map(|v| boxed(&v, w, h, r));
    for n in 0..w * h {
        let v = co[0][n] * i[0][n] + co[1][n] * i[1][n] + co[2][n] * i[2][n] + co[3][n];
        // regangkan supaya dalam pejal dan luar kosong, tepi kekal lembut
        let v = ((v - 0.2) / 0.6).clamp(0.0, 1.0);
        mask[n] = (v * v * (3.0 - 2.0 * v) * 255.0 + 0.5) as u8;
    }
    true
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Konvolusi rujukan terus daripada takrif.
    fn naive(a: &Tensor, cout: usize, k: usize, dil: usize, w: &[f32], b: &[f32]) -> Vec<f32> {
        let (n, pad) = (a.side as isize, (dil * (k / 2)) as isize);
        let mut out = vec![];
        for o in 0..cout {
            for y in 0..n {
                for x in 0..n {
                    let mut s = b[o];
                    for c in 0..a.ch {
                        for ky in 0..k {
                            for kx in 0..k {
                                let (yy, xx) = (y + (ky * dil) as isize - pad, x + (kx * dil) as isize - pad);
                                if (0..n).contains(&yy) && (0..n).contains(&xx) {
                                    s += w[((o * a.ch + c) * k + ky) * k + kx] * a.d[((c as isize * n + yy) * n + xx) as usize];
                                }
                            }
                        }
                    }
                    out.push(s.max(0.0));
                }
            }
        }
        out
    }

    fn noise(n: usize, mut s: u32) -> Vec<f32> {
        (0..n).map(|_| { s = s.wrapping_mul(1664525).wrapping_add(1013904223); (s >> 16) as f32 / 32768.0 - 1.0 }).collect()
    }

    #[test]
    fn conv_sama_dengan_takrif() {
        for (side, cin, cout, k, dil) in [(10, 3, 6, 3, 1), (13, 5, 4, 3, 4), (5, 2, 9, 3, 8), (16, 6, 1, 1, 1), (3, 1, 1, 3, 2)] {
            let a = Tensor { ch: cin, side, d: noise(cin * side * side, 7) };
            let (w, b) = (noise(cin * cout * k * k, 9), noise(cout, 11));
            let (r, e) = (conv(&a, cout, k, dil, true, &w, &b).d, naive(&a, cout, k, dil, &w, &b));
            assert!(r.iter().zip(&e).all(|(p, q)| (p - q).abs() < 1e-4), "{side} {cin} {cout} {k} {dil}");
        }
    }

    #[test]
    fn half_tepat() {
        for (h, f) in [(0x3C00, 1.0), (0xC000, -2.0), (0x3555, 0.33325195), (0x0001, 5.9604645e-8), (0, 0.0)] {
            assert_eq!(half(h), f);
        }
    }

    #[test]
    fn model_rosak_ditolak() {
        assert!(Net::parse(b"").is_none() && Net::parse(b"CRS1").is_none() && Net::parse(&[255; 4000]).is_none());
        let m = std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/../../Gallery/res/raw/subjek.bin")).unwrap();
        assert!(Net::parse(&m[..m.len() - 2]).is_none());
        assert_eq!(Net::parse(&m).unwrap().steps.len(), 252);
    }

    /// Cakera terang atas latar gelap: topeng mesti mengikut cakera itu, dan tepinya kemas selepas refine.
    #[test]
    fn cakera_dikesan() {
        let m = std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/../../Gallery/res/raw/subjek.bin")).unwrap();
        let net = Net::parse(&m).unwrap();
        let (w, h) = (270usize, 480usize);
        let inside = |x: usize, y: usize| (x as f32 - 135.0).powi(2) + (y as f32 - 260.0).powi(2) < 80f32.powi(2);
        let px: Vec<u8> = (0..w * h).flat_map(|i| if inside(i % w, i / w) { [230, 120, 40, 255] } else { [30, 50, 70, 255] }).collect();
        let mut k = detect(&net, &px, w, h, w * 4).unwrap();
        assert!(refine(&px, w * 4, &mut k, w, h, 6));
        let bad = (0..w * h).filter(|&i| (k[i] > 127) != inside(i % w, i / w)).count();
        assert!(bad * 200 < w * h, "{bad} piksel salah");
        assert!(!refine(&px, w * 4, &mut k, w, h, 0));
    }
}
