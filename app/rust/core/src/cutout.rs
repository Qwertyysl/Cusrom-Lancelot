//! Potongan subjek yang bersih: kesan dua kali, buang warna latar dari tepi, isi latar di belakang subjek
//! dan peta kedalaman untuk kertas dinding 3D. Piksel sentiasa RGBA8 (bait R, G, B, A).
use crate::{par, subject};

/// Kotak [x0, y0, x1, y1) piksel topeng >= `min`; None jika kosong.
pub fn bounds(mask: &[u8], w: usize, min: u8) -> Option<[usize; 4]> {
    let mut b = [w, usize::MAX, 0, 0];
    for (y, row) in mask.chunks_exact(w).enumerate() {
        let Some(l) = row.iter().position(|&v| v >= min) else { continue };
        let r = row.iter().rposition(|&v| v >= min).unwrap_or(l);
        b = [b[0].min(l), b[1].min(y), b[2].max(r + 1), y + 1];
    }
    (b[3] > 0).then_some(b)
}

/// Topeng subjek pada saiz gambar. Laluan pertama mencari objek; laluan kedua melihat objek itu sahaja, jadi rangkaian
/// 320x320 mendapat lebih banyak piksel untuk tepi, telinga, jari dan tali.
pub fn find(net: &subject::Net, px: &[u8], w: usize, h: usize, stride: usize) -> Option<Vec<u8>> {
    let mut m = subject::detect(net, px, w, h, stride)?;
    if let Some([x0, y0, x1, y1]) = bounds(&m, w, 128) {
        let (mx, my) = ((x1 - x0) / 7 + 8, (y1 - y0) / 7 + 8);
        let (x0, y0, x1, y1) = (x0.saturating_sub(mx), y0.saturating_sub(my), (x1 + mx).min(w), (y1 + my).min(h));
        let (cw, ch) = (x1 - x0, y1 - y0);
        if cw * ch * 10 < w * h * 8 && cw >= 64 && ch >= 64 {
            if let Some(n) = subject::detect(net, &px[y0 * stride + x0 * 4..], cw, ch, stride) {
                // laluan kedua hanya diterima jika ia bersetuju tentang objek yang sama
                let (mut both, mut any) = (0u32, 0u32);
                for y in 0..ch {
                    for x in 0..cw {
                        let (a, b) = (m[(y0 + y) * w + x0 + x] > 127, n[y * cw + x] > 127);
                        both += u32::from(a && b);
                        any += u32::from(a || b);
                    }
                }
                if both * 10 > any * 6 {
                    m.fill(0);
                    for y in 0..ch {
                        m[(y0 + y) * w + x0..][..cw].copy_from_slice(&n[y * cw..][..cw]);
                    }
                }
            }
        }
    }
    // rangkaian memberi kelabu nipis pada benda di sebelah objek: tolak dahulu, penghalusan memulihkan tepi lembut
    m.iter_mut().for_each(|v| {
        let t = ((*v as f32 - 115.0) / 110.0).clamp(0.0, 1.0);
        *v = (t * t * (3.0 - 2.0 * t) * 255.0 + 0.5) as u8;
    });
    let r = (w.min(h) / 90).max(2);
    let core: Vec<f32> = m.iter().map(|&v| f32::from(v > 110)).collect();
    if !subject::refine(px, stride, &mut m, w, h, r) {
        return None;
    }
    // penghalusan mengikut warna boleh merebak ke benda sewarna di sebelah: hadkan pada sekitar objek yang dikesan
    let reach = subject::boxed(&core, w, h, r);
    m.iter_mut().zip(reach).for_each(|(v, k)| *v = (*v as f32 * (k * 5.0).min(1.0) + 0.5) as u8);
    islands(&mut m, w, h);
    Some(m)
}

/// Buang serpihan terpisah yang lebih kecil daripada 3% objek terbesar.
fn islands(m: &mut [u8], w: usize, h: usize) {
    const LOW: u8 = 24;
    let mut id = vec![0u32; w * h];
    let mut size = vec![0usize];
    let mut todo = vec![];
    for s in 0..w * h {
        if m[s] < LOW || id[s] != 0 {
            continue;
        }
        let n = size.len() as u32;
        size.push(0);
        id[s] = n;
        todo.push(s);
        while let Some(i) = todo.pop() {
            size[n as usize] += usize::from(m[i] > 127);
            let (x, y) = (i % w, i / w);
            let near = [(x > 0, i.wrapping_sub(1)), (x + 1 < w, i + 1), (y > 0, i.wrapping_sub(w)), (y + 1 < h, i + w)];
            for (ok, j) in near {
                if ok && id[j] == 0 && m[j] >= LOW {
                    id[j] = n;
                    todo.push(j);
                }
            }
        }
    }
    let top = size.iter().copied().max().unwrap_or(0);
    for (v, &n) in m.iter_mut().zip(&id) {
        if n != 0 && size[n as usize] * 33 < top {
            *v = 0;
        }
    }
}

/// Warna subjek yang bersih (R, G, B satah berasingan): pada tepi separa lut, warna latar diganti dengan warna subjek
/// terdekat yang pejal, jadi tiada bingkai putih atau gelap bila diletakkan di atas latar lain.
pub struct Tone {
    w: usize,
    h: usize,
    /// Purata pejal sekitar piksel; .3 = keyakinan 0..1.
    d: Vec<[f32; 4]>,
}

pub fn tone(px: &[u8], stride: usize, mask: &[u8], w: usize, h: usize) -> Option<Tone> {
    if w < 8 || h < 8 || mask.len() != w * h || stride < w * 4 || px.len() < stride * (h - 1) + w * 4 {
        return None;
    }
    let solid: Vec<f32> = mask.iter().map(|&a| ((a as f32 - 236.0) / 19.0).max(0.0)).collect();
    // dua jejari: dekat untuk tepi biasa, jauh untuk rambut yang tiada piksel pejal berhampiran
    let near = (w.min(h) / 200).max(2);
    let avg = |r: usize| {
        let s = subject::boxed(&solid, w, h, r);
        let c = [0, 1, 2].map(|c| {
            let v: Vec<f32> = (0..w * h).map(|i| px[i / w * stride + i % w * 4 + c] as f32 * solid[i]).collect();
            subject::boxed(&v, w, h, r)
        });
        (s, c)
    };
    let (a, b) = (avg(near), avg(near * 5));
    let d = (0..w * h).map(|i| {
        if b.0[i] <= 1e-4 {
            return [0.0; 4];
        }
        let k = (a.0[i] * 12.0).min(1.0);
        let c = [0, 1, 2].map(|c| {
            let far = b.1[c][i] / b.0[i];
            if a.0[i] > 1e-4 { a.1[c][i] / a.0[i] * k + far * (1.0 - k) } else { far }
        });
        [c[0], c[1], c[2], 1.0]
    });
    Some(Tone { w, h, d: d.collect() })
}

/// Potong `px` (saiz penuh) di tempatnya: alfa dari `mask` dan warna tepi dari `t`, kedua-duanya boleh lebih kecil
/// daripada gambar. Hasil RGBA pradarab. Memori tambahan tidak bergantung pada saiz gambar.
pub fn cut(px: &mut [u8], stride: usize, w: usize, h: usize, mask: &[u8], t: &Tone) -> bool {
    if w < 8 || h < 8 || stride < w * 4 || px.len() < stride * (h - 1) + w * 4 || mask.len() != t.w * t.h {
        return false;
    }
    let same = t.w == w && t.h == h;
    let axis = |i: usize, n: usize, m: usize| {
        let f = ((i as f32 + 0.5) * m as f32 / n as f32 - 0.5).clamp(0.0, m as f32 - 1.0);
        (f as usize, (f as usize + 1).min(m - 1), f.fract())
    };
    let xs: Vec<_> = (0..w).map(|x| axis(x, w, t.w)).collect();
    par::each(px.chunks_mut(stride).take(h).enumerate(), || (), |_, (y, row)| {
        let (y0, y1, fy) = axis(y, h, t.h);
        for (o, &(x0, x1, fx)) in row.chunks_exact_mut(4).zip(&xs) {
            let k = [(y0 * t.w + x0, (1.0 - fx) * (1.0 - fy)), (y0 * t.w + x1, fx * (1.0 - fy)), (y1 * t.w + x0, (1.0 - fx) * fy), (y1 * t.w + x1, fx * fy)];
            let a = if same { mask[k[0].0] as f32 } else { k.iter().map(|&(i, k)| mask[i] as f32 * k).sum::<f32>() };
            let al = a / 255.0;
            let mix = ((1.0 - al) * 4.0).min(1.0);
            let mut f = [0f32; 4];
            if mix > 0.0 && al > 0.0 {
                k.iter().for_each(|&(i, k)| (0..4).for_each(|c| f[c] += t.d[i][c] * k));
            }
            for c in 0..3 {
                let own = o[c] as f32;
                let v = if f[3] > 0.01 { own + (f[c] / f[3] - own) * mix } else { own };
                o[c] = (v * al + 0.5) as u8;
            }
            o[3] = (a + 0.5) as u8;
        }
    });
    true
}

/// Sambungan latar di atas foto: `pad` baris daripada latar tanpa subjek yang dicermin di sempadan dan makin kabur ke atas.
pub fn above(px: &[u8], stride: usize, mask: &[u8], w: usize, h: usize, out: &mut [u8], os: usize, pad: usize) -> bool {
    if pad == 0 || h < 8 || os < w * 4 || out.len() < os * pad {
        return false;
    }
    let mut back = vec![0u8; w * 4 * h];
    if !fill(px, stride, mask, w, h, &mut back, w * 4) {
        return false;
    }
    let band = h.min(w / 3 + 4);
    let mut soft: Vec<f32> = back[..band * w * 4].iter().map(|&v| v as f32).collect();
    let mut tmp = vec![0f32; soft.len()];
    for _ in 0..3 {
        let r = (w / 14).max(1) as isize;
        // purata bergerak mendatar kemudian menegak, tepi diulang
        for y in 0..band {
            blur(&soft[y * w * 4..], &mut tmp[y * w * 4..], w, 4, r);
        }
        for x in 0..w {
            blur(&tmp[x * 4..], &mut soft[x * 4..], band, w * 4, r);
        }
    }
    for y in 0..pad {
        let d = pad - 1 - y;
        let sy = d.min(band - 1);
        let t = (d as f32 / (w as f32 / 9.0)).min(1.0);
        let t = t * t * (3.0 - 2.0 * t);
        for i in 0..w * 4 {
            let (a, b) = (back[sy * w * 4 + i] as f32, soft[sy * w * 4 + i]);
            out[y * os + i] = if i % 4 == 3 { 255 } else { (a + (b - a) * t + 0.5) as u8 };
        }
    }
    true
}

/// Purata bergerak `n` piksel (4 saluran) pada langkah `step`.
fn blur(src: &[f32], out: &mut [f32], n: usize, step: usize, r: isize) {
    let at = |i: isize| i.clamp(0, n as isize - 1) as usize * step;
    let k = 1.0 / (2 * r + 1) as f32;
    for c in 0..4 {
        let mut sum: f32 = (-r..=r).map(|i| src[at(i) + c]).sum();
        for i in 0..n as isize {
            out[at(i) + c] = sum * k;
            sum += src[at(i + r + 1) + c] - src[at(i - r) + c];
        }
    }
}

/// Latar tanpa subjek: kawasan subjek (dan pinggirnya) diisi daripada persekitaran, kasar ke halus.
pub fn fill(px: &[u8], stride: usize, mask: &[u8], w: usize, h: usize, out: &mut [u8], os: usize) -> bool {
    if w < 8 || h < 8 || mask.len() != w * h || stride < w * 4 || px.len() < stride * h || os < w * 4 || out.len() < os * h {
        return false;
    }
    // topeng dikembangkan supaya bayang dan warna tepi subjek tidak meleleh ke latar
    let m: Vec<f32> = mask.iter().map(|&a| a as f32 / 255.0).collect();
    let wide = subject::boxed(&m, w, h, (w.min(h) / 80).max(2));
    struct Level {
        w: usize,
        h: usize,
        d: Vec<[f32; 4]>,
    }
    let mut lv = vec![Level {
        w,
        h,
        d: (0..w * h)
            .map(|i| {
                let k = 1.0 - (wide[i] * 40.0 - 0.4).clamp(0.0, 1.0);
                let p = &px[i / w * stride + i % w * 4..][..3];
                [p[0] as f32 * k, p[1] as f32 * k, p[2] as f32 * k, k]
            })
            .collect(),
    }];
    while let Some(l) = lv.last().filter(|l| l.w > 2 || l.h > 2) {
        let (nw, nh) = (l.w.div_ceil(2), l.h.div_ceil(2));
        let mut d = vec![[0f32; 4]; nw * nh];
        for y in 0..l.h {
            for x in 0..l.w {
                let o = &mut d[y / 2 * nw + x / 2];
                (0..4).for_each(|c| o[c] += l.d[y * l.w + x][c]);
            }
        }
        for o in &mut d {
            // berat tepu pada 1: satu piksel latar yang sah sudah cukup untuk blok itu
            if o[3] > 1.0 {
                let k = 1.0 / o[3];
                o.iter_mut().for_each(|v| *v *= k);
            }
        }
        lv.push(Level { w: nw, h: nh, d });
    }
    let mut up = lv.pop().unwrap_or(Level { w: 1, h: 1, d: vec![[0.0; 4]] });
    up.d.iter_mut().filter(|o| o[3] > 0.0).for_each(|o| (0..3).for_each(|c| o[c] /= o[3]));
    while let Some(mut l) = lv.pop() {
        let (uw, uh) = (up.w, up.h);
        let u = &up.d;
        par::rows(&mut l.d, l.w, || (), |_, y, row| {
            let fy = ((y as f32 + 0.5) / 2.0 - 0.5).clamp(0.0, uh as f32 - 1.0);
            let (y0, ty) = (fy as usize, fy.fract());
            let y1 = (y0 + 1).min(uh - 1);
            for (x, o) in row.iter_mut().enumerate() {
                let rest = 1.0 - o[3].min(1.0);
                if rest <= 0.0 {
                    continue;
                }
                let fx = ((x as f32 + 0.5) / 2.0 - 0.5).clamp(0.0, uw as f32 - 1.0);
                let (x0, tx) = (fx as usize, fx.fract());
                let x1 = (x0 + 1).min(uw - 1);
                for c in 0..3 {
                    let top = u[y0 * uw + x0][c] * (1.0 - tx) + u[y0 * uw + x1][c] * tx;
                    let bot = u[y1 * uw + x0][c] * (1.0 - tx) + u[y1 * uw + x1][c] * tx;
                    o[c] += (top * (1.0 - ty) + bot * ty) * rest;
                }
            }
        });
        up = l;
    }
    for (y, row) in out.chunks_mut(os).take(h).enumerate() {
        for (x, o) in row[..w * 4].chunks_exact_mut(4).enumerate() {
            let d = up.d[y * w + x];
            (0..3).for_each(|c| o[c] = (d[c] + 0.5).clamp(0.0, 255.0) as u8);
            o[3] = 255;
        }
    }
    true
}

/// Kedalaman subjek 0..255 pada saiz kecil `sw x sh`: tengah lebih dekat daripada tepi, jadi subjek nampak berisi
/// (bukan kadbod rata) bila digerakkan.
pub fn depth(mask: &[u8], w: usize, h: usize, sw: usize, sh: usize) -> Option<Vec<u8>> {
    if mask.len() != w * h || sw < 8 || sh < 8 || sw > w || sh > h {
        return None;
    }
    let mut m = vec![0f32; sw * sh];
    for (y, row) in m.chunks_exact_mut(sw).enumerate() {
        let (y0, y1) = (y * h / sh, ((y + 1) * h / sh).max(y * h / sh + 1));
        for (x, o) in row.iter_mut().enumerate() {
            let (x0, x1) = (x * w / sw, ((x + 1) * w / sw).max(x * w / sw + 1));
            let s: u32 = (y0..y1).map(|y| mask[y * w + x0..y * w + x1].iter().map(|&v| v as u32).sum::<u32>()).sum();
            *o = s as f32 / ((x1 - x0) * (y1 - y0)) as f32 / 255.0;
        }
    }
    let side = sw.min(sh);
    let mut d = vec![0f32; sw * sh];
    for (r, k) in [(side / 40, 0.25), (side / 16, 0.35), (side / 7, 0.4)] {
        let b = subject::boxed(&subject::boxed(&m, sw, sh, r.max(1)), sw, sh, r.max(1));
        // dalam subjek purata 0.5 (tepi) .. 1 (tengah) -> 0 .. 1
        for (o, v) in d.iter_mut().zip(b) {
            *o += ((v - 0.5) * 2.0).clamp(0.0, 1.0).sqrt() * k;
        }
    }
    // luar subjek mengikut nilai tepi terdekat supaya tepi tidak terkoyak
    let d = subject::boxed(&d, sw, sh, (side / 60).max(1));
    Some(d.iter().map(|v| (v * 255.0 + 0.5) as u8).collect())
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Cakera merah (tepi lembut 6 px) atas latar biru.
    fn scene(w: usize, h: usize) -> (Vec<u8>, Vec<u8>) {
        let (mut px, mut m) = (vec![], vec![]);
        for i in 0..w * h {
            let d = ((i % w) as f32 - w as f32 / 2.0).hypot((i / w) as f32 - h as f32 / 2.0);
            let a = ((w as f32 / 4.0 + 3.0 - d) / 6.0).clamp(0.0, 1.0);
            let c = |f: f32, b: f32| (f * a + b * (1.0 - a) + 0.5) as u8;
            px.extend([c(220.0, 20.0), c(40.0, 60.0), c(30.0, 200.0), 255]);
            m.push((a * 255.0 + 0.5) as u8);
        }
        (px, m)
    }

    #[test]
    fn tepi_tanpa_warna_latar() {
        let (w, h) = (240, 200);
        let (px, m) = scene(w, h);
        let mut o = px.clone();
        let t = tone(&px, w * 4, &m, w, h).unwrap();
        assert!(cut(&mut o, w * 4, w, h, &m, &t));
        for (p, &a) in o.chunks_exact(4).zip(&m) {
            assert_eq!(p[3], a);
            if a > 40 {
                // warna sebenar = pradarab / alfa: mesti merah subjek, bukan campuran biru
                let k = 255.0 / a as f32;
                assert!((p[0] as f32 * k - 220.0).abs() < 22.0 && p[2] as f32 * k < 62.0, "{p:?}");
            }
        }
    }

    #[test]
    fn topeng_kecil_pada_gambar_penuh() {
        let ((w, h), (px, _)) = ((480, 400), scene(480, 400));
        let (sp, sm) = scene(240, 200);
        let t = tone(&sp, 240 * 4, &sm, 240, 200).unwrap();
        let mut o = px.clone();
        assert!(cut(&mut o, w * 4, w, h, &sm, &t));
        assert_eq!(o[(200 * w + 240) * 4..][..4], [220, 40, 30, 255]);
        assert_eq!(o[..4], [0, 0, 0, 0]);
        assert!(!cut(&mut o, w * 4, w, h, &sm[1..], &t));
    }

    #[test]
    fn latar_diisi_tanpa_subjek() {
        let (w, h) = (240, 200);
        let (px, m) = scene(w, h);
        let mut o = vec![0u8; w * h * 4];
        assert!(fill(&px, w * 4, &m, w, h, &mut o, w * 4));
        assert!(o.chunks_exact(4).all(|p| p[0].abs_diff(20) < 4 && p[1].abs_diff(60) < 4 && p[2].abs_diff(200) < 4));
        // seluruh gambar subjek: tiada panik, tiada pembahagian sifar
        assert!(fill(&px, w * 4, &vec![255; w * h], w, h, &mut o, w * 4));
    }

    #[test]
    fn kedalaman_berisi() {
        let (w, h) = (240, 200);
        let d = depth(&scene(w, h).1, w, h, 60, 50).unwrap();
        assert!(d[25 * 60 + 30] > 200 && d[0] < 5);
        assert!(d[25 * 60 + 30] > d[25 * 60 + 18] && d[25 * 60 + 18] > d[25 * 60 + 8]);
    }

    #[test]
    fn serpihan_dibuang() {
        let (w, h) = (100, 60);
        let mut m = vec![0u8; w * h];
        (0..40).for_each(|y| m[y * w + 5..y * w + 60].fill(255));
        m[50 * w + 80] = 255;
        islands(&mut m, w, h);
        assert!(m[50 * w + 80] == 0 && m[20 * w + 30] == 255);
    }

    #[test]
    fn kotak() {
        let mut m = vec![0u8; 50];
        assert_eq!(bounds(&m, 10, 1), None);
        m[12] = 9;
        m[37] = 9;
        assert_eq!(bounds(&m, 10, 5), Some([2, 1, 8, 4]));
    }

    #[test]
    fn sambungan_atas_bersambung_tanpa_subjek() {
        let (w, h, pad) = (96usize, 128usize, 60usize);
        let (mut px, mut m) = (vec![255u8; w * h * 4], vec![0u8; w * h]);
        for y in 0..h {
            for x in 0..w {
                let on = y > 6 && (40..56).contains(&x);
                let v = if on { [255, 0, 0] } else { [60 + x as u8, 120, 200 - y as u8 / 2] };
                px[(y * w + x) * 4..][..3].copy_from_slice(&v);
                m[y * w + x] = if on { 255 } else { 0 };
            }
        }
        let mut out = vec![0u8; w * pad * 4];
        assert!(above(&px, w * 4, &m, w, h, &mut out, w * 4, pad));
        for x in 0..w {
            let (a, b) = (&out[((pad - 1) * w + x) * 4..][..3], &px[x * 4..][..3]);
            assert!(a.iter().zip(b).all(|(p, q)| p.abs_diff(*q) < 14), "{x}: {a:?} {b:?}");
        }
        assert!(out.chunks(4).all(|p| p[1] > 90 && p[3] == 255)); // merah subjek tidak naik ke latar
        assert!(!above(&px, w * 4, &m, w, h, &mut out, w * 4, pad + 1));
    }
}
