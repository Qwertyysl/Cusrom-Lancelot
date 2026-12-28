//! Muat turun fail besar dengan 8 sambungan serentak. Dasar yang sama seperti ChunkDownloader.java (sandarannya):
//! setiap sambungan membaca bahagian panjang dalam satu permintaan, yang merangkak diganti, dan pekerja tanpa kerja
//! mengambil separuh baki pekerja lain. Fail kemajuan ".parts" v2 sama, jadi kedua-dua enjin boleh menyambung
//! kerja satu sama lain.
use std::fs::{self, File, OpenOptions};
use std::io::{ErrorKind, Read, Write};
use std::os::unix::fs::{FileExt, OpenOptionsExt};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicI64, AtomicU32, AtomicU64, AtomicU8, Ordering::Relaxed, Ordering::SeqCst};
use std::sync::{Mutex, MutexGuard};
use std::time::{Duration, Instant};

pub const CHUNK: u64 = 4 << 20;
pub const WORKERS: usize = 8;
const UA: &str = "CusRom-OTA";
/// Pautan bertandatangan GitHub luput kira-kira 5 minit: diminta semula selepas 3 minit.
const URL_TTL: u64 = 180_000;
/// Tiada kemajuan langsung selama ini (rangkaian putus) = gagal.
const STALL_FAIL: u64 = 600_000;
const HARD_FAILS: u32 = 30;
/// Cebisan berturutan dalam satu permintaan (64 MB).
const SPAN: u32 = 16;
const WINDOW: u64 = 2000;
const SLOW_ABS: u64 = 256 << 10;
const NEED: u32 = 2;
const NEED_MAX: u32 = 30;
const READ: u64 = 12_000;
const SAVE: u64 = 5000;
const LOG: u64 = 10_000;
const BUF: usize = 256 << 10;

const IDLE: u8 = 0;
const CONNECT: u8 = 1;
const RECV: u8 = 2;
const WAIT: u8 = 3;
const DONE: u8 = 4;

#[derive(Debug, Clone)]
pub enum Ralat {
    Http(u16),
    Net(String),
    Slow(String),
    Hung,
    /// Storan: mencuba semula tidak membantu.
    Disk(String),
    /// Sambungan pertama gagal kerana TLS atau panik: enjin Java patut mengambil alih.
    Enjin(String),
}
use Ralat::*;

impl std::fmt::Display for Ralat {
    fn fmt(&self, f: &mut std::fmt::Formatter) -> std::fmt::Result {
        match self {
            Http(c) => write!(f, "HTTP {c}"),
            Net(s) | Disk(s) | Enjin(s) => f.write_str(s),
            Slow(s) => write!(f, "sambungan diganti: {s}"),
            Hung => write!(f, "tiada data {} s", READ / 1000),
        }
    }
}

type Res<T> = Result<T, Ralat>;

struct Pekerja {
    state: AtomicU8,
    chunk: AtomicI64,
    retries: AtomicU32,
    bytes: AtomicU64,
    /// Kelajuan untuk paparan, dan kadar tetingkap terakhir untuk perbandingan.
    speed: AtomicU64,
    rate: AtomicU64,
    err: Mutex<String>,
}

/// Pembahagian kerja: pekerja w memiliki cebisan [chunk, end[w]).
struct Rancangan {
    owner: Vec<u8>,
    end: [usize; WORKERS],
    span_at: u64,
    span_wait: u64,
}

struct Pautan {
    signed: Option<String>,
    at: u64,
}

/// Ingatan seorang pekerja merentas sambungan.
struct Belajar {
    old: Option<u64>,
    lived: u64,
    need: u32,
}

pub struct Enjin {
    url: String,
    tmp: PathBuf,
    parts: PathBuf,
    size: u64,
    n: usize,
    t0: Instant,
    got: Vec<AtomicU64>,
    w: [Pekerja; WORKERS],
    plan: Mutex<Rancangan>,
    link: Mutex<Pautan>,
    ranges: AtomicBool,
    span: AtomicU32,
    fleet: AtomicU64,
    active: AtomicU32,
    hard: AtomicU32,
    progress_at: AtomicU64,
    opened: AtomicU32,
    replaced: AtomicU32,
    retries: AtomicU32,
    relinks: AtomicU32,
    cancel: AtomicBool,
    fatal: Mutex<Option<Ralat>>,
    failed: AtomicBool,
    // paparan
    tick: AtomicU64,
    speed: AtomicU64,
    single: AtomicU64,
    log: Mutex<String>,
    result: Mutex<String>,
    ended: AtomicBool,
}

/// Kunci yang tetap boleh dipakai selepas thread lain panik.
fn lock<T>(m: &Mutex<T>) -> MutexGuard<'_, T> {
    m.lock().unwrap_or_else(|e| e.into_inner())
}

fn agent(connect: u64, read: u64) -> ureq::Agent {
    ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_millis(connect))
        .timeout_read(Duration::from_millis(read))
        .timeout_write(Duration::from_millis(read))
        .redirects(0)
        .max_idle_connections(0) // sambungan yang diganti mesti benar-benar baharu
        .user_agent(UA)
        .build()
}

fn call(r: ureq::Request) -> Res<ureq::Response> {
    match r.set("Connection", "close").set("Accept-Encoding", "identity").call() {
        Ok(r) | Err(ureq::Error::Status(_, r)) => Ok(r),
        Err(ureq::Error::Transport(t)) => {
            // sijil atau protokol TLS ditolak: enjin Java memakai stor sijil sistem, mungkin berjaya
            let s = t.to_string();
            let tls = s.contains("certificate") || s.contains("InvalidCertificate") || s.contains("HandshakeFailure") || s.contains("ProtocolVersion");
            Err(if tls { Enjin(s) } else { Net(s) })
        }
    }
}

fn create(p: &Path) -> std::io::Result<File> {
    OpenOptions::new().read(true).write(true).create(true).truncate(false).mode(0o600).open(p)
}

impl Enjin {
    pub fn new(url: String, tmp: PathBuf, parts: PathBuf, size: u64, span_wait: u64) -> Self {
        let n = size.div_ceil(CHUNK) as usize;
        Enjin {
            url,
            tmp,
            parts,
            size,
            n,
            t0: Instant::now(),
            got: (0..n).map(|_| AtomicU64::new(0)).collect(),
            w: std::array::from_fn(|_| Pekerja {
                state: AtomicU8::new(IDLE),
                chunk: AtomicI64::new(-1),
                retries: AtomicU32::new(0),
                bytes: AtomicU64::new(0),
                speed: AtomicU64::new(0),
                rate: AtomicU64::new(0),
                err: Mutex::new(String::new()),
            }),
            plan: Mutex::new(Rancangan { owner: vec![0; n], end: [0; WORKERS], span_at: 0, span_wait }),
            link: Mutex::new(Pautan { signed: None, at: 0 }),
            ranges: AtomicBool::new(true),
            span: AtomicU32::new(SPAN),
            fleet: AtomicU64::new(0),
            active: AtomicU32::new(0),
            hard: AtomicU32::new(0),
            progress_at: AtomicU64::new(0),
            opened: AtomicU32::new(0),
            replaced: AtomicU32::new(0),
            retries: AtomicU32::new(0),
            relinks: AtomicU32::new(0),
            cancel: AtomicBool::new(false),
            fatal: Mutex::new(None),
            failed: AtomicBool::new(false),
            tick: AtomicU64::new(0),
            speed: AtomicU64::new(0),
            single: AtomicU64::new(0),
            log: Mutex::new(String::new()),
            result: Mutex::new(String::new()),
            ended: AtomicBool::new(false),
        }
    }

    fn now(&self) -> u64 {
        self.t0.elapsed().as_millis() as u64
    }

    fn len(&self, i: usize) -> u64 {
        CHUNK.min(self.size - i as u64 * CHUNK)
    }

    fn have(&self, i: usize) -> u64 {
        self.got[i].load(SeqCst)
    }

    fn sum(&self) -> u64 {
        self.got.iter().map(|g| g.load(Relaxed)).sum()
    }

    pub fn batal(&self) {
        self.cancel.store(true, SeqCst);
    }

    fn cancelled(&self) -> bool {
        self.cancel.load(SeqCst)
    }

    fn say(&self, level: char, m: &str) {
        let mut l = lock(&self.log);
        if l.len() < 64 << 10 {
            l.push(level);
            l.extend(m.chars().map(|c| if c == '\n' { ' ' } else { c }));
            l.push('\n');
        }
    }

    pub fn ambil_log(&self) -> String {
        std::mem::take(&mut lock(&self.log))
    }

    pub fn hasil(&self) -> String {
        lock(&self.result).clone()
    }

    pub fn keadaan(&self) -> [u64; 5] {
        let ended = self.ended.load(SeqCst) as u64;
        let single = self.single.load(Relaxed);
        [ended, if single > 0 { single } else { self.sum() }, self.speed.load(Relaxed), self.active.load(Relaxed) as u64, self.tick.load(Relaxed)]
    }

    /// Jalankan sehingga siap, dibatalkan atau gagal; keputusan dalam `hasil`.
    pub fn jalan(&self) {
        let r = catch_unwind(AssertUnwindSafe(|| self.run())).unwrap_or_else(|_| Err(Enjin("panik".into())));
        if let Err(e) = r {
            if !self.cancelled() {
                *lock(&self.result) = if matches!(e, Enjin(_)) { format!("!{e}") } else { e.to_string() };
            }
        }
        self.ended.store(true, SeqCst);
    }

    // ------------------------------------------------------------------ fail kemajuan

    fn read_parts(&self) -> Option<Vec<u64>> {
        if !self.tmp.exists() {
            return None;
        }
        let t = fs::read_to_string(&self.parts).ok()?;
        let mut l = t.trim().lines();
        let h: Vec<&str> = l.next()?.split_whitespace().collect();
        if h.len() != 3 || h[0] != "v2" || h[1].parse() != Ok(self.size) || h[2].parse() != Ok(CHUNK) {
            return None;
        }
        let v: Vec<u64> = l.next()?.split_whitespace().map(|x| x.parse().ok()).collect::<Option<_>>()?;
        (v.len() == self.n && v.iter().enumerate().all(|(i, g)| *g <= self.len(i))).then_some(v)
    }

    /// Data dahulu, kemudian kemajuan: kiraan diambil sebelum fsync, jadi kuasa terputus tidak meninggalkan cebisan
    /// yang ditanda siap tetapi datanya belum sampai ke storan.
    fn save(&self, f: &File) {
        let v: Vec<String> = (0..self.n).map(|i| self.have(i).to_string()).collect();
        if f.sync_data().is_err() {
            return;
        }
        let t = PathBuf::from(format!("{}.tmp", self.parts.display()));
        let body = format!("v2 {} {}\n{}\n", self.size, CHUNK, v.join(" "));
        let w = || -> std::io::Result<()> {
            let mut o = create(&t)?;
            o.set_len(0)?;
            o.write_all(body.as_bytes())?;
            o.sync_all()?;
            fs::rename(&t, &self.parts)
        };
        _ = w();
    }

    // ------------------------------------------------------------------ pautan

    /// Ikut lencongan (https sahaja) ke URL akhir; juga semak sokongan Range.
    fn resolve(&self) -> Res<(String, bool)> {
        let a = agent(20_000, 30_000);
        let mut u = self.url.clone();
        let (mut hop, mut probed) = (0, false);
        while hop < 6 {
            let r = call(a.get(&u).set("Range", "bytes=0-0"))?;
            match r.status() {
                300..=399 => {
                    u = r.header("Location").filter(|l| l.starts_with("https://")).ok_or(Net("lencongan tak sah".into()))?.into();
                    hop += 1;
                }
                206 => return Ok((u, true)),
                // 200 untuk Range: semak sekali lagi sebelum jatuh ke satu aliran (pelayan/proksi sekali-sekala)
                200 if !probed => probed = true,
                200 => return Ok((u, false)),
                c => return Err(Http(c)),
            }
        }
        Err(Net("terlalu banyak lencongan".into()))
    }

    /// Pautan bertandatangan semasa; diminta semula bila tua atau bila `stale` (ditolak pelayan).
    fn signed(&self, stale: Option<&str>) -> Res<String> {
        let mut l = lock(&self.link);
        let old = l.signed.is_none() || self.now() - l.at > URL_TTL || (stale.is_some() && l.signed.as_deref() == stale);
        if old {
            let (u, ranges) = self.resolve()?;
            if l.signed.replace(u).is_some() {
                self.relinks.fetch_add(1, Relaxed);
            }
            l.at = self.now();
            self.ranges.store(ranges, SeqCst);
        }
        Ok(l.signed.clone().unwrap_or_default())
    }

    // ------------------------------------------------------------------ muat turun

    fn run(&self) -> Res<()> {
        let mut tries = 0;
        while let Err(e) = self.signed(None) {
            let again = matches!(e, Net(_) | Http(408 | 429 | 500..));
            if !again || tries >= 5 || self.cancelled() {
                return Err(e);
            }
            self.say('w', &format!("pautan: {e}, cuba semula"));
            self.nap(1000 << tries);
            tries += 1;
        }
        if self.cancelled() {
            return Ok(());
        }
        let ranges = self.ranges.load(SeqCst);
        match self.read_parts().filter(|_| ranges) {
            Some(v) => v.iter().zip(&self.got).for_each(|(v, g)| g.store(*v, SeqCst)),
            None => {
                _ = fs::remove_file(&self.tmp);
                _ = fs::remove_file(&self.parts);
            }
        }
        if !ranges {
            self.say('w', "pelayan tiada Range: satu sambungan dari awal");
            return self.one_stream();
        }
        let start = self.sum();
        self.say('i', &format!(
            "muat turun (Rust): {} daripada {} MB, {WORKERS} sambungan, bahagian {} MB",
            (self.size - start) >> 20, self.size >> 20, (SPAN as u64 * CHUNK) >> 20
        ));
        let disk = |e: std::io::Error| Disk(format!("storan: {e}"));
        let f = create(&self.tmp).map_err(disk)?;
        if f.metadata().map_err(disk)?.len() < self.size {
            f.set_len(self.size).map_err(disk)?;
        }
        self.save(&f);
        let begun = self.now();
        self.progress_at.store(begun, SeqCst);
        std::thread::scope(|s| {
            let ts: Vec<_> = (0..WORKERS)
                .filter_map(|w| {
                    let (f, name) = (&f, format!("cusrom-ota-{w}"));
                    let body = move || {
                        let r = catch_unwind(AssertUnwindSafe(|| self.work(f, w))).unwrap_or_else(|_| Err(Enjin("panik".into())));
                        if let Err(e) = r {
                            self.release(w);
                            lock(&self.fatal).get_or_insert(e);
                            self.failed.store(true, SeqCst);
                        }
                        self.w[w].state.store(DONE, Relaxed);
                        self.w[w].speed.store(0, Relaxed);
                    };
                    std::thread::Builder::new().name(name).spawn_scoped(s, body).ok()
                })
                .collect();
            if ts.is_empty() {
                *lock(&self.fatal) = Some(Enjin("thread tidak dapat dimulakan".into()));
            }
            self.watch(&f, begun, start, || ts.iter().all(|t| t.is_finished()));
        });
        self.save(&f);
        let (took, have) = ((self.now() - begun).max(1), self.sum() - start);
        self.say('i', &format!(
            "berhenti: {} MB dalam {} s, purata {} KB/s, dibuka {}, diganti {}",
            have >> 20, took / 1000, (have * 1000 / took) >> 10, self.opened.load(Relaxed), self.replaced.load(Relaxed)
        ));
        if self.cancelled() {
            return Ok(());
        }
        if let Some(e) = lock(&self.fatal).take() {
            return Err(e);
        }
        if let Some(i) = (0..self.n).find(|i| self.have(*i) < self.len(*i)) {
            return Err(Net(format!("cebisan {i} tidak lengkap")));
        }
        f.sync_all().map_err(disk)
    }

    /// Kelajuan, simpanan berkala dan log sehingga semua pekerja selesai.
    fn watch(&self, f: &File, begun: u64, start: u64, finished: impl Fn() -> bool) {
        let (mut at, mut last, mut speed) = (begun, start, 0u64);
        let (mut saved, mut log_at, mut log_done) = (begun, begun, start);
        let mut each = [0u64; WORKERS];
        while !finished() {
            std::thread::sleep(Duration::from_millis(50));
            let now = self.now();
            if now - at < 900 {
                continue;
            }
            let (done, dt) = (self.sum(), now - at);
            let inst = done.saturating_sub(last) * 1000 / dt;
            speed = if speed == 0 { inst } else { (speed * 2 + inst) / 3 };
            for (p, prev) in self.w.iter().zip(&mut each) {
                let b = p.bytes.load(Relaxed);
                let (ws, old) = ((b - *prev) * 1000 / dt, p.speed.load(Relaxed));
                let v = if p.state.load(Relaxed) != RECV { 0 } else if old == 0 { ws } else { (old + ws) / 2 };
                p.speed.store(v, Relaxed);
                *prev = b;
            }
            (at, last) = (now, done);
            self.speed.store(speed, Relaxed);
            self.tick.fetch_add(1, Relaxed);
            if now - saved >= SAVE {
                self.save(f);
                saved = self.now();
            }
            if now - log_at >= LOG {
                let rates: Vec<String> = self.w.iter()
                    .map(|p| if p.state.load(Relaxed) == RECV { (p.rate.load(Relaxed) >> 10).to_string() } else { "0".into() })
                    .collect();
                self.say('i', &format!(
                    "kelajuan {} KB/s, siap {}%, sambungan KB/s {}, dibuka {}, diganti {}, cubaan semula {}, bahagian {}",
                    ((done - log_done) * 1000 / (now - log_at)) >> 10, done * 100 / self.size, rates.join(" "),
                    self.opened.load(Relaxed), self.replaced.load(Relaxed), self.retries.load(Relaxed), self.span.load(Relaxed)
                ));
                (log_at, log_done) = (now, done);
            }
        }
    }

    /// Tunggu sebelum cuba semula, tetapi berhenti segera bila Jeda/Batal ditekan.
    fn nap(&self, ms: u64) {
        let end = self.now() + ms;
        while !self.cancelled() && self.now() < end {
            std::thread::sleep(Duration::from_millis((end - self.now().min(end)).clamp(1, 100)));
        }
    }

    /// Tuntut kerja: bahagian bebas pertama, atau separuh baki pekerja lain.
    fn claim(&self, w: usize) -> bool {
        let mut p = lock(&self.plan);
        let span = self.span.load(Relaxed) as usize;
        let free = (0..self.n).find(|i| p.owner[*i] == 0 && self.have(*i) < self.len(*i));
        let (from, to) = if let Some(i) = free {
            // hanya cebisan pertama boleh separa: selepasnya aliran bermula di awal cebisan
            let mut e = i + 1;
            while e < self.n && e - i < span && p.owner[e] == 0 && self.have(e) == 0 {
                e += 1;
            }
            (i, e)
        } else {
            let left = |o: usize| {
                let c = self.w[o].chunk.load(SeqCst);
                if o == w || c < 0 { 0 } else { p.end[o].saturating_sub(c as usize + 1) }
            };
            let Some(v) = (0..WORKERS).filter(|o| left(*o) >= 1).max_by_key(|o| left(*o)) else { return false };
            let (e, at) = (p.end[v], p.end[v] - left(v).div_ceil(2));
            p.end[v] = at;
            (at, e)
        };
        p.owner[from..to].fill(w as u8 + 1);
        p.end[w] = to;
        self.w[w].chunk.store(from as i64, SeqCst);
        true
    }

    /// Cebisan siap: teruskan aliran ke cebisan berikutnya jika masih milik kita.
    fn advance(&self, w: usize) -> bool {
        let mut p = lock(&self.plan);
        let c = self.w[w].chunk.load(SeqCst) as usize;
        p.owner[c] = 0;
        let more = c + 1 < p.end[w];
        if more {
            self.w[w].chunk.store(c as i64 + 1, SeqCst);
        }
        more
    }

    fn release(&self, w: usize) {
        let mut p = lock(&self.plan);
        p.owner.iter_mut().filter(|o| **o == w as u8 + 1).for_each(|o| *o = 0);
        p.end[w] = 0;
        self.w[w].chunk.store(-1, SeqCst);
        self.w[w].rate.store(0, Relaxed);
    }

    fn work(&self, f: &File, w: usize) -> Res<()> {
        let me = &self.w[w];
        let (mut backoff, mut net_fails) = (0u32, 0);
        let mut learn = Belajar { old: None, lived: 0, need: NEED };
        let mut buf = vec![0u8; BUF];
        while !self.cancelled() && !self.failed.load(SeqCst) {
            // dikira aktif sebelum menuntut: pekerja lain tidak boleh menyangka semuanya sudah selesai
            self.active.fetch_add(1, SeqCst);
            if !self.claim(w) {
                me.state.store(IDLE, Relaxed);
                if self.active.fetch_sub(1, SeqCst) == 1 {
                    return Ok(());
                }
                std::thread::sleep(Duration::from_millis(100));
                continue;
            }
            me.state.store(CONNECT, Relaxed);
            let before = me.bytes.load(Relaxed);
            let link = self.signed(None);
            let r = link.clone().and_then(|u| self.fetch(&u, f, w, &mut learn, &mut buf));
            let idx = me.chunk.load(SeqCst);
            self.release(w); // cebisan dipulangkan; kemajuan separa kekal
            self.active.fetch_sub(1, SeqCst);
            let e = match r {
                Ok(()) => {
                    (backoff, net_fails) = (0, 0);
                    self.hard.store(0, SeqCst);
                    lock(&me.err).clear();
                    continue;
                }
                Err(e @ Disk(_)) => return Err(e),
                Err(e) => e,
            };
            self.retries.fetch_add(1, Relaxed);
            me.retries.fetch_add(1, Relaxed);
            let idle = self.now().saturating_sub(self.progress_at.load(SeqCst));
            // sambungan tergantung sedangkan yang lain masih berjalan: ganti terus, tanpa menunggu
            if matches!(e, Slow(_)) || (matches!(e, Hung) && idle < 2000) {
                *lock(&me.err) = "slow".into();
                self.replaced.fetch_add(1, Relaxed);
                self.say('i', &e.to_string());
                continue;
            }
            if me.bytes.load(Relaxed) - before > CHUNK {
                (backoff, net_fails) = (0, 0); // sempat maju: bukan gagal berulang
            }
            let stale = link.as_deref().ok();
            let code = if let Http(c) = e { c } else { 0 };
            *lock(&me.err) = if code != 0 { code.to_string() } else { "net".into() };
            me.state.store(WAIT, Relaxed);
            match code {
                401 | 403 | 410 => _ = self.signed(stale), // pautan luput
                429 | 503 => backoff = (backoff + 1).min(5), // pelayan minta perlahan
                0 => {
                    // rangkaian putus: jangan tunggu lama, ia biasanya kembali dalam beberapa saat
                    backoff = (backoff + 1).min(2);
                    net_fails += 1;
                    // gagal berulang: minta pautan baharu (pelayan/tepi CDN lain)
                    if net_fails >= 2 {
                        net_fails = 0;
                        _ = self.signed(stale);
                    }
                }
                _ => {
                    if self.hard.fetch_add(1, SeqCst) >= HARD_FAILS {
                        return Err(e);
                    }
                    backoff = (backoff + 1).min(5);
                }
            }
            if idle > STALL_FAIL {
                return Err(e);
            }
            self.say('w', &format!("cebisan {idx} cuba semula: {e}"));
            self.nap((1000 << backoff).min(30_000));
        }
        Ok(())
    }

    /// Median kadar sambungan lain yang sedang menerima. Di hujung muat turun yang tinggal mungkin hanya yang merangkak,
    /// jadi median mereka tidak dipercayai: median terakhir semasa kebanyakan pekerja masih menerima yang dipakai.
    fn peers(&self, w: usize) -> u64 {
        let mut r: Vec<u64> = (0..WORKERS)
            .filter(|o| *o != w && self.w[*o].state.load(Relaxed) == RECV)
            .map(|o| self.w[o].rate.load(Relaxed))
            .filter(|r| *r > 0)
            .collect();
        let fleet = self.fleet.load(Relaxed);
        let ramai = r.len() > WORKERS / 2;
        if r.len() < 3 || !ramai && fleet > 0 {
            return fleet;
        }
        r.sort_unstable();
        let m = r[r.len() / 2];
        if ramai {
            self.fleet.store(m, Relaxed);
        }
        m
    }

    /// Penggantian lepas berbaloi? Kesabaran dan panjang bahagian belajar daripada jawapannya.
    fn learn(&self, l: &mut Belajar, rate: u64) {
        let Some(old) = l.old.take() else { return };
        if rate <= 2 * old {
            l.need = (l.need * 2).min(NEED_MAX);
            return;
        }
        l.need = (l.need / 2).max(NEED);
        if l.lived > 0 {
            let s = (l.lived / CHUNK).max(1) as u32;
            let mut p = lock(&self.plan);
            if s < self.span.load(Relaxed) {
                self.span.store(s, Relaxed);
                p.span_wait = (p.span_wait * 2).min(480_000);
            }
            p.span_at = self.now();
        }
    }

    /// Satu permintaan Range untuk seluruh bahagian pekerja; berhenti lebih awal jika hujungnya diambil pekerja lain.
    fn fetch(&self, u: &str, f: &File, w: usize, l: &mut Belajar, buf: &mut [u8]) -> Res<()> {
        let me = &self.w[w];
        let first = me.chunk.load(SeqCst) as usize;
        let last = lock(&self.plan).end[w] - 1;
        let mut idx = first;
        let from = idx as u64 * CHUNK + self.have(idx);
        let end = last as u64 * CHUNK + self.len(last) - 1;
        self.opened.fetch_add(1, Relaxed);
        let r = call(agent(15_000, READ).get(u).set("Range", &format!("bytes={from}-{end}")))
            .map_err(|e| if let Enjin(s) = e { Net(s) } else { e })?;
        if r.status() != 206 {
            return Err(Http(r.status()));
        }
        // bahagian mesti dari fail yang sama (jumlah saiz) dan bermula di kedudukan diminta
        let ok = r.header("Content-Range").is_some_and(|c| c.starts_with(&format!("bytes {from}-")) && c.ends_with(&format!("/{}", self.size)));
        if !ok {
            return Err(Http(416));
        }
        me.state.store(RECV, Relaxed);
        let mut body = r.into_reader();
        let (mut p, mut win_at, mut win_from, mut peak, mut good, mut slow) = (from, self.now(), from, 0, from, 0);
        while !self.cancelled() {
            let (start, stop) = (idx as u64 * CHUNK, idx as u64 * CHUNK + self.len(idx));
            let want = buf.len().min((stop - p) as usize);
            let k = match body.read(&mut buf[..want]) {
                Ok(0) => return Err(Net("sambungan tamat awal".into())),
                Ok(k) => k,
                Err(e) if e.kind() == ErrorKind::Interrupted => continue,
                Err(e) if matches!(e.kind(), ErrorKind::TimedOut | ErrorKind::WouldBlock) => return Err(Hung),
                Err(e) => return Err(Net(e.to_string())),
            };
            f.write_all_at(&buf[..k], p).map_err(|e| Disk(format!("storan: {e}")))?;
            p += k as u64;
            self.got[idx].store(p - start, SeqCst);
            me.bytes.fetch_add(k as u64, Relaxed);
            let now = self.now();
            self.progress_at.store(now, SeqCst);
            if p == stop {
                // bahagian mungkin dipendekkan selepas dituntut: bakinya dilepaskan oleh work()
                if !self.advance(w) || idx + 1 - first >= self.span.load(Relaxed) as usize {
                    return Ok(());
                }
                idx += 1;
            }
            if now - win_at < WINDOW {
                continue;
            }
            let (rate, others) = ((p - win_from) * 1000 / (now - win_at), self.peers(w));
            me.rate.store(rate, Relaxed);
            self.learn(l, rate);
            peak = peak.max(rate);
            let sag = rate < peak / 4 && rate < SLOW_ABS;
            if rate < others / 4 || sag {
                slow += 1;
            } else {
                (slow, good) = (0, p);
            }
            // baki sedikit: menghabiskannya lebih cepat daripada menyambung semula
            if slow >= l.need && idx as u64 * CHUNK + self.len(idx) - p > rate {
                l.old = Some(rate);
                l.lived = if sag { (good - from).max(1) } else { 0 };
                return Err(Slow(format!("{} KB/s (puncak {}, lain {})", rate >> 10, peak >> 10, others >> 10)));
            }
            {
                let mut pl = lock(&self.plan);
                let span = self.span.load(Relaxed);
                if span < SPAN && now.saturating_sub(pl.span_at) > pl.span_wait {
                    self.span.store((span * 2).min(SPAN), Relaxed);
                    pl.span_at = now;
                }
            }
            (win_at, win_from) = (now, p);
        }
        Ok(())
    }

    /// Pelayan tanpa Range: satu aliran dari awal (tiada sambung semula).
    fn one_stream(&self) -> Res<()> {
        let r = call(agent(20_000, 30_000).get(&self.signed(None)?))?;
        if r.status() != 200 {
            return Err(Http(r.status()));
        }
        let disk = |e: std::io::Error| Disk(format!("storan: {e}"));
        let mut f = create(&self.tmp).map_err(disk)?;
        f.set_len(0).map_err(disk)?;
        self.active.store(1, SeqCst);
        let (mut body, mut buf) = (r.into_reader(), vec![0u8; BUF]);
        let (mut done, mut at, mut last) = (0u64, self.now(), 0u64);
        while !self.cancelled() {
            let k = match body.read(&mut buf) {
                Ok(0) => break,
                Ok(k) => k,
                Err(e) if e.kind() == ErrorKind::Interrupted => continue,
                Err(e) => return Err(Net(e.to_string())),
            };
            if done + k as u64 > self.size {
                return Err(Net("fail lebih besar daripada dijangka".into()));
            }
            f.write_all(&buf[..k]).map_err(disk)?;
            done += k as u64;
            self.single.store(done, Relaxed);
            let now = self.now();
            if now - at >= 900 {
                self.speed.store((done - last) * 1000 / (now - at), Relaxed);
                self.tick.fetch_add(1, Relaxed);
                (at, last) = (now, done);
            }
        }
        self.active.store(0, SeqCst);
        if !self.cancelled() && done != self.size {
            return Err(Net(format!("saiz tidak sepadan {done}")));
        }
        f.sync_all().map_err(disk)
    }

    /// Format sama seperti ChunkDownloader.snapshot (dibaca oleh ConnView dalam Assistant).
    pub fn gambaran(&self) -> String {
        let at: Vec<i64> = self.w.iter().map(|p| p.chunk.load(SeqCst)).collect();
        let mut done = 0;
        let map: String = (0..self.n)
            .map(|i| match self.have(i) {
                g if g >= self.len(i) => {
                    done += 1;
                    '#'
                }
                _ if at.contains(&(i as i64)) => '>',
                0 => '.',
                _ => '-',
            })
            .collect();
        let mut s = format!("v1 {done} {} {} {}\n{map}", self.n, self.retries.load(Relaxed), self.relinks.load(Relaxed));
        for (p, c) in self.w.iter().zip(at) {
            let pct = if c >= 0 { self.have(c as usize) * 100 / self.len(c as usize).max(1) } else { 0 };
            let e = lock(&p.err).clone();
            s += &format!("\n{} {c} {pct} {} {} {}", p.state.load(Relaxed), p.speed.load(Relaxed), p.retries.load(Relaxed), if e.is_empty() { "-" } else { &e });
        }
        s
    }
}
