//! Imbasan muka Assistant: bingkai Y kamera -> piksel tegak, dan ciri LBPH.
//! Setiap keputusan sama bit demi bit dengan FaceEngine.java, jadi templat berdaftar kekal sah.

pub const SIZE: usize = 64;
const GRID: usize = 8;
const BINS: usize = 59;
pub const FEAT: usize = GRID * GRID * BINS;

/// Bin LBP seragam (paling banyak dua peralihan bit); yang lain berkongsi bin terakhir.
const UNIFORM: [u8; 256] = {
    let mut t = [(BINS - 1) as u8; 256];
    let (mut i, mut idx) = (0usize, 0u8);
    while i < 256 {
        let v = i as u8;
        if (v ^ v.rotate_right(1)).count_ones() <= 2 {
            t[i] = idx;
            idx += 1;
        }
        i += 1;
    }
    t
};

fn argb(v: u8) -> i32 {
    (0xFF00_0000u32 | v as u32 * 0x01_0101) as i32
}

/// Salin satah Y (`stride` bait sebaris, `step` bait sepiksel) ke `out` sebagai ARGB kelabu,
/// diputar `rot` darjah ikut jam. Palsu jika saiz tidak sepadan.
pub fn upright(y: &[u8], stride: usize, step: usize, w: usize, h: usize, rot: i32, out: &mut [i32]) -> bool {
    let need = (h.saturating_sub(1)) * stride + w.saturating_sub(1) * step + 1;
    if w == 0 || h == 0 || step == 0 || out.len() != w * h || y.len() < need {
        return false;
    }
    match rot {
        90 | 270 => {
            // blok kecil: setiap lajur keluaran berada dalam cache semasa ditulis
            const B: usize = 16;
            for r0 in (0..h).step_by(B) {
                for c0 in (0..w).step_by(B) {
                    for r in r0..(r0 + B).min(h) {
                        let row = &y[r * stride..];
                        for c in c0..(c0 + B).min(w) {
                            let at = if rot == 90 { c * h + (h - 1 - r) } else { (w - 1 - c) * h + r };
                            out[at] = argb(row[c * step]);
                        }
                    }
                }
            }
        }
        _ => {
            for (r, o) in out.chunks_exact_mut(w).enumerate() {
                let row = &y[r * stride..];
                for (c, o) in o.iter_mut().enumerate() {
                    *o = argb(row[c * step]);
                }
            }
            if rot == 180 {
                out.reverse();
            }
        }
    }
    true
}

/// Sampel bilinear kawasan muka ke SIZE x SIZE, ratakan histogram, kemudian histogram LBP setiap sel.
pub fn features(px: &[i32], w: usize, h: usize, left: f32, top: f32, side: f32) -> Option<Vec<f32>> {
    if w == 0 || h == 0 || px.len() < w * h || !(left.is_finite() && top.is_finite() && side.is_finite()) {
        return None;
    }
    let mut p = sample(px, w as i32, h as i32, left, top, side);
    equalize(&mut p);
    Some(lbph(&p))
}

fn sample(px: &[i32], w: i32, h: i32, left: f32, top: f32, side: f32) -> [i32; SIZE * SIZE] {
    let mut out = [0; SIZE * SIZE];
    let step = side / SIZE as f32;
    let at = |x: i32, y: i32| (px[(y * w + x) as usize] & 255) as f32;
    for (y, row) in out.chunks_exact_mut(SIZE).enumerate() {
        let sy = top + (y as f32 + 0.5) * step;
        let (y0, fy) = ((sy as i32).clamp(0, h - 1), sy - (sy as i32) as f32);
        let y1 = (y0 + 1).min(h - 1);
        for (x, o) in row.iter_mut().enumerate() {
            let sx = left + (x as f32 + 0.5) * step;
            let (x0, fx) = ((sx as i32).clamp(0, w - 1), sx - (sx as i32) as f32);
            let x1 = (x0 + 1).min(w - 1);
            let v = at(x0, y0) * (1.0 - fx) * (1.0 - fy)
                + at(x1, y0) * fx * (1.0 - fy)
                + at(x0, y1) * (1.0 - fx) * fy
                + at(x1, y1) * fx * fy;
            *o = v as i32;
        }
    }
    out
}

fn equalize(p: &mut [i32]) {
    let mut cdf = [0i32; 256];
    for &v in p.iter() {
        cdf[v.clamp(0, 255) as usize] += 1;
    }
    let (mut acc, mut min) = (0, 0);
    for c in &mut cdf {
        acc += *c;
        *c = acc;
        if min == 0 {
            min = acc;
        }
    }
    let n = p.len() as i32;
    if n == min {
        p.iter_mut().for_each(|v| *v = (*v).clamp(0, 255));
        return;
    }
    p.iter_mut().for_each(|v| *v = (cdf[(*v).clamp(0, 255) as usize] - min) * 255 / (n - min));
}

fn lbph(p: &[i32; SIZE * SIZE]) -> Vec<f32> {
    const S: usize = SIZE;
    const CELL: usize = (S - 2) / GRID;
    let mut feat = vec![0f32; FEAT];
    for y in 1..S - 1 {
        for x in 1..S - 1 {
            let i = y * S + x;
            let c = p[i];
            let code = [i - S - 1, i - S, i - S + 1, i + 1, i + S + 1, i + S, i + S - 1, i - 1]
                .iter()
                .fold(0usize, |a, &n| a << 1 | (p[n] >= c) as usize);
            let (cx, cy) = (((x - 1) / CELL).min(GRID - 1), ((y - 1) / CELL).min(GRID - 1));
            feat[(cy * GRID + cx) * BINS + UNIFORM[code] as usize] += 1.0;
        }
    }
    for cell in feat.chunks_exact_mut(BINS) {
        let s: f32 = cell.iter().sum();
        if s > 0.0 {
            cell.iter_mut().for_each(|v| *v /= s);
        }
    }
    feat
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn putaran() {
        // 3x2, stride 4: 1 2 3 / 4 5 6
        let y = [1, 2, 3, 0, 4, 5, 6];
        let go = |rot| {
            let mut o = [0; 6];
            assert!(upright(&y, 4, 1, 3, 2, rot, &mut o));
            o.map(|v| v & 255)
        };
        assert_eq!(go(0), [1, 2, 3, 4, 5, 6]);
        assert_eq!(go(90), [4, 1, 5, 2, 6, 3]);
        assert_eq!(go(180), [6, 5, 4, 3, 2, 1]);
        assert_eq!(go(270), [3, 6, 2, 5, 1, 4]);
        assert!(!upright(&y[..6], 4, 1, 3, 2, 0, &mut [0; 6]));
    }
}
