//! Subjek gambar untuk Galeri (buang latar): rangkaian U^2-Net kecil (app/Gallery/res/raw/subjek.bin, dijana oleh app/model/tukar.py) dijalankan terus di sini, tanpa
//! pustaka ML, kemudian tepi topeng dikemaskan mengikut gambar (penapis berpandu).
use crate::par;

/// Sisi masukan rangkaian.
pub const SIDE: usize = 320;
/// Lajur dan saluran keluar yang dikira serentak oleh `Nombor::darab`.
const LANE: usize = 16;
const KUMP: usize = 8;
/// Tap setiap blok: panel dan pemberat blok itu kekal dalam cache L1 sepanjang semua saluran keluar.
const BLOK: usize = 64;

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
    /// hasil Concat yang hanya dibaca oleh konvolusi: saluran dirujuk terus, tiada salinan
    rujuk: Vec<bool>,
}

/// Penimbal yang diguna semula antara lapisan: setiap peruntukan besar (sehingga 26 MB) dikosongkan halaman demi halaman
/// oleh kernel, dan itu memakan masa hampir sebanyak pengiraannya.
#[derive(Default)]
struct Gudang<T> {
    bebas: Vec<Vec<f32>>,
    kerja: Vec<Kerja<T>>,
}

impl<T> Gudang<T> {
    /// `n` nombor dengan isi lama; pemanggil menulis kesemuanya.
    fn ambil(&mut self, n: usize) -> Vec<f32> {
        let muat = (0..self.bebas.len()).filter(|&i| self.bebas[i].capacity() >= n).min_by_key(|&i| self.bebas[i].capacity());
        let mut v = muat.map(|i| self.bebas.swap_remove(i)).unwrap_or_default();
        v.resize(n, 0.0);
        v
    }
    fn pulang(&mut self, v: Vec<f32>) {
        if v.capacity() > 0 {
            self.bebas.push(v);
        }
    }
}

/// Ruang kerja satu thread, juga diguna semula.
#[derive(Default)]
struct Kerja<T> {
    lin: Vec<f32>,
    siap: Vec<T>,
    tmp: Vec<f32>,
    panel: Vec<[T; LANE]>,
    keluar: Vec<f32>,
    acc: Vec<[[f32; LANE]; KUMP]>,
}

fn half(h: u16) -> f32 {
    let (s, v) = ((h as u32 >> 15) << 31, (h & 0x7FFF) as u32);
    // subnormal: m * 2^-24; selainnya hanya bias eksponen yang berubah
    let v = if v < 0x400 { v as f32 * f32::from_bits(0x3380_0000) } else { f32::from_bits((v << 13) + (112 << 23)) };
    f32::from_bits(v.to_bits() | s)
}

/// a * b + c; arahan fmla pada ARM, biasa pada hos (libm fma perisian sangat perlahan).
#[inline(always)]
fn fma(a: f32, b: f32, c: f32) -> f32 {
    if cfg!(any(target_arch = "aarch64", target_feature = "fma")) { a.mul_add(b, c) } else { a * b + c }
}

/// Jenis nombor dalam gelung konvolusi. Pemproses telefon (A75/A55) mendarab dua kali lebih banyak nombor 16-bit
/// setiap arahan, dan pemberat model memang disimpan 16-bit; pemproses tanpa arahan itu menggunakan f32.
trait Nombor: Copy + Default + Send + Sync {
    fn pek(src: &[f32], dst: &mut [Self]);
    /// acc[j][x] += jumlah p[t][x] * w[t][j]
    /// # Safety
    /// Pemproses mesti menyokong arahan jenis ini (`separuh()` untuk F16).
    unsafe fn darab(p: &[[Self; LANE]], w: &[[Self; KUMP]], acc: &mut [[f32; LANE]; KUMP]);
}

impl Nombor for f32 {
    fn pek(src: &[f32], dst: &mut [f32]) {
        dst.copy_from_slice(src);
    }
    unsafe fn darab(p: &[[f32; LANE]], w: &[[f32; KUMP]], acc: &mut [[f32; LANE]; KUMP]) {
        // 4 saluran x 8 lajur serentak: muat dalam 16 daftar
        for q in 0..KUMP / 4 {
            for l in 0..LANE / 8 {
                let mut a: [[f32; 8]; 4] = std::array::from_fn(|j| std::array::from_fn(|x| acc[q * 4 + j][l * 8 + x]));
                for (v, m) in p.iter().zip(w) {
                    for (r, &m) in a.iter_mut().zip(&m[q * 4..q * 4 + 4]) {
                        for (x, &s) in r.iter_mut().zip(&v[l * 8..l * 8 + 8]) {
                            *x = fma(m, s, *x);
                        }
                    }
                }
                a.iter().enumerate().for_each(|(j, r)| acc[q * 4 + j][l * 8..l * 8 + 8].copy_from_slice(r));
            }
        }
    }
}

#[cfg(target_arch = "aarch64")]
#[derive(Clone, Copy, Default)]
#[repr(transparent)]
struct F16(u16);

#[cfg(target_arch = "aarch64")]
impl Nombor for F16 {
    fn pek(src: &[f32], dst: &mut [F16]) {
        use std::arch::aarch64::*;
        let (s, d) = (src.chunks(4), dst.chunks_mut(4));
        for (s, d) in s.zip(d) {
            let mut t = [0f32; 4];
            t[..s.len()].copy_from_slice(s);
            let mut o = [F16(0); 4];
            // SAFETY: NEON sentiasa ada pada aarch64; kedua-dua tatasusunan 4 unsur.
            unsafe { vst1_u16(o.as_mut_ptr().cast(), vreinterpret_u16_f16(vcvt_f16_f32(vld1q_f32(t.as_ptr())))) };
            d.copy_from_slice(&o[..d.len()]);
        }
    }
    #[target_feature(enable = "neon,fp16")]
    unsafe fn darab(p: &[[F16; LANE]], w: &[[F16; KUMP]], acc: &mut [[f32; LANE]; KUMP]) {
        use std::arch::aarch64::*;
        // jumlah satu blok sahaja dalam f16, kemudian ditambah kepada f32: ralat pembundaran tidak terkumpul
        let z = vreinterpretq_f16_u16(vdupq_n_u16(0));
        let mut a = [[z; 2]; KUMP];
        for (v, m) in p.iter().zip(w) {
            let (l, h) = (vreinterpretq_f16_u16(vld1q_u16(v.as_ptr().cast())), vreinterpretq_f16_u16(vld1q_u16(v.as_ptr().add(8).cast())));
            let m = vreinterpretq_f16_u16(vld1q_u16(m.as_ptr().cast()));
            macro_rules! satu { ($($j:literal)*) => { $( a[$j][0] = vfmaq_laneq_f16::<$j>(a[$j][0], l, m); a[$j][1] = vfmaq_laneq_f16::<$j>(a[$j][1], h, m); )* } }
            satu!(0 1 2 3 4 5 6 7);
        }
        for (r, a) in acc.iter_mut().zip(a) {
            for (i, v) in [vcvt_f32_f16(vget_low_f16(a[0])), vcvt_f32_f16(vget_high_f16(a[0])), vcvt_f32_f16(vget_low_f16(a[1])), vcvt_f32_f16(vget_high_f16(a[1]))].into_iter().enumerate() {
                let q = r.as_mut_ptr().add(i * 4);
                vst1q_f32(q, vaddq_f32(vld1q_f32(q), v));
            }
        }
    }
}

#[cfg_attr(not(target_arch = "aarch64"), allow(dead_code))]
fn separuh() -> bool {
    #[cfg(target_arch = "aarch64")]
    return std::arch::is_aarch64_feature_detected!("fp16");
    #[cfg(not(target_arch = "aarch64"))]
    false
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
        let mut rujuk = vec![false; nt];
        for (i, s) in steps.iter().enumerate().rev().filter(|(_, s)| matches!(s.op, Op::Concat)) {
            let pembaca = || steps.iter().filter(|q| q.ins.contains(&s.out));
            rujuk[s.out] = s.out != nt - 1 && pembaca().all(|q| matches!(q.op, Op::Conv { .. }));
            if rujuk[s.out] {
                let hingga = last[s.out].max(i);
                s.ins.iter().for_each(|&t| last[t] = last[t].max(hingga));
            }
        }
        (steps.last()?.out == nt - 1).then_some(Net { steps, last, rujuk })
    }

    /// `x`: 3 x SIDE x SIDE ternormal. Pulang peta sebelum sigmoid, SIDE x SIDE.
    pub fn run(&self, x: Vec<f32>) -> Option<Vec<f32>> {
        #[cfg(target_arch = "aarch64")]
        if separuh() && std::env::var_os("UKUR_F32").is_none() {
            return self.jalan::<F16>(x);
        }
        self.jalan::<f32>(x)
    }

    fn jalan<T: Nombor>(&self, x: Vec<f32>) -> Option<Vec<f32>> {
        let mut gd = Gudang::<T> { bebas: vec![], kerja: vec![] };
        let mut t: Vec<Tensor> = vec![Tensor::default(); self.last.len()];
        // tensor yang membentuk Concat rujukan
        let mut bahagian: Vec<Vec<usize>> = vec![vec![]; self.last.len()];
        t[0] = Tensor { ch: 3, side: SIDE, d: x };
        for (i, s) in self.steps.iter().enumerate() {
            let a = &t[s.ins[0]];
            let ada = |i: usize| t[i].ch > 0 && (self.rujuk[i] || t[i].d.len() == t[i].ch * t[i].side * t[i].side);
            if !s.ins.iter().all(|&i| ada(i)) {
                return None;
            }
            let r = match &s.op {
                Op::Conv { cin, cout, k, dil, relu, w, b } if *cin == a.ch => {
                    let sumber = if self.rujuk[s.ins[0]] { &bahagian[s.ins[0]][..] } else { &s.ins[..1] };
                    let nn = a.side * a.side;
                    let ch: Vec<&[f32]> = sumber.iter().flat_map(|&i| t[i].d.chunks_exact(nn)).collect();
                    conv(&mut gd, &ch, a.side, *cout, *k, *dil, *relu, w, b)
                }
                Op::Conv { .. } => return None,
                Op::Pool => pool(&mut gd, a),
                Op::Resize(n) => resize(&mut gd, a, *n),
                Op::Concat | Op::Add if s.ins.iter().any(|&i| t[i].side != a.side) => return None,
                Op::Concat => {
                    let (ch, side) = (s.ins.iter().map(|&i| t[i].ch).sum(), a.side);
                    let mut d = vec![];
                    if self.rujuk[s.out] {
                        bahagian[s.out] = s.ins.iter().flat_map(|&i| if self.rujuk[i] { bahagian[i].clone() } else { vec![i] }).collect();
                    } else {
                        s.ins.iter().for_each(|&i| d.extend_from_slice(&t[i].d));
                    }
                    Tensor { ch, side, d }
                }
                Op::Add if t[s.ins[1]].ch == a.ch => {
                    let (b, mut d) = (&t[s.ins[1]].d, gd.ambil(a.d.len()));
                    let nn = a.side * a.side;
                    par::rows_on(par::berbaloi(d.len()), &mut d, nn, || (), |_, c, o| {
                        for ((o, p), q) in o.iter_mut().zip(&a.d[c * nn..]).zip(&b[c * nn..]) {
                            *o = p + q;
                        }
                    });
                    Tensor { d, ..*a }
                }
                Op::Add => return None,
            };
            t[s.out] = r;
            // setiap tensor yang tidak dibaca lagi mengembalikan penimbalnya
            for (j, t) in t.iter_mut().enumerate().take(s.out) {
                if self.last[j] <= i {
                    gd.pulang(std::mem::take(&mut t.d));
                }
            }
        }
        t.pop().filter(|r| r.ch == 1 && r.side == SIDE).map(|r| r.d)
    }
}

#[allow(clippy::too_many_arguments)]
fn conv<T: Nombor>(gd: &mut Gudang<T>, a: &[&[f32]], n: usize, cout: usize, k: usize, dil: usize, relu: bool, w: &[f32], b: &[f32]) -> Tensor {
    if k == 3 && dil == 1 && n >= 40 && n.is_multiple_of(JUBIN) && a.len() * cout >= 256 {
        wino(gd, a, n, cout, relu, w, b)
    } else {
        terus(gd, a, n, cout, k, dil, relu, w, b)
    }
}

/// Winograd F(4,3): enam titik setiap paksi, jadi 36 pendaraban menggantikan 144 bagi setiap jubin 4x4 piksel.
const TITIK: usize = 6;
const JUBIN: usize = 4;

/// Baris masukan (6) -> titik (6).
#[inline(always)]
fn ke_titik(x: [f32; TITIK]) -> [f32; TITIK] {
    let (p, q) = (x[4] - 4.0 * x[2], x[3] - 4.0 * x[1]);
    let (r, s) = (x[4] - x[2], 2.0 * (x[3] - x[1]));
    [4.0 * x[0] - 5.0 * x[2] + x[4], p + q, p - q, r + s, r - s, 4.0 * x[1] - 5.0 * x[3] + x[5]]
}

/// Titik (6) -> piksel keluar (4).
#[inline(always)]
fn dari_titik(m: [f32; TITIK]) -> [f32; JUBIN] {
    let (p, q, r, s) = (m[1] + m[2], m[1] - m[2], m[3] + m[4], m[3] - m[4]);
    [m[0] + p + r, q + 2.0 * s, p + 4.0 * r, q + 8.0 * s + m[5]]
}

/// Pemberat (3) -> titik (6).
fn berat_titik(g: [f32; 3]) -> [f32; TITIK] {
    let (p, q) = ((g[0] + g[2]) / -6.0, g[1] / 6.0);
    let (r, s) = (g[0] / 24.0 + g[2] / 6.0, g[1] / 12.0);
    [g[0] / 4.0, p - q, p + q, r + s, r - s, g[2]]
}

/// Konvolusi 3x3 (pad 1) melalui Winograd. Setiap giliran ialah beberapa baris jubin; jubinnya disusun dalam panel LANE dan
/// `darab` yang sama seperti konvolusi terus mendarab saluran bagi setiap satu daripada 36 titik.
fn wino<T: Nombor>(gd: &mut Gudang<T>, a: &[&[f32]], n: usize, cout: usize, relu: bool, w: &[f32], b: &[f32]) -> Tensor {
    const F: usize = TITIK * TITIK;
    let cin = a.len();
    let nt = n / JUBIN;
    let ng = cout.div_ceil(KUMP);
    // pemberat[titik][kumpulan][masuk][KUMP]
    let mut pw = vec![[T::default(); KUMP]; F * ng * cin];
    for (o, wo) in w.chunks_exact(cin * 9).enumerate() {
        for (c, g) in wo.as_chunks::<9>().0.iter().enumerate() {
            let baris: [_; 3] = std::array::from_fn(|i| berat_titik([g[i * 3], g[i * 3 + 1], g[i * 3 + 2]]));
            let mut v = [0f32; F];
            for j in 0..TITIK {
                let k = berat_titik([baris[0][j], baris[1][j], baris[2][j]]);
                (0..TITIK).for_each(|i| v[i * TITIK + j] = k[i]);
            }
            let mut t = [T::default(); F];
            T::pek(&v, &mut t);
            t.iter().enumerate().for_each(|(f, t)| pw[(f * ng + o / KUMP) * cin + c][o % KUMP] = *t);
        }
    }
    let mut out = gd.ambil(cout * n * n);
    // giliran: `br` baris jubin bagi semua saluran keluaran; gambar kecil digabungkan supaya panel penuh
    let br = (64 / nt).clamp(1, 4);
    let mut rows: Vec<Vec<&mut [f32]>> = (0..nt.div_ceil(br)).map(|_| Vec::with_capacity(cout)).collect();
    for ch in out.chunks_exact_mut(n * n) {
        ch.chunks_mut(br * JUBIN * n).enumerate().for_each(|(i, r)| rows[i].push(r));
    }
    let np = (br * nt).div_ceil(LANE);
    let tl = np * LANE;
    let sedia = std::sync::Mutex::new(std::mem::take(&mut gd.kerja));
    gd.kerja = par::each_on(
        par::berbaloi(cout * cin * n * n * 9 / 8),
        rows.into_iter().enumerate(),
        || {
            let mut k = sedia.lock().ok().and_then(|mut s| s.pop()).unwrap_or_default();
            k.lin.resize(TITIK * (n + 2), 0.0);
            k.tmp.resize(F * tl, 0.0);
            k.panel.resize(F * np * cin, [T::default(); LANE]);
            k.keluar.resize(F * cout * tl, 0.0);
            k.acc.resize(ng, [[0.0; LANE]; KUMP]);
            k
        },
        |Kerja { lin, tmp, panel, keluar, acc, .. }, (g0, mut dst)| {
            let banyak = dst[0].len() / (JUBIN * n);
            for c in 0..cin {
                let src = a[c];
                for r in 0..banyak {
                    let y0 = (g0 * br + r) * JUBIN;
                    // menegak: seluruh baris serentak; di luar gambar = sifar
                    const KOSONG: [f32; SIDE] = [0.0; SIDE];
                    let l: [&[f32]; TITIK] = std::array::from_fn(|i| match (y0 + i).checked_sub(1) {
                        Some(y) if y < n => &src[y * n..][..n],
                        _ => &KOSONG[..n],
                    });
                    // peringkat keluaran memakai penimbal yang sama: tepi kiri dan kanan mesti sifar semula
                    lin.chunks_exact_mut(n + 2).for_each(|l| (l[0], l[n + 1]) = (0.0, 0.0));
                    let mut it = lin.chunks_exact_mut(n + 2);
                    let o: [&mut [f32]; TITIK] = std::array::from_fn(|_| &mut it.next().unwrap()[1..n + 1]);
                    let [o0, o1, o2, o3, o4, o5] = o;
                    for x in 0..n {
                        let v = ke_titik([l[0][x], l[1][x], l[2][x], l[3][x], l[4][x], l[5][x]]);
                        (o0[x], o1[x], o2[x], o3[x], o4[x], o5[x]) = (v[0], v[1], v[2], v[3], v[4], v[5]);
                    }
                    // mendatar: jubin ke-t bermula pada lajur 4t
                    for (i, l) in lin.chunks_exact(n + 2).enumerate() {
                        let mut it = tmp[i * TITIK * tl..][..TITIK * tl].chunks_exact_mut(tl);
                        let o: [&mut [f32]; TITIK] = std::array::from_fn(|_| &mut it.next().unwrap()[r * nt..][..nt]);
                        let [o0, o1, o2, o3, o4, o5] = o;
                        let (p, q) = (l[..n].as_chunks::<4>().0, l[4..].as_chunks::<4>().0);
                        let hujung = [l[n], l[n + 1]];
                        for t in 0..nt {
                            let p = p[t];
                            let q = q.get(t).map_or(hujung, |q| [q[0], q[1]]);
                            let v = ke_titik([p[0], p[1], p[2], p[3], q[0], q[1]]);
                            (o0[t], o1[t], o2[t], o3[t], o4[t], o5[t]) = (v[0], v[1], v[2], v[3], v[4], v[5]);
                        }
                    }
                }
                for (f, t) in tmp.chunks_exact(tl).enumerate() {
                    for (p, t) in t.as_chunks::<LANE>().0.iter().enumerate() {
                        T::pek(t, &mut panel[(f * np + p) * cin + c]);
                    }
                }
            }
            for f in 0..F {
                for p in 0..np {
                    acc.fill([[0.0; LANE]; KUMP]);
                    for (i, blok) in panel[(f * np + p) * cin..][..cin].chunks(BLOK).enumerate() {
                        for (g, acc) in acc.iter_mut().enumerate() {
                            // SAFETY: F16 hanya dipilih selepas `separuh()` mengesahkan arahannya.
                            unsafe { T::darab(blok, &pw[(f * ng + g) * cin + i * BLOK..][..blok.len()], acc) };
                        }
                    }
                    for (o, v) in acc.as_flattened().iter().enumerate().take(cout) {
                        keluar[(o * F + f) * tl + p * LANE..][..LANE].copy_from_slice(v);
                    }
                }
            }
            for (o, dst) in dst.iter_mut().enumerate() {
                let k = &keluar[o * F * tl..][..F * tl];
                for (r, dst) in dst.chunks_exact_mut(JUBIN * n).enumerate() {
                    for (i, l) in lin.chunks_exact_mut(n + 2).enumerate() {
                        let m: [&[f32]; TITIK] = std::array::from_fn(|j| &k[(i * TITIK + j) * tl + r * nt..][..nt]);
                        for (t, l) in l[..n].as_chunks_mut::<4>().0.iter_mut().enumerate() {
                            *l = dari_titik([m[0][t], m[1][t], m[2][t], m[3][t], m[4][t], m[5][t]]);
                        }
                    }
                    let mut it = lin.chunks_exact(n + 2);
                    let m: [&[f32]; TITIK] = std::array::from_fn(|_| &it.next().unwrap()[..n]);
                    let mut it = dst.chunks_exact_mut(n);
                    let [d0, d1, d2, d3]: [&mut [f32]; JUBIN] = std::array::from_fn(|_| it.next().unwrap());
                    for x in 0..n {
                        let v = dari_titik([m[0][x], m[1][x], m[2][x], m[3][x], m[4][x], m[5][x]]);
                        let v = v.map(|v| v + b[o]).map(|v| if relu { v.max(0.0) } else { v });
                        (d0[x], d1[x], d2[x], d3[x]) = (v[0], v[1], v[2], v[3]);
                    }
                }
            }
        },
    );
    gd.kerja.extend(sedia.into_inner().unwrap_or_default());
    Tensor { ch: cout, side: n, d: out }
}

/// Konvolusi: bagi setiap baris keluaran, jiran disusun dalam panel LANE lajur, kemudian KUMP saluran keluar serentak.
#[allow(clippy::too_many_arguments)]
fn terus<T: Nombor>(gd: &mut Gudang<T>, a: &[&[f32]], n: usize, cout: usize, k: usize, dil: usize, relu: bool, w: &[f32], b: &[f32]) -> Tensor {
    let taps = a.len() * k * k;
    let pad = dil * (k / 2);
    let mut out = gd.ambil(cout * n * n);
    // baris y bagi semua saluran keluaran ditulis oleh satu thread sahaja
    let mut rows: Vec<Vec<&mut [f32]>> = (0..n).map(|_| Vec::with_capacity(cout)).collect();
    for (i, r) in out.chunks_exact_mut(n).enumerate() {
        rows[i % n].push(r);
    }
    // pemberat: KUMP saluran keluar bersebelahan
    let mut pw = vec![[T::default(); KUMP]; cout.div_ceil(KUMP) * taps];
    let mut wt = vec![T::default(); taps];
    for (o, wo) in w.chunks_exact(taps).enumerate() {
        T::pek(wo, &mut wt);
        for (t, v) in wt.iter().enumerate() {
            pw[o / KUMP * taps + t][o % KUMP] = *v;
        }
    }
    let (np, ng, lebar) = (n.div_ceil(LANE), cout.div_ceil(KUMP), n + 2 * pad + LANE);
    let sedia = std::sync::Mutex::new(std::mem::take(&mut gd.kerja));
    gd.kerja = par::each_on(
        par::berbaloi(cout * taps * n * n / 4),
        rows.into_iter().enumerate(),
        || {
            let mut k = sedia.lock().ok().and_then(|mut s| s.pop()).unwrap_or_default();
            k.lin.resize(lebar, 0.0);
            k.lin.fill(0.0);
            k.siap.resize(lebar, T::default());
            k.panel.resize(taps * np, [T::default(); LANE]);
            k.acc.resize(ng, [[0.0; LANE]; KUMP]);
            k
        },
        |Kerja { lin: line, siap, panel, acc, .. }, (y, mut dst)| {
            for t in 0..taps {
                let (c, ky, kx) = (t / (k * k), t / k % k, t % k);
                let sy = (y + ky * dil).wrapping_sub(pad);
                if kx == 0 {
                    if sy < n {
                        line[pad..pad + n].copy_from_slice(&a[c][sy * n..][..n]);
                    } else {
                        line.fill(0.0);
                    }
                    T::pek(line, siap);
                }
                for p in 0..np {
                    let s = &siap[kx * dil + p * LANE..];
                    let m = s.len().min(LANE);
                    panel[p * taps + t][..m].copy_from_slice(&s[..m]);
                }
            }
            for (p, pan) in panel.chunks_exact(taps).enumerate() {
                acc.fill([[0.0; LANE]; KUMP]);
                for (i, blok) in pan.chunks(BLOK).enumerate() {
                    for (g, acc) in acc.iter_mut().enumerate() {
                        // SAFETY: F16 hanya dipilih selepas `separuh()` mengesahkan arahannya.
                        unsafe { T::darab(blok, &pw[g * taps + i * BLOK..][..blok.len()], acc) };
                    }
                }
                let end = n.min((p + 1) * LANE);
                for (o, row) in dst.iter_mut().enumerate() {
                    for (d, v) in row[p * LANE..end].iter_mut().zip(acc[o / KUMP][o % KUMP]) {
                        let v = v + b[o];
                        *d = if relu { v.max(0.0) } else { v };
                    }
                }
            }
        },
    );
    gd.kerja.extend(sedia.into_inner().unwrap_or_default());
    Tensor { ch: cout, side: n, d: out }
}

fn pool<T>(gd: &mut Gudang<T>, a: &Tensor) -> Tensor {
    let (n, m) = (a.side, a.side.div_ceil(2));
    let mut d = gd.ambil(a.ch * m * m);
    par::rows_on(par::berbaloi(a.ch * m * m * 4), &mut d, m, || (), |_, i, row| {
        let (c, y) = (i / m, i % m);
        let (r0, r1) = (&a.d[(c * n + 2 * y) * n..][..n], &a.d[(c * n + (2 * y + 1).min(n - 1)) * n..][..n]);
        for ((o, p), q) in row.iter_mut().zip(r0.as_chunks::<2>().0).zip(r1.as_chunks::<2>().0) {
            *o = p[0].max(p[1]).max(q[0].max(q[1]));
        }
        if n % 2 == 1 {
            row[m - 1] = r0[n - 1].max(r1[n - 1]);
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

fn resize<T>(gd: &mut Gudang<T>, a: &Tensor, m: usize) -> Tensor {
    let (n, t) = (a.side, taps(a.side, m));
    let mut d = gd.ambil(a.ch * m * m);
    if m == n {
        d.copy_from_slice(&a.d);
        return Tensor { ch: a.ch, side: m, d };
    }
    // setiap baris asal diregangkan sekali sahaja, kemudian dua baris jiran dicampur
    par::each_on(
        par::berbaloi(a.ch * m * m * 4),
        d.chunks_exact_mut(m * m).zip(a.d.chunks_exact(n * n)),
        || [(usize::MAX, vec![0f32; m]), (usize::MAX, vec![0f32; m])],
        |baris, (o, a)| {
            baris.iter_mut().for_each(|b| b.0 = usize::MAX);
            for (o, &(y0, y1, fy)) in o.chunks_exact_mut(m).zip(&t) {
                if baris[0].0 != y0 {
                    baris.swap(0, 1);
                }
                for (b, y) in baris.iter_mut().zip([y0, y1]) {
                    if b.0 != y {
                        let r = &a[y * n..][..n];
                        b.1.iter_mut().zip(&t).for_each(|(o, &(x0, x1, fx))| *o = r[x0] + (r[x1] - r[x0]) * fx);
                        b.0 = y;
                    }
                }
                let (u, v) = (&baris[0].1[..m], &baris[1].1[..m]);
                for ((o, u), v) in o.iter_mut().zip(u).zip(v) {
                    *o = u + (v - u) * fy;
                }
            }
        },
    );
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

/// Purata kotak jejari `r` (tepi dipotong) bagi N saluran serentak: baris dahulu, kemudian lajur.
fn kotak<const N: usize>(src: &[[f32; N]], w: usize, h: usize, r: usize) -> Vec<[f32; N]> {
    let n = |i: usize, len: usize| ((i + r).min(len - 1) - i.saturating_sub(r) + 1) as f32;
    let tambah = |a: &mut [f32; N], b: &[f32; N]| a.iter_mut().zip(b).for_each(|(a, b)| *a += b);
    let tolak = |a: &mut [f32; N], b: &[f32; N]| a.iter_mut().zip(b).for_each(|(a, b)| *a -= b);
    let mut mid = vec![[0f32; N]; w * h];
    par::rows(&mut mid, w, || (), |_, y, row| {
        let s = &src[y * w..][..w];
        let mut acc = [0f32; N];
        s[..r.min(w)].iter().for_each(|v| tambah(&mut acc, v));
        for (x, o) in row.iter_mut().enumerate() {
            if x + r < w {
                tambah(&mut acc, &s[x + r]);
            }
            if x > r {
                tolak(&mut acc, &s[x - r - 1]);
            }
            let k = n(x, w);
            *o = acc.map(|v| v / k);
        }
    });
    // lajur: satu jalur sempit setiap giliran, jadi jumlah berjalan semua lajurnya kekal dalam cache
    const JALUR: usize = 64;
    let mut out = vec![[0f32; N]; w * h];
    let mut jalur: Vec<Vec<&mut [[f32; N]]>> = (0..w.div_ceil(JALUR)).map(|_| Vec::with_capacity(h)).collect();
    for row in out.chunks_exact_mut(w) {
        row.chunks_mut(JALUR).enumerate().for_each(|(i, c)| jalur[i].push(c));
    }
    par::each(jalur.into_iter().enumerate(), || (), |_, (i, col)| {
        let baris = |y: usize| &mid[y * w + i * JALUR..][..JALUR.min(w - i * JALUR)];
        let mut acc = [[0f32; N]; JALUR];
        (0..r.min(h)).for_each(|y| acc.iter_mut().zip(baris(y)).for_each(|(a, b)| tambah(a, b)));
        for (y, o) in col.into_iter().enumerate() {
            if y + r < h {
                acc.iter_mut().zip(baris(y + r)).for_each(|(a, b)| tambah(a, b));
            }
            if y > r {
                acc.iter_mut().zip(baris(y - r - 1)).for_each(|(a, b)| tolak(a, b));
            }
            let k = n(y, h);
            o.iter_mut().zip(&acc).for_each(|(o, a)| *o = a.map(|v| v / k));
        }
    });
    out
}

pub(crate) fn boxed(src: &[f32], w: usize, h: usize, r: usize) -> Vec<f32> {
    kotak(src.as_chunks::<1>().0, w, h, r).into_iter().map(|[v]| v).collect()
}

/// Kemaskan tepi topeng mengikut warna gambar (penapis berpandu warna, He dkk.) dan jadikan bahagian dalam/luar pejal.
pub fn refine(px: &[u8], stride: usize, mask: &mut [u8], w: usize, h: usize, r: usize) -> bool {
    if r == 0 || w < 8 || h < 8 || mask.len() != w * h || stride < w * 4 || px.len() < stride * h {
        return false;
    }
    // (r, g, b, topeng) setiap piksel, kemudian purata kotak bagi nilai dan hasil darabnya, empat saluran serentak
    let mut i = vec![[0f32; 4]; w * h];
    let asal = &*mask;
    par::rows(&mut i, w, || (), |_, y, row| {
        for ((o, q), &m) in row.iter_mut().zip(px[y * stride..].chunks_exact(4)).zip(&asal[y * w..]) {
            *o = [q[0], q[1], q[2], m].map(|v| v as f32 / 255.0);
        }
    });
    let kali = |f: fn(&[f32; 4]) -> [f32; 4]| {
        let mut v = vec![[0f32; 4]; w * h];
        par::rows(&mut v, w, || (), |_, y, row| row.iter_mut().zip(&i[y * w..]).for_each(|(o, q)| *o = f(q)));
        kotak(&v, w, h, r)
    };
    let me = kotak(&i, w, h, r);
    let ip = kali(|q| [q[0] * q[3], q[1] * q[3], q[2] * q[3], q[2] * q[2]]);
    let ii = kali(|q| [q[0] * q[0], q[0] * q[1], q[0] * q[2], 0.0]);
    let ij = kali(|q| [q[1] * q[1], q[1] * q[2], 0.0, 0.0]);
    const E: f32 = 4e-4;
    let mut co = vec![[0f32; 4]; w * h];
    par::rows(&mut co, w, || (), |_, y, row| {
        for (x, o) in row.iter_mut().enumerate() {
            let n = y * w + x;
            let ([m0, m1, m2, mp], p, s, t) = (me[n], ip[n], ii[n], ij[n]);
            let m = [m0, m1, m2];
            let c = [p[0] - m[0] * mp, p[1] - m[1] * mp, p[2] - m[2] * mp];
            let (a, b, d) = (s[0] - m[0] * m[0] + E, s[1] - m[0] * m[1], s[2] - m[0] * m[2]);
            let (e, f, g) = (t[0] - m[1] * m[1] + E, t[1] - m[1] * m[2], p[3] - m[2] * m[2] + E);
            // songsang matriks simetri 3x3
            let (q0, q1, q2) = (e * g - f * f, d * f - b * g, b * f - d * e);
            let det = a * q0 + b * q1 + d * q2;
            let k = if det.abs() > 1e-12 { 1.0 / det } else { 0.0 };
            let v = [
                (q0 * c[0] + q1 * c[1] + q2 * c[2]) * k,
                (q1 * c[0] + (a * g - d * d) * c[1] + (b * d - a * f) * c[2]) * k,
                (q2 * c[0] + (b * d - a * f) * c[1] + (a * e - b * b) * c[2]) * k,
            ];
            *o = [v[0], v[1], v[2], mp - v[0] * m[0] - v[1] * m[1] - v[2] * m[2]];
        }
    });
    drop((me, ip, ii, ij));
    let co = kotak(&co, w, h, r);
    par::rows(mask, w, || (), |_, y, row| {
        for ((o, c), q) in row.iter_mut().zip(&co[y * w..]).zip(&i[y * w..]) {
            let v = c[0] * q[0] + c[1] * q[1] + c[2] * q[2] + c[3];
            // regangkan supaya dalam pejal dan luar kosong, tepi kekal lembut
            let v = ((v - 0.2) / 0.6).clamp(0.0, 1.0);
            *o = (v * v * (3.0 - 2.0 * v) * 255.0 + 0.5) as u8;
        }
    });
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
        for (side, cin, cout, k, dil) in [(10, 3, 6, 3, 1), (13, 5, 4, 3, 4), (5, 2, 9, 3, 8), (16, 6, 1, 1, 1), (3, 1, 1, 3, 2), (33, 9, 17, 3, 2), (40, 9, 30, 3, 1), (80, 70, 17, 3, 1), (320, 3, 86, 3, 1)] {
            let a = Tensor { ch: cin, side, d: noise(cin * side * side, 7) };
            let ch: Vec<&[f32]> = a.d.chunks_exact(side * side).collect();
            let (w, b) = (noise(cin * cout * k * k, 9), noise(cout, 11));
            let e = naive(&a, cout, k, dil, &w, &b);
            // penimbal kotor daripada lapisan lain tidak boleh mengubah hasil
            fn kira<T: Nombor>(ch: &[&[f32]], side: usize, cout: usize, k: usize, dil: usize, w: &[f32], b: &[f32]) -> Vec<f32> {
                let mut gd = Gudang::<T> { bebas: vec![vec![f32::NAN; cout * side * side]], kerja: vec![] };
                let r = conv(&mut gd, ch, side, cout, k, dil, true, w, b);
                gd.pulang(r.d);
                conv(&mut gd, ch, side, cout, k, dil, true, w, b).d
            }
            let semak = |r: Vec<f32>, had: f32, rms: f32| {
                let d: Vec<f32> = r.iter().zip(&e).map(|(p, q)| (p - q).abs()).collect();
                let (m, s) = (d.iter().fold(0f32, |a, &b| a.max(b)), (d.iter().map(|v| v * v).sum::<f32>() / d.len() as f32).sqrt());
                println!("{side} {cin} {cout} {k} {dil}: ralat terbesar {m:.4}, rms {s:.4}");
                assert!(r.len() == e.len() && m < had && s < rms, "{side} {cin} {cout} {k} {dil}: {m} {s}");
            };
            semak(kira::<f32>(&ch, side, cout, k, dil, &w, &b), 1e-3, 1e-4);
            // f16: jumlah separa di sini mencapai 8..16, jadi setiap langkah membundar sehingga 2^-8 dan 64 langkah satu blok
            // memberi sisihan kira-kira 0.02. Lajur atau pemberat yang tersilap memberi ralat beberapa unit.
            #[cfg(target_arch = "aarch64")]
            if separuh() {
                semak(kira::<F16>(&ch, side, cout, k, dil, &w, &b), 0.3, 0.05);
            }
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
