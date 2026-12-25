//! Pembaca dex minimum: rentetan, kaedah, kod, dan dekoder lebar arahan penuh (tiada imbasan bait buta).
//! Dex yang rosak hingga offset terkeluar menyebabkan panic: kod keluar bukan 0 dan tiada fail ditulis.
use crate::{batal, Res};
use sha1::{Digest, Sha1};

pub struct Dex {
    pub b: Vec<u8>,
    strings: usize,
    types: usize,
    protos: usize,
    pub field_n: usize,
    fields: usize,
    method_n: usize,
    methods: usize,
    pub class_n: usize,
    classes: usize,
}

pub struct Code {
    pub regs: usize,
    pub params: usize,
    /// Offset bait arahan pertama dalam dex.
    pub start: usize,
    pub ins: Vec<u16>,
}

impl Code {
    /// Kedudukan setiap arahan (unit 16-bit).
    pub fn pcs(&self) -> Vec<usize> {
        let (mut out, mut pc) = (Vec::new(), 0);
        while pc < self.ins.len() {
            out.push(pc);
            pc += width(&self.ins, pc);
        }
        out
    }

    pub fn op(&self, pc: usize) -> u8 {
        self.ins[pc] as u8
    }

    /// Nilai 32-bit bertanda bermula pada unit `pc`.
    pub fn i32_at(&self, pc: usize) -> i32 {
        (u32::from(self.ins[pc]) | u32::from(self.ins[pc + 1]) << 16) as i32
    }
}

/// Lebar arahan (unit 16-bit) pada `pc`.
fn width(ins: &[u16], pc: usize) -> usize {
    let at = |i: usize| usize::from(ins[pc + i]);
    match ins[pc] {
        0x0100 => return 4 + at(1) * 2,
        0x0200 => return 2 + at(1) * 4,
        0x0300 => return 4 + ((at(2) | at(3) << 16) * at(1)).div_ceil(2),
        _ => {}
    }
    match ins[pc] as u8 {
        0x18 => 5,
        0xfa | 0xfb => 4,
        0x03 | 0x06 | 0x09 | 0x14 | 0x17 | 0x1b | 0x24..=0x26 | 0x2a..=0x2c | 0x6e..=0x72 | 0x74..=0x78 | 0xfc
        | 0xfd => 3,
        0x02 | 0x05 | 0x08 | 0x13 | 0x15 | 0x16 | 0x19 | 0x1a | 0x1c | 0x1f | 0x20 | 0x22 | 0x23 | 0x29
        | 0x2d..=0x3d | 0x44..=0x6d | 0x90..=0xaf | 0xd0..=0xe2 | 0xfe | 0xff => 2,
        _ => 1,
    }
}

impl Dex {
    pub fn new(b: Vec<u8>) -> Res<Self> {
        if b.len() < 112 || !b.starts_with(b"dex\n") {
            return batal("bukan dex");
        }
        let h = |o: usize| u32::from_le_bytes([b[o], b[o + 1], b[o + 2], b[o + 3]]) as usize;
        match &b[4..8] {
            b"035\0" | b"037\0" | b"038\0" | b"039\0" | b"040\0" => {}
            // format 'container' (D8 untuk min-api 36+): selamat HANYA jika satu bahagian sahaja
            // (container_size = saiz fail, header_offset 0) -> checksum/SHA-1 sama seperti v040
            b"041\0" if h(36) >= 0x78 && h(112) == b.len() && h(116) == 0 => {}
            v => return batal(format!("versi dex tidak disokong: {:?}", String::from_utf8_lossy(v))),
        }
        Ok(Dex {
            strings: h(60),
            types: h(68),
            protos: h(76),
            field_n: h(80),
            fields: h(84),
            method_n: h(88),
            methods: h(92),
            class_n: h(96),
            classes: h(100),
            b,
        })
    }

    pub fn u16_at(&self, o: usize) -> u16 {
        u16::from_le_bytes([self.b[o], self.b[o + 1]])
    }

    fn u32_at(&self, o: usize) -> usize {
        u32::from_le_bytes([self.b[o], self.b[o + 1], self.b[o + 2], self.b[o + 3]]) as usize
    }

    pub fn put16(&mut self, o: usize, v: u16) {
        self.b[o..o + 2].copy_from_slice(&v.to_le_bytes());
    }

    fn uleb(&self, o: &mut usize) -> usize {
        let (mut r, mut shift) = (0, 0);
        loop {
            let x = self.b[*o];
            *o += 1;
            r |= usize::from(x & 0x7f) << shift;
            if x < 0x80 {
                return r;
            }
            shift += 7;
        }
    }

    fn string(&self, i: usize) -> &[u8] {
        let mut o = self.u32_at(self.strings + 4 * i);
        self.uleb(&mut o);
        self.b[o..].split(|&c| c == 0).next().unwrap_or_default()
    }

    fn type_name(&self, i: usize) -> &[u8] {
        self.string(self.u32_at(self.types + 4 * i))
    }

    pub fn class_name(&self, c: usize) -> &[u8] {
        self.type_name(self.u32_at(self.classes + 32 * c))
    }

    pub fn method_name(&self, i: usize) -> &[u8] {
        if i < self.method_n { self.string(self.u32_at(self.methods + 8 * i + 4)) } else { b"" }
    }

    /// (kelas, jenis parameter) kaedah.
    pub fn signature(&self, i: usize) -> (&[u8], Vec<&[u8]>) {
        let m = self.methods + 8 * i;
        let par = self.u32_at(self.protos + 12 * usize::from(self.u16_at(m + 2)) + 8);
        let n = if par == 0 { 0 } else { self.u32_at(par) };
        let ps = (0..n).map(|k| self.type_name(self.u16_at(par + 4 + 2 * k).into())).collect();
        (self.type_name(self.u16_at(m).into()), ps)
    }

    /// (kelas, nama) medan.
    pub fn field(&self, i: usize) -> (&[u8], &[u8]) {
        let f = self.fields + 8 * i;
        (self.type_name(self.u16_at(f).into()), self.string(self.u32_at(f + 4)))
    }

    /// [(indeks kaedah, offset kod)] untuk kaedah berkod dalam kelas ke-`c`.
    pub fn class_code(&self, c: usize) -> Vec<(usize, usize)> {
        let mut o = self.u32_at(self.classes + 32 * c + 24);
        let mut out = Vec::new();
        if o == 0 {
            return out;
        }
        let o = &mut o;
        let [sf, inf, dm, vm] = [0; 4].map(|_| self.uleb(o));
        for _ in 0..2 * (sf + inf) {
            self.uleb(o);
        }
        for count in [dm, vm] {
            let mut idx = 0;
            for _ in 0..count {
                idx += self.uleb(o);
                self.uleb(o);
                let code = self.uleb(o);
                if code != 0 {
                    out.push((idx, code));
                }
            }
        }
        out
    }

    pub fn find_class(&self, name: &str) -> Option<usize> {
        (0..self.class_n).find(|&c| self.class_name(c) == name.as_bytes())
    }

    pub fn code(&self, off: usize) -> Code {
        let (n, start) = (self.u32_at(off + 12), off + 16);
        Code {
            regs: self.u16_at(off).into(),
            params: self.u16_at(off + 2).into(),
            start,
            ins: self.b[start..start + 2 * n].chunks(2).map(|c| u16::from_le_bytes([c[0], c[1]])).collect(),
        }
    }

    fn sums(&self) -> ([u8; 20], [u8; 4]) {
        let sha: [u8; 20] = Sha1::digest(&self.b[32..]).into();
        let mut a = adler2::Adler32::new();
        a.write_slice(&sha);
        a.write_slice(&self.b[32..]);
        (sha, a.checksum().to_le_bytes())
    }

    pub fn fix_checksums(&mut self) {
        let (sha, adler) = self.sums();
        self.b[12..32].copy_from_slice(&sha);
        self.b[8..12].copy_from_slice(&adler);
    }

    pub fn checksums_ok(&self) -> bool {
        let (sha, adler) = self.sums();
        self.b[12..32] == sha && self.b[8..12] == adler
    }
}
