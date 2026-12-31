//! Tulis zip dengan beberapa teras. Setiap fail dipotong kepada blok 1 MB yang dimampatkan berasingan dan disambung
//! dengan sync flush (cara pigz): hasilnya aliran deflate biasa yang boleh dibuka oleh mana-mana app zip.
use crate::enjin::{Gagal, Kerja, Res};
use flate2::{Compress, Compression, Crc, FlushCompress};
use std::collections::VecDeque;
use std::fs::File;
use std::io::{self, BufWriter, Read, Seek, SeekFrom, Write};
use std::os::unix::fs::FileExt;
use std::sync::mpsc::{sync_channel, Receiver};
use std::sync::Mutex;

pub const BLOK: usize = 1 << 20;
/// Aras 5: kira-kira dua kali laju aras 6 dengan fail teks 5% lebih besar.
const ARAS: u32 = 5;
const HAD32: u64 = 0xFFFF_FFFF;
/// Fail yang mungkin melepasi 4 GB mendapat medan zip64 dari awal.
const BESAR: u64 = 0xF000_0000;

pub struct Masuk { pub nama: String, pub saiz: u64, pub mod_: u32, pub masa: (u16, u16), pub padat: bool }

struct Pusat { m: Masuk, kaedah: u16, crc: u32, padat: u64, asal: u64, di: u64 }
struct Siap { data: Vec<u8>, crc: Crc }
enum Item { Mula(Masuk, u16), Blok(Receiver<io::Result<Siap>>, bool), Tamat }

fn mampat(d: &[u8], akhir: bool) -> io::Result<Vec<u8>> {
    let mut c = Compress::new(Compression::new(ARAS), false);
    let mut o = Vec::with_capacity(d.len() / 2 + 1024);
    let f = if akhir { FlushCompress::Finish } else { FlushCompress::Sync };
    loop {
        let r = c.compress_vec(&d[c.total_in() as usize..], &mut o, f).map_err(io::Error::other)?;
        // siap hanya bila masih ada ruang keluaran: jika penuh, mungkin ada baki dalam pemampat
        let habis = if akhir { r == flate2::Status::StreamEnd } else { c.total_in() as usize == d.len() && o.len() < o.capacity() };
        if habis { return Ok(o); }
        o.reserve(d.len() / 4 + 1024);
    }
}

/// Cuba sedikit dari tengah blok pertama: kandungan yang sudah mampat disimpan terus.
fn berbaloi(d: &[u8]) -> bool {
    if d.len() < 64 << 10 { return true; }
    let s = &d[d.len() / 2 - (16 << 10)..][..32 << 10];
    let mut c = Compress::new(Compression::fast(), false);
    let mut o = Vec::with_capacity(48 << 10);
    c.compress_vec(s, &mut o, FlushCompress::Finish).is_err() || o.len() * 100 < s.len() * 97
}

fn penuh(a: &File, p: &mut Vec<u8>) -> io::Result<()> {
    p.clear();
    Read::take(a, BLOK as u64).read_to_end(p).map(|_| ())
}

struct Penulis<'a> { f: &'a File, w: BufWriter<&'a File>, di: u64, siap: Vec<Pusat>, tampal: Vec<(u64, u32, u64, u64, bool)> }

impl<'a> Penulis<'a> {
    fn tulis(&mut self, b: &[u8]) -> io::Result<()> { self.di += b.len() as u64; self.w.write_all(b) }
    fn kepala(&mut self, p: &Pusat) -> io::Result<()> {
        let z = p.m.saiz >= BESAR;
        let mut b = Vec::with_capacity(50 + p.m.nama.len());
        b.extend(0x0403_4b50u32.to_le_bytes());
        for v in [if z { 45 } else { 20 }, 0x800, p.kaedah, p.m.masa.0, p.m.masa.1] { b.extend(v.to_le_bytes()); }
        b.extend(p.crc.to_le_bytes());
        for v in [p.padat, p.asal] { b.extend((if z { HAD32 } else { v } as u32).to_le_bytes()); }
        b.extend((p.m.nama.len() as u16).to_le_bytes());
        b.extend((if z { 20u16 } else { 0 }).to_le_bytes());
        b.extend(p.m.nama.as_bytes());
        if z { b.extend([1, 0, 16, 0]); b.extend(p.asal.to_le_bytes()); b.extend(p.padat.to_le_bytes()); }
        self.tulis(&b)
    }
    fn tutup(&mut self, p: Pusat, tampal: bool) -> Res<()> {
        let z = p.m.saiz >= BESAR;
        if !z && (p.asal >= HAD32 || p.padat >= HAD32) { return Err(Gagal::Lain(format!("{}: fail berubah semasa dimampatkan", p.m.nama))); }
        if tampal { self.tampal.push((p.di, p.crc, p.padat, p.asal, z)); }
        self.siap.push(p);
        Ok(())
    }
    fn tamat(mut self) -> io::Result<()> {
        let mula = self.di;
        for p in std::mem::take(&mut self.siap) {
            let mut x = vec![];
            for v in [p.asal, p.padat, p.di] { if v >= HAD32 { x.extend(v.to_le_bytes()); } }
            let h = |v: u64| (v.min(HAD32) as u32).to_le_bytes();
            let mut b = Vec::with_capacity(80 + p.m.nama.len());
            b.extend(0x0201_4b50u32.to_le_bytes());
            let versi = if x.is_empty() { 20u16 } else { 45 };
            for v in [3 << 8 | versi, versi, 0x800, p.kaedah, p.m.masa.0, p.m.masa.1] { b.extend(v.to_le_bytes()); }
            b.extend(p.crc.to_le_bytes());
            b.extend(h(p.padat));
            b.extend(h(p.asal));
            for v in [p.m.nama.len() as u16, if x.is_empty() { 0 } else { x.len() as u16 + 4 }, 0, 0, 0] { b.extend(v.to_le_bytes()); }
            b.extend((p.m.mod_ << 16 | if p.m.nama.ends_with('/') { 0x10 } else { 0 }).to_le_bytes());
            b.extend(h(p.di));
            b.extend(p.m.nama.as_bytes());
            if !x.is_empty() { b.extend([1, 0]); b.extend((x.len() as u16).to_le_bytes()); b.extend(x); }
            self.tulis(&b)?;
            self.siap.push(Pusat { m: Masuk { nama: String::new(), ..p.m }, ..p });
        }
        let (n, saiz) = (self.siap.len() as u64, self.di - mula);
        let mut b = vec![];
        if n >= 0xFFFF || mula >= HAD32 || saiz >= HAD32 {
            b.extend(0x0606_4b50u32.to_le_bytes());
            b.extend(44u64.to_le_bytes());
            b.extend([45, 3, 45, 0, 0, 0, 0, 0, 0, 0, 0, 0]);
            for v in [n, n, saiz, mula] { b.extend(v.to_le_bytes()); }
            b.extend(0x0706_4b50u32.to_le_bytes());
            b.extend(0u32.to_le_bytes());
            b.extend(self.di.to_le_bytes());
            b.extend(1u32.to_le_bytes());
        }
        b.extend(0x0605_4b50u32.to_le_bytes());
        b.extend([0; 4]);
        for _ in 0..2 { b.extend((n.min(0xFFFF) as u16).to_le_bytes()); }
        for v in [saiz, mula] { b.extend((v.min(HAD32) as u32).to_le_bytes()); }
        b.extend([0; 2]);
        self.tulis(&b)?;
        self.w.flush()?;
        // fail lebih daripada satu blok: saiz dan CRC hanya diketahui selepas kepalanya ditulis
        for (di, crc, padat, asal, z) in &self.tampal {
            let mut b = crc.to_le_bytes().to_vec();
            for v in [padat, asal] { b.extend((if *z { HAD32 } else { *v } as u32).to_le_bytes()); }
            self.f.write_all_at(&b, di + 14)?;
            if *z {
                let mut n = [0; 2];
                self.f.read_exact_at(&mut n, di + 26)?;
                self.f.write_all_at(&[asal.to_le_bytes(), padat.to_le_bytes()].concat(), di + 34 + u16::from_le_bytes(n) as u64)?;
            }
        }
        Ok(())
    }
}

/// Tulis `masuk` mulai kedudukan `di` dalam `f`. `buka(i)`: fail sumber, None = folder atau tidak dapat dibaca (dilangkau).
pub fn tulis(k: &Kerja, f: &File, di: u64, masuk: Vec<Masuk>, teras: usize, buka: &dyn Fn(usize) -> Option<File>) -> Res<()> {
    (&*f).seek(SeekFrom::Start(di))?;
    let mut w = Penulis { f, w: BufWriter::with_capacity(BLOK, f), di, siap: vec![], tampal: vec![] };
    type Tugas = (Vec<u8>, u16, bool, std::sync::mpsc::SyncSender<io::Result<Siap>>);
    let (hantar, terima) = sync_channel::<Tugas>(teras);
    let terima = Mutex::new(terima);
    std::thread::scope(|s| {
        for _ in 0..teras {
            s.spawn(|| loop {
                let Ok((d, kaedah, akhir, balas)) = ({ let t = terima.lock().unwrap(); t.recv() }) else { return };
                let mut crc = Crc::new();
                crc.update(&d);
                let _ = balas.send(if kaedah == 0 { Ok(d) } else { mampat(&d, akhir) }.map(|data| Siap { data, crc }));
            });
        }
        let hantar = hantar;   // digugurkan bila skop ini tamat: pekerja berhenti
        let mut q: VecDeque<Item> = VecDeque::new();
        // kepala: 0 = belum ditulis, 1 = lengkap, 2 = perlu ditampal di hujung
        let (mut blok, mut kini): (usize, Option<(Pusat, Crc, u8)>) = (0, None);
        let mut keluar = |q: &mut VecDeque<Item>, blok: &mut usize| -> Res<()> {
            match q.pop_front() {
                Some(Item::Mula(m, kaedah)) => {
                    let p = Pusat { m, kaedah, crc: 0, padat: 0, asal: 0, di: w.di };
                    kini = Some((p, Crc::new(), 0));
                }
                Some(Item::Blok(r, akhir)) => {
                    *blok -= 1;
                    let s = r.recv().map_err(|_| Gagal::Lain("pekerja zip terhenti".into()))??;
                    let (p, crc, kepala) = kini.as_mut().unwrap();
                    crc.combine(&s.crc);
                    p.crc = crc.sum();
                    p.asal += s.crc.amount() as u64;
                    p.padat += s.data.len() as u64;
                    if *kepala == 0 { w.kepala(p)?; *kepala = if akhir { 1 } else { 2 }; }
                    w.tulis(&s.data)?;
                    k.bait.fetch_add(s.crc.amount() as u64, std::sync::atomic::Ordering::Relaxed);
                }
                Some(Item::Tamat) => {
                    let (p, _, kepala) = kini.take().unwrap();
                    if kepala == 0 { w.kepala(&p)?; }
                    if !p.m.nama.ends_with('/') { k.fail.fetch_add(1, std::sync::atomic::Ordering::Relaxed); }
                    w.tutup(p, kepala == 2)?;
                }
                None => (),
            }
            Ok(())
        };
        for (i, m) in masuk.into_iter().enumerate() {
            k.semak()?;
            if m.nama.ends_with('/') { q.extend([Item::Mula(m, 0), Item::Tamat]); continue; }
            // dibuka sebelum entri dimulakan: fail yang tidak boleh dibaca tidak meninggalkan entri kosong
            let Some(a) = buka(i) else { continue };
            let mut p = Vec::with_capacity(BLOK.min(m.saiz as usize) + 1);
            penuh(&a, &mut p)?;
            let kaedah = if !p.is_empty() && m.padat && berbaloi(&p) { 8 } else { 0 };
            q.push_back(Item::Mula(m, kaedah));
            while !p.is_empty() {
                k.semak()?;
                let mut n = Vec::new();
                if p.len() == BLOK { n.reserve(BLOK); penuh(&a, &mut n)?; }
                let (t, r) = sync_channel(1);
                q.push_back(Item::Blok(r, n.is_empty()));
                blok += 1;
                hantar.send((p, kaedah, n.is_empty(), t)).map_err(|_| Gagal::Lain("pekerja zip terhenti".into()))?;
                p = n;
                while blok >= teras * 2 { keluar(&mut q, &mut blok)?; }
            }
            q.push_back(Item::Tamat);
            // fail kosong tidak membawa blok: had giliran supaya memori tidak membesar
            while q.len() > 4096 { keluar(&mut q, &mut blok)?; }
        }
        while !q.is_empty() { k.semak()?; keluar(&mut q, &mut blok)?; }
        Res::Ok(())
    })?;
    w.tamat()?;
    Ok(())
}

/// Pembaca zip yang boleh diklon: setiap pekerja mempunyai kedudukannya sendiri pada fail yang sama.
pub struct Baca { f: std::sync::Arc<File>, di: u64, saiz: u64, b: Vec<u8>, a: usize }
impl Baca {
    pub fn baharu(f: File) -> io::Result<Self> { let saiz = f.metadata()?.len(); Ok(Baca { f: f.into(), di: 0, saiz, b: vec![], a: 0 }) }
}
impl Clone for Baca { fn clone(&self) -> Self { Baca { f: self.f.clone(), di: self.di, saiz: self.saiz, b: vec![], a: 0 } } }
impl Read for Baca {
    fn read(&mut self, o: &mut [u8]) -> io::Result<usize> {
        if self.a == self.b.len() {
            if o.len() >= 8 << 10 { self.b.clear(); self.a = 0; let n = self.f.read_at(o, self.di)?; self.di += n as u64; return Ok(n); }
            self.b.resize(8 << 10, 0);
            let n = self.f.read_at(&mut self.b, self.di)?;
            self.b.truncate(n);
            self.a = 0;
        }
        let n = o.len().min(self.b.len() - self.a);
        o[..n].copy_from_slice(&self.b[self.a..self.a + n]);
        self.a += n;
        self.di += n as u64;
        Ok(n)
    }
}
impl Seek for Baca {
    fn seek(&mut self, p: SeekFrom) -> io::Result<u64> {
        let t = match p { SeekFrom::Start(n) => Some(n), SeekFrom::End(n) => self.saiz.checked_add_signed(n), SeekFrom::Current(n) => self.di.checked_add_signed(n) }
            .ok_or(io::ErrorKind::InvalidInput)?;
        let mula = self.di - self.a as u64;
        if t >= mula && t <= mula + self.b.len() as u64 { self.a = (t - mula) as usize; } else { self.b.clear(); self.a = 0; }
        self.di = t;
        Ok(t)
    }
}
