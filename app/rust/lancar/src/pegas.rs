//! Gerakan: pegas dan tatalan. Masa dalam saat, kedudukan dalam apa-apa unit.

#[derive(Clone, Copy, Debug)]
pub struct Pegas { pub x: f32, pub v: f32, pub ke: f32, w: f32, z: f32, had: f32 }

impl Pegas {
    /// `w`: kekakuan (rad/s), `z`: redaman (1 = tanpa lantunan), `had`: jarak yang dianggap sudah sampai.
    pub fn baharu(x: f32, w: f32, z: f32, had: f32) -> Self { Pegas { x, v: 0.0, ke: x, w, z, had } }
    pub fn pasang(&mut self, x: f32) { self.x = x; self.ke = x; self.v = 0.0; }
    pub fn diam(&self) -> bool { self.x == self.ke && self.v == 0.0 }
    /// Penyelesaian tepat pegas teredam, jadi bingkai yang tercicir tidak mengubah laluannya.
    pub fn langkah(&mut self, dt: f32) {
        if self.diam() || dt <= 0.0 { return; }
        let (d, a) = (self.x - self.ke, self.z * self.w);
        let e = (-a * dt).exp();
        if self.z < 1.0 {
            let b = self.w * (1.0 - self.z * self.z).sqrt();
            let (s, c) = (b * dt).sin_cos();
            let k = (self.v + a * d) / b;
            self.x = self.ke + e * (d * c + k * s);
            self.v = e * (self.v * c - (a * k + b * d) * s);
        } else {
            let k = self.v + a * d;
            self.x = self.ke + e * (d + k * dt);
            self.v = e * (self.v - a * k * dt);
        }
        if (self.x - self.ke).abs() < self.had && self.v.abs() < self.had * 20.0 { self.x = self.ke; self.v = 0.0; }
    }
}

/// Tatalan menegak dengan momentum dan hujung yang memantul.
#[derive(Clone, Copy, Debug, Default)]
pub struct Skrol { pub x: f32, pub v: f32, pub maks: f32, pub pegang: bool }

impl Skrol {
    pub fn kosong(&mut self) { *self = Skrol { maks: self.maks, ..Default::default() }; }
    pub fn tarik(&mut self, d: f32) {
        let luar = self.x < 0.0 || self.x > self.maks;
        self.x += if luar { d * 0.4 } else { d };
    }
    pub fn diam(&self) -> bool { !self.pegang && self.v == 0.0 && self.x >= 0.0 && self.x <= self.maks }
    pub fn langkah(&mut self, dt: f32) {
        if self.pegang || self.diam() { return; }
        let hujung = self.x.clamp(0.0, self.maks);
        if self.x != hujung {
            let mut p = Pegas { x: self.x, v: self.v, ke: hujung, w: 14.0, z: 1.0, had: 0.3 };
            p.langkah(dt);
            self.x = p.x; self.v = p.v;
        } else {
            const K: f32 = 2.1;
            let e = (-K * dt).exp();
            self.x += self.v * (1.0 - e) / K;
            self.v *= e;
            if self.v.abs() < 8.0 { self.v = 0.0; }
        }
    }
}

/// Halaju jari daripada sentuhan ~90 ms terakhir.
#[derive(Clone, Debug, Default)]
pub struct Laju { t: [f64; 8], x: [f32; 8], y: [f32; 8], n: usize }

impl Laju {
    pub fn kosong(&mut self) { self.n = 0; }
    pub fn tambah(&mut self, t: f64, x: f32, y: f32) { let i = self.n % 8; self.t[i] = t; self.x[i] = x; self.y[i] = y; self.n += 1; }
    pub fn kira(&self, kini: f64) -> (f32, f32) {
        if self.n < 2 { return (0.0, 0.0); }
        let akhir = (self.n - 1) % 8;
        if kini - self.t[akhir] > 0.08 { return (0.0, 0.0); }          // jari berhenti sebelum diangkat
        let mut awal = akhir;
        for k in 1..self.n.min(8) { let i = (self.n - 1 - k) % 8; if self.t[akhir] - self.t[i] > 0.09 { break; } awal = i; }
        let d = (self.t[akhir] - self.t[awal]) as f32;
        if d < 0.004 { return (0.0, 0.0); }
        ((self.x[akhir] - self.x[awal]) / d, (self.y[akhir] - self.y[awal]) / d)
    }
}
