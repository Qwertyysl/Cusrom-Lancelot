//! Chunked download for large release files.
//!
//! GitHub's release CDN throttles each TCP connection after a few seconds (fast at first, then a
//! few hundred kbit/s). The file is fetched in 4 MB chunks by 8 worker threads, each chunk on a
//! fresh connection ("Connection: close", new agent), so no connection lives long enough to be
//! throttled. Progress per chunk is saved in "<file>.parts" so an interrupted download resumes;
//! a retried chunk continues from the last byte written, not from the chunk start.

use crate::{env, ui};
use std::fs::{self, File, OpenOptions};
use std::io::{Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, AtomicUsize, Ordering};
use std::sync::Mutex;
use std::time::{Duration, Instant};

pub const CHUNK: u64 = 4 << 20;
const WORKERS: usize = 8;
/// Signed GitHub URLs expire after about 5 minutes: re-resolve after 3.
const URL_TTL: Duration = Duration::from_secs(180);
/// No progress at all for this long (network down) = give up.
const STALL_FAIL: Duration = Duration::from_secs(600);
/// Non-network HTTP errors in a row without progress = give up.
const HARD_FAILS: usize = 30;
/// A chunk is dropped and retried on a new connection when its last 5 s rate falls below a
/// quarter of its first 5 s and below 256 KB/s.
const WINDOW: Duration = Duration::from_secs(5);
const SLOW_ABS: u64 = 256 << 10;

/// Follows redirects by hand. Returns the final (signed) URL and the file size when the server
/// answers a 1-byte Range request with 206, `None` when it does not support ranges.
pub fn probe(url: &str) -> Result<Option<(String, u64)>, String> {
    let mut u = url.to_string();
    let mut recheck = true;
    for _ in 0..6 {
        let resp = env::raw_agent().get(&u).header("Range", "bytes=0-0").header("Connection", "close")
            .call().map_err(|e| e.to_string())?;
        let code = resp.status().as_u16();
        if (300..400).contains(&code) {
            let loc = resp.headers().get("Location").and_then(|v| v.to_str().ok()).unwrap_or("");
            if !loc.starts_with("https://") && !(cfg!(test) && loc.starts_with("http://127.0.0.1")) {
                return Err("invalid redirect".into());
            }
            u = loc.to_string();
            continue;
        }
        if code == 206 {
            // Content-Range: bytes 0-0/TOTAL
            let total = resp.headers().get("Content-Range").and_then(|v| v.to_str().ok())
                .and_then(|v| v.rsplit('/').next()).and_then(|v| v.trim().parse::<u64>().ok());
            return Ok(total.map(|t| (u, t)));
        }
        // a 200 to a Range request can be a one-off from a proxy/edge: ask once more first
        if code == 200 && recheck { recheck = false; continue; }
        if code == 200 { return Ok(None); }
        return Err(format!("HTTP {code}"));
    }
    Err("too many redirects".into())
}

struct Shared {
    url: String,
    signed: Mutex<(String, Instant)>,
    got: Vec<AtomicU64>,
    queue: Mutex<Vec<usize>>,
    active: AtomicUsize,
    hard_fails: AtomicUsize,
    last_progress: Mutex<Instant>,
    fatal: Mutex<Option<String>>,
    stop: AtomicBool,
    size: u64,
}

impl Shared {
    fn start(&self, i: usize) -> u64 { i as u64 * CHUNK }
    fn len(&self, i: usize) -> u64 { CHUNK.min(self.size - self.start(i)) }
    fn done(&self) -> u64 { self.got.iter().map(|g| g.load(Ordering::Relaxed)).sum() }

    /// Current signed URL; re-resolved when old or when `stale` was rejected by the server.
    fn signed_url(&self, stale: Option<&str>) -> Result<String, String> {
        let mut s = self.signed.lock().unwrap();
        if s.1.elapsed() > URL_TTL || stale == Some(s.0.as_str()) {
            if let Some((u, _)) = probe(&self.url)? { *s = (u, Instant::now()); }
        }
        Ok(s.0.clone())
    }
}

enum Fail { Http(u16), Net(String), Slow(u64) }

fn parts_path(tmp: &Path) -> PathBuf { PathBuf::from(format!("{}s", tmp.display())) }

/// Progress file "v2 SIZE CHUNK\n<bytes per chunk>"; `None` for a missing or different file.
fn read_parts(tmp: &Path, size: u64) -> Option<Vec<u64>> {
    if !tmp.is_file() { return None; }
    let t = fs::read_to_string(parts_path(tmp)).ok()?;
    let mut l = t.lines();
    let h: Vec<&str> = l.next()?.split(' ').collect();
    if h.len() != 3 || h[0] != "v2" || h[1].parse::<u64>().ok()? != size || h[2].parse::<u64>().ok()? != CHUNK {
        return None;
    }
    let v: Vec<u64> = l.next()?.split(' ').map(|x| x.parse().ok()).collect::<Option<_>>()?;
    let n = size.div_ceil(CHUNK) as usize;
    if v.len() != n { return None; }
    for (i, g) in v.iter().enumerate() {
        if *g > CHUNK.min(size - i as u64 * CHUNK) { return None; }
    }
    Some(v)
}

fn save_parts(tmp: &Path, sh: &Shared) {
    let vals: Vec<String> = sh.got.iter().map(|g| g.load(Ordering::Relaxed).to_string()).collect();
    let body = format!("v2 {} {}\n{}\n", sh.size, CHUNK, vals.join(" "));
    let p = parts_path(tmp);
    let t = PathBuf::from(format!("{}.tmp", p.display()));
    if fs::write(&t, body).is_ok() { let _ = fs::rename(&t, &p); }
}

pub fn chunked(url: &str, signed: String, size: u64, dest: &Path, label: &str) -> Result<(), String> {
    let tmp = dest.with_extension("part");
    let n = size.div_ceil(CHUNK) as usize;
    let have = read_parts(&tmp, size);
    if have.is_none() {
        let _ = fs::remove_file(&tmp);
        let _ = fs::remove_file(parts_path(&tmp));
    }
    {
        let f = OpenOptions::new().create(true).write(true).truncate(false).open(&tmp).map_err(|e| e.to_string())?;
        if f.metadata().map(|m| m.len()).unwrap_or(0) < size { f.set_len(size).map_err(|e| e.to_string())?; }
    }
    let sh = Shared {
        url: url.to_string(),
        signed: Mutex::new((signed, Instant::now())),
        got: (0..n).map(|i| AtomicU64::new(have.as_ref().map(|h| h[i]).unwrap_or(0))).collect(),
        queue: Mutex::new(Vec::new()),
        active: AtomicUsize::new(0),
        hard_fails: AtomicUsize::new(0),
        last_progress: Mutex::new(Instant::now()),
        fatal: Mutex::new(None),
        stop: AtomicBool::new(false),
        size,
    };
    {
        // reversed so pop() takes chunks from the start of the file first
        let mut q = sh.queue.lock().unwrap();
        *q = (0..n).rev().filter(|&i| sh.got[i].load(Ordering::Relaxed) < sh.len(i)).collect();
        ui::log(&format!("chunked download: {n} chunks of {} MB, {} left, {WORKERS} connections", CHUNK >> 20, q.len()));
    }
    save_parts(&tmp, &sh);

    std::thread::scope(|s| {
        for _ in 0..WORKERS {
            s.spawn(|| worker(&sh, &tmp));
        }
        // progress + periodic save on this thread
        loop {
            std::thread::sleep(Duration::from_millis(500));
            ui::progress(label, sh.done().min(size - 1), size);
            save_parts(&tmp, &sh);
            let empty = sh.queue.lock().unwrap().is_empty();
            if (empty && sh.active.load(Ordering::SeqCst) == 0) || sh.fatal.lock().unwrap().is_some() {
                sh.stop.store(true, Ordering::SeqCst);
                break;
            }
        }
    });
    save_parts(&tmp, &sh);
    if let Some(e) = sh.fatal.lock().unwrap().take() {
        println!();
        return Err(format!("download failed ({url}): {e}"));
    }
    if sh.done() != size { return Err("download incomplete".into()); }
    ui::progress(label, size, size);
    File::open(&tmp).and_then(|f| f.sync_all()).map_err(|e| e.to_string())?;
    let _ = fs::remove_file(parts_path(&tmp));
    fs::rename(&tmp, dest).map_err(|e| e.to_string())
}

fn worker(sh: &Shared, tmp: &Path) {
    let mut file = match OpenOptions::new().write(true).open(tmp) {
        Ok(f) => f,
        Err(e) => { *sh.fatal.lock().unwrap() = Some(e.to_string()); return; }
    };
    let mut backoff = 0u32;
    while !sh.stop.load(Ordering::SeqCst) {
        // take a chunk and count it active in one step, so the progress loop never sees an empty
        // queue with no active worker while a chunk is in hand
        let idx = {
            let mut q = sh.queue.lock().unwrap();
            let i = q.pop();
            if i.is_some() { sh.active.fetch_add(1, Ordering::SeqCst); }
            i
        };
        let Some(idx) = idx else {
            std::thread::sleep(Duration::from_millis(200));
            continue;
        };
        let (url, r) = match sh.signed_url(None) {
            Ok(u) => { let r = fetch(sh, &mut file, &u, idx); (u, r) }
            Err(e) => (String::new(), Err(Fail::Net(e))),
        };
        if r.is_err() { sh.queue.lock().unwrap().insert(0, idx); }   // back of the line, progress kept
        sh.active.fetch_sub(1, Ordering::SeqCst);
        match r {
            Ok(()) => { backoff = 0; sh.hard_fails.store(0, Ordering::SeqCst); }
            Err(Fail::Slow(rate)) => ui::log(&format!("chunk {idx} slow ({} KB/s), reconnecting", rate >> 10)),
            Err(f) => {
                let msg = match &f {
                    Fail::Http(c) => format!("HTTP {c}"),
                    Fail::Net(e) => e.clone(),
                    Fail::Slow(_) => unreachable!(),
                };
                match f {
                    Fail::Http(401 | 403 | 410) => { let _ = sh.signed_url(Some(&url)); }   // expired link
                    Fail::Http(429 | 503) => backoff = (backoff + 1).min(5),                 // server asks to slow down
                    Fail::Http(_) if sh.hard_fails.fetch_add(1, Ordering::SeqCst) + 1 > HARD_FAILS => {
                        *sh.fatal.lock().unwrap() = Some(msg);
                        return;
                    }
                    _ => backoff = (backoff + 1).min(5),
                }
                if sh.last_progress.lock().unwrap().elapsed() > STALL_FAIL {
                    *sh.fatal.lock().unwrap() = Some(msg);
                    return;
                }
                ui::log(&format!("chunk {idx} retry: {msg}"));
                std::thread::sleep(Duration::from_millis(1000u64 << backoff).min(Duration::from_secs(30)));
            }
        }
    }
}

/// One Range request for the rest of chunk `idx`, on a new connection.
fn fetch(sh: &Shared, file: &mut File, url: &str, idx: usize) -> Result<(), Fail> {
    let mut p = sh.start(idx) + sh.got[idx].load(Ordering::Relaxed);
    let end = sh.start(idx) + sh.len(idx) - 1;
    if p > end { return Ok(()); }
    let resp = env::raw_agent_chunk().get(url)
        .header("Range", &format!("bytes={p}-{end}"))
        .header("Connection", "close")
        .call().map_err(|e| Fail::Net(e.to_string()))?;
    let code = resp.status().as_u16();
    if code != 206 { return Err(Fail::Http(code)); }
    // the piece must come from the same file (total size) and start where it was asked
    let cr = resp.headers().get("Content-Range").and_then(|v| v.to_str().ok()).unwrap_or("");
    if !cr.starts_with(&format!("bytes {p}-")) || !cr.ends_with(&format!("/{}", sh.size)) {
        return Err(Fail::Http(416));
    }
    let mut rd = resp.into_body().into_with_config().limit(u64::MAX).reader();
    file.seek(SeekFrom::Start(p)).map_err(|e| Fail::Net(e.to_string()))?;
    let mut buf = vec![0u8; 64 << 10];
    let (mut win_at, mut win_from, mut first) = (Instant::now(), p, None::<u64>);
    while p <= end {
        if sh.stop.load(Ordering::SeqCst) { return Ok(()); }
        let want = buf.len().min((end - p + 1) as usize);
        let k = rd.read(&mut buf[..want]).map_err(|e| Fail::Net(e.to_string()))?;
        if k == 0 { return Err(Fail::Net("connection closed early".into())); }
        file.write_all(&buf[..k]).map_err(|e| Fail::Net(e.to_string()))?;
        p += k as u64;
        sh.got[idx].store(p - sh.start(idx), Ordering::Relaxed);
        *sh.last_progress.lock().unwrap() = Instant::now();
        if win_at.elapsed() >= WINDOW {
            let rate = (p - win_from) * 1000 / win_at.elapsed().as_millis().max(1) as u64;
            match first {
                None => first = Some(rate),
                Some(f) if rate < f / 4 && rate < SLOW_ABS && end - p > (512 << 10) => return Err(Fail::Slow(rate)),
                _ => {}
            }
            win_at = Instant::now();
            win_from = p;
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    /// Real network: DL_URL=... DL_OUT=... [DL_STOP_MS=...] cargo test real_chunked -- --ignored --nocapture
    #[test]
    #[ignore]
    fn real_chunked() {
        let url = std::env::var("DL_URL").unwrap();
        let out = std::path::PathBuf::from(std::env::var("DL_OUT").unwrap());
        if let Ok(ms) = std::env::var("DL_STOP_MS") {
            // stop the whole process partway: simulates closing the tool
            let ms: u64 = ms.parse().unwrap();
            std::thread::spawn(move || { std::thread::sleep(std::time::Duration::from_millis(ms)); std::process::exit(3); });
        }
        crate::env::download(&url, &out, "test").unwrap();
    }
}
