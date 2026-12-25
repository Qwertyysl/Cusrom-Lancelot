//! Zip (APK/JAR) dalam memori: baca entri, ganti data 'stored' di tempat, atau tulis semula sejajar.
use crate::{batal, Res};
use std::io::{Read, Write};

pub struct Entry {
    pub name: String,
    method: u16,
    flags: u16,
    time: [u8; 4],
    crc: u32,
    packed: usize,
    size: usize,
    system: u8,
    attr: u32,
    /// Offset rekod central directory dan local header.
    central: usize,
    local: usize,
}

pub struct Zip {
    pub buf: Vec<u8>,
    pub entries: Vec<Entry>,
}

const STORED: u16 = 0;
const DEFLATED: u16 = 8;

fn u16_at(b: &[u8], o: usize) -> u16 {
    u16::from_le_bytes([b[o], b[o + 1]])
}

fn u32_at(b: &[u8], o: usize) -> u32 {
    u32::from_le_bytes([b[o], b[o + 1], b[o + 2], b[o + 3]])
}

impl Entry {
    pub fn is_dex(&self) -> bool {
        self.name.starts_with("classes") && self.name.ends_with(".dex")
    }
}

impl Zip {
    pub fn open(path: &str) -> Res<Self> {
        Self::parse(std::fs::read(path).map_err(|e| format!("{path}: {e}"))?)
    }

    pub fn parse(buf: Vec<u8>) -> Res<Self> {
        let Some(eocd) = buf.windows(4).rposition(|w| w == b"PK\x05\x06").filter(|e| e + 22 <= buf.len()) else {
            return batal("EOCD zip tiada");
        };
        let mut entries = Vec::new();
        let mut p = u32_at(&buf, eocd + 16) as usize;
        for _ in 0..u16_at(&buf, eocd + 10) {
            if p + 46 > eocd || &buf[p..p + 4] != b"PK\x01\x02" {
                return batal("central directory rosak");
            }
            let len = |o| usize::from(u16_at(&buf, p + o));
            let end = p + 46 + len(28) + len(30) + len(32);
            if end > eocd {
                return batal("central directory rosak");
            }
            entries.push(Entry {
                name: String::from_utf8(buf[p + 46..p + 46 + len(28)].to_vec())?,
                method: u16_at(&buf, p + 10),
                flags: u16_at(&buf, p + 8),
                time: [buf[p + 12], buf[p + 13], buf[p + 14], buf[p + 15]],
                crc: u32_at(&buf, p + 16),
                packed: u32_at(&buf, p + 20) as usize,
                size: u32_at(&buf, p + 24) as usize,
                system: buf[p + 5],
                attr: u32_at(&buf, p + 38),
                central: p,
                local: u32_at(&buf, p + 42) as usize,
            });
            p = end;
        }
        Ok(Zip { buf, entries })
    }

    fn start(&self, e: &Entry) -> usize {
        e.local + 30 + usize::from(u16_at(&self.buf, e.local + 26)) + usize::from(u16_at(&self.buf, e.local + 28))
    }

    /// Data mampat entri seperti dalam fail.
    fn raw(&self, e: &Entry) -> Res<&[u8]> {
        if self.buf.get(e.local..e.local + 30).is_none_or(|h| !h.starts_with(b"PK\x03\x04")) {
            return batal(format!("{}: local header rosak", e.name));
        }
        let s = self.start(e);
        match self.buf.get(s..s + e.packed) {
            Some(d) => Ok(d),
            None => batal(format!("{}: terpotong", e.name)),
        }
    }

    /// Kandungan entri; CRC disemak.
    pub fn read(&self, e: &Entry) -> Res<Vec<u8>> {
        let raw = self.raw(e)?;
        let data = match e.method {
            STORED => raw.to_vec(),
            DEFLATED => {
                let mut v = Vec::with_capacity(e.size);
                flate2::read::DeflateDecoder::new(raw).read_to_end(&mut v)?;
                v
            }
            m => return batal(format!("{}: kaedah mampatan {m} tidak disokong", e.name)),
        };
        if data.len() != e.size || crc32fast::hash(&data) != e.crc {
            return batal(format!("{}: CRC zip gagal", e.name));
        }
        Ok(data)
    }

    pub fn find(&self, name: &str) -> Res<Vec<u8>> {
        match self.entries.iter().find(|e| e.name == name) {
            Some(e) => self.read(e),
            None => batal(format!("{name} tiada dalam zip")),
        }
    }

    /// Ganti data entri 'stored' TANPA mengubah susun atur zip: blok tandatangan APK (v2/v3) kekal
    /// di tempatnya. App sistem di partition baca-sahaja tidak disemak kandungannya, cuma sijil dibaca.
    pub fn replace(&mut self, i: usize, data: &[u8]) -> Res {
        let e = &self.entries[i];
        if e.method != STORED {
            return batal(format!("{} dimampat, tak boleh patch di tempat", e.name));
        }
        if data.len() != e.size {
            return batal(format!("{}: saiz berubah", e.name));
        }
        let (start, crc) = (self.start(e), crc32fast::hash(data));
        let (local, central, mut desc) = (e.local, e.central, start + e.size);
        self.buf[start..start + data.len()].copy_from_slice(data);
        let mut at = vec![local + 14, central + 16];
        if e.flags & 8 != 0 {
            // data descriptor selepas data
            if self.buf[desc..].starts_with(b"PK\x07\x08") {
                desc += 4;
            }
            at.push(desc);
        }
        for o in at {
            self.buf[o..o + 4].copy_from_slice(&crc.to_le_bytes());
        }
        self.entries[i].crc = crc;
        Ok(())
    }

    /// Baca semula hasil dari bait mentah; CRC setiap entri disemak.
    pub fn recheck(&self) -> Res<Zip> {
        let z = Zip::parse(self.buf.clone())?;
        for e in &z.entries {
            z.read(e)?;
        }
        Ok(z)
    }

    /// Tulis semula zip dengan entri `i` diganti; entri 'stored' kekal 'stored', data sejajar 4 bait.
    pub fn rewrite(&self, i: usize, data: &[u8]) -> Res<Vec<u8>> {
        let (mut out, mut central) = (Vec::with_capacity(self.buf.len()), Vec::new());
        for (j, e) in self.entries.iter().enumerate() {
            let packed;
            let (body, crc, size) = if i != j {
                self.read(e)?; // CRC
                (self.raw(e)?, e.crc, e.size)
            } else if e.method == STORED {
                (data, crc32fast::hash(data), data.len())
            } else {
                let mut z = flate2::write::DeflateEncoder::new(Vec::new(), flate2::Compression::default());
                z.write_all(data)?;
                packed = z.finish()?;
                (&packed[..], crc32fast::hash(data), data.len())
            };
            let local = out.len() as u32;
            let pad = if e.method == STORED { (out.len() + 30 + e.name.len()).wrapping_neg() % 4 } else { 0 };
            // medan yang sama dalam local header dan central directory
            let mut h = vec![20, 0];
            h.extend((e.flags & 0x800).to_le_bytes());
            h.extend(e.method.to_le_bytes());
            h.extend(e.time);
            for v in [crc, body.len() as u32, size as u32] {
                h.extend(v.to_le_bytes());
            }
            h.extend((e.name.len() as u16).to_le_bytes());
            h.extend((pad as u16).to_le_bytes());

            out.extend(b"PK\x03\x04");
            out.extend(&h);
            out.extend(e.name.as_bytes());
            out.resize(out.len() + pad, 0);
            out.extend(body);

            central.extend(b"PK\x01\x02");
            central.extend([20, e.system]);
            central.extend(&h);
            central.extend([0; 6]); // komen, cakera, atribut dalaman
            central.extend(if e.attr == 0 { 0o600 << 16 } else { e.attr }.to_le_bytes());
            central.extend(local.to_le_bytes());
            central.extend(e.name.as_bytes());
            central.resize(central.len() + pad, 0);
        }
        let (at, n) = (out.len() as u32, self.entries.len() as u16);
        out.extend(&central);
        out.extend(b"PK\x05\x06\0\0\0\0");
        out.extend([n.to_le_bytes(), n.to_le_bytes()].concat());
        out.extend((central.len() as u32).to_le_bytes());
        out.extend(at.to_le_bytes());
        out.extend([0, 0]);
        // sahkan dari bait mentah: zip sah, CRC betul, sejajar
        let z = Zip::parse(out)?;
        for e in &z.entries {
            z.read(e)?;
            if e.method == STORED && z.start(e) % 4 != 0 {
                return batal(format!("penjajaran gagal: {}", e.name));
            }
        }
        Ok(z.buf)
    }
}
