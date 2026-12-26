//! Saluran FMQ (libfmq, flavor synchronized): klien menulis laporan ke memori kongsi, satu futex
//! mengejutkan HAL. Tiada panggilan binder setiap frame.
//!
//! Isi memori dikawal oleh app, jadi setiap nilai disalin sekali dan disahkan sebelum dipakai.
use crate::now;
use crate::sessions::Sessions;
use std::collections::HashSet;
use std::sync::atomic::{AtomicU32, AtomicU64, Ordering::*};
use std::sync::{Arc, Mutex};

pub const COUNT: usize = 32;
/// sizeof(ChannelMessage): sessionID@0, timeStampNanos@8, tag@16, isi union@24 (long[16])
pub const QUANTUM: usize = 152;
pub const RING: usize = COUNT * QUANTUM;
pub const SLOTS: usize = 16;
const WRITE_BITS: u32 = 0xffff;

/// Susun atur dalam satu fail: penunjuk baca, penunjuk tulis, data, perkataan futex.
pub const fn offsets(bytes: usize) -> [(usize, usize); 4] {
    [(0, 8), (8, 8), (16, bytes), ((16 + bytes).next_multiple_of(8), 4)]
}

/// Pemetaan memori kongsi. Klien boleh menulisnya bila-bila masa: akses melalui atom/volatile sahaja.
pub struct Shared {
    pub fd: i32,
    ptr: *mut u8,
    len: usize,
}
// SAFETY: memori dipetakan sepanjang hayat Shared dan hanya diakses secara atom atau volatile.
unsafe impl Send for Shared {}
unsafe impl Sync for Shared {}

impl Shared {
    /// `create`: buat rantau memori kongsi bersaiz ini dan pulang fd-nya.
    pub fn new(bytes: usize, create: fn(usize) -> i32) -> Option<Self> {
        // SAFETY: sysconf tiada prasyarat.
        let page = unsafe { libc::sysconf(libc::_SC_PAGESIZE) } as usize;
        let len = (bytes.next_multiple_of(8) + 16 + 4).next_multiple_of(page);
        let fd = create(len);
        if fd < 0 {
            return None;
        }
        // SAFETY: pemetaan baharu yang dipilih kernel; hasil disemak di bawah.
        let ptr = unsafe { libc::mmap(std::ptr::null_mut(), len, libc::PROT_READ | libc::PROT_WRITE, libc::MAP_SHARED, fd, 0) };
        let s = Self { fd, ptr: ptr.cast(), len };
        if ptr == libc::MAP_FAILED {
            unsafe { libc::close(fd) };
            std::mem::forget(s);
            return None;
        }
        Some(s)
    }

    fn u64(&self, at: usize) -> &AtomicU64 {
        debug_assert!(at + 8 <= self.len && at % 8 == 0);
        // SAFETY: `at` dalam pemetaan dan sejajar 8.
        unsafe { AtomicU64::from_ptr(self.ptr.add(at).cast()) }
    }

    fn flag(&self, bytes: usize) -> &AtomicU32 {
        let at = offsets(bytes)[3].0;
        debug_assert!(at + 4 <= self.len);
        // SAFETY: dalam pemetaan dan sejajar 8.
        unsafe { AtomicU32::from_ptr(self.ptr.add(at).cast()) }
    }

    fn message(&self, n: usize) -> [u64; QUANTUM / 8] {
        debug_assert!(n < COUNT);
        // SAFETY: mesej ke-n berada dalam data; dibaca volatile kerana klien boleh mengubahnya.
        std::array::from_fn(|i| unsafe { self.ptr.add(16 + n * QUANTUM + i * 8).cast::<u64>().read_volatile() })
    }
}

impl Drop for Shared {
    fn drop(&mut self) {
        // SAFETY: ptr/len/fd milik Shared ini sahaja.
        unsafe {
            libc::munmap(self.ptr.cast(), self.len);
            libc::close(self.fd);
        }
    }
}

fn futex(word: &AtomicU32, op: i32, val: u32, bits: u32) -> i64 {
    // SAFETY: `word` hidup sepanjang panggilan; tiada masa tamat.
    unsafe { libc::syscall(libc::SYS_futex, word.as_ptr(), op, val, 0usize, 0usize, bits) as i64 }
}

pub fn wake(word: &AtomicU32, bits: u32) {
    if !word.fetch_or(bits, SeqCst) & bits != 0 {
        futex(word, libc::FUTEX_WAKE_BITSET, i32::MAX as u32, bits);
    }
}

fn wait(word: &AtomicU32, bits: u32) -> u32 {
    loop {
        let old = word.fetch_and(!bits, SeqCst);
        if old & bits != 0 {
            return old & bits;
        }
        futex(word, libc::FUTEX_WAIT_BITSET, old & !bits, bits);
    }
}

pub struct Channel {
    tgid: i32,
    uid: i32,
    pub queue: Shared,
}

pub struct Group {
    pub flag: Shared,
    slots: Mutex<[Option<Channel>; SLOTS]>,
}

pub struct Channels {
    groups: Mutex<Vec<Arc<Group>>>,
    create: fn(usize) -> i32,
    sessions: Arc<Sessions>,
}

impl Channel {
    /// Kosongkan barisan. None = penunjuk rosak.
    fn drain(&self) -> Option<Vec<[u64; QUANTUM / 8]>> {
        let (r, w) = (self.queue.u64(0), self.queue.u64(8));
        let (from, to) = (r.load(Acquire), w.load(Acquire));
        let bytes = to.checked_sub(from).filter(|b| *b <= RING as u64)?;
        if from % QUANTUM as u64 != 0 || bytes % QUANTUM as u64 != 0 {
            return None;
        }
        let first = from / QUANTUM as u64;
        let out = (0..bytes / QUANTUM as u64).map(|i| self.queue.message(((first + i) % COUNT as u64) as usize)).collect();
        r.store(to, Release);
        Some(out)
    }
}

fn deliver(s: &Sessions, msgs: &[[u64; QUANTUM / 8]], power_hint: &dyn Fn(i32, bool)) {
    let id = |m: &[u64; QUANTUM / 8]| m[0] as u32 as i32 as i64;
    let mut i = 0;
    while i < msgs.len() {
        let m = &msgs[i];
        i += 1;
        // sesi yang sudah ditutup: ralat diabaikan
        match m[2] as u8 {
            1 => _ = s.target(id(m), m[3] as i64),
            2 => {
                let h = m[3] as u32 as i32;
                if let Ok(gpu) = s.hint(id(m), h, now()) {
                    power_hint(h, gpu);
                }
            }
            3 => _ = s.mode(id(m), m[3] as u32 as i32, (m[3] >> 32) as u8 != 0, now()),
            4 => {
                let run = msgs[i..].iter().take_while(|n| n[2] as u8 == 4 && id(n) == id(m)).count();
                let d: Vec<i64> = msgs[i - 1..i + run].iter().map(|n| n[3] as i64).collect();
                i += run;
                _ = s.report(id(m), &d, true, now());
            }
            _ => {}
        }
    }
}

impl Channels {
    pub fn new(sessions: Arc<Sessions>, create: fn(usize) -> i32) -> Self {
        Self { groups: Mutex::default(), create, sessions }
    }

    /// Panggil `f` dengan saluran (baharu atau sedia ada) app ini dan nombor slotnya.
    pub fn open<T>(&self, tgid: i32, uid: i32, power_hint: fn(i32, bool), f: impl FnOnce(&Channel, &Group, usize) -> T) -> Option<T> {
        let mut groups = self.groups.lock().unwrap();
        for g in groups.iter() {
            let s = g.slots.lock().unwrap();
            if let Some((i, c)) = s.iter().enumerate().find_map(|(i, c)| c.as_ref().filter(|c| (c.tgid, c.uid) == (tgid, uid)).map(|c| (i, c))) {
                return Some(f(c, g, i));
            }
        }
        let c = Channel { tgid, uid, queue: Shared::new(RING, self.create)? };
        let g = match groups.iter().find(|g| g.slots.lock().unwrap().iter().any(Option::is_none)) {
            Some(g) => g.clone(),
            None => {
                let g = Arc::new(Group { flag: Shared::new(1, self.create)?, slots: Mutex::default() });
                let (t, s) = (g.clone(), self.sessions.clone());
                std::thread::Builder::new().name("adpf-fmq".into()).spawn(move || t.run(&s, power_hint)).ok()?;
                groups.push(g.clone());
                g
            }
        };
        let mut s = g.slots.lock().unwrap();
        let i = s.iter().position(Option::is_none)?;
        Some(f(s[i].insert(c), &g, i))
    }

    pub fn close(&self, tgid: i32, uid: i32) {
        for g in self.groups.lock().unwrap().iter() {
            for c in g.slots.lock().unwrap().iter_mut() {
                c.take_if(|c| (c.tgid, c.uid) == (tgid, uid));
            }
        }
    }
}

impl Group {
    fn run(&self, s: &Sessions, power_hint: fn(i32, bool)) {
        let mut blocked = HashSet::new();
        loop {
            let ready = wait(self.flag.flag(1), WRITE_BITS);
            let slots = self.slots.lock().unwrap();
            for i in (0..SLOTS).filter(|i| ready >> i & 1 == 1) {
                let Some(c) = &slots[i] else { continue };
                if blocked.contains(&c.uid) {
                    continue;
                }
                match c.drain() {
                    Some(m) if m.is_empty() => {}
                    Some(m) => {
                        wake(self.flag.flag(1), 1 << (i + 16));
                        deliver(s, &m, &power_hint);
                    }
                    // app merosakkan penunjuk barisannya: jangan layan lagi
                    None => _ = blocked.insert(c.uid),
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::config::Config;
    use std::time::{Duration, Instant};

    fn memfd(n: usize) -> i32 {
        unsafe {
            let fd = libc::memfd_create(c"q".as_ptr(), 0);
            libc::ftruncate(fd, n as _);
            fd
        }
    }

    #[test]
    fn saluran() {
        assert_eq!(offsets(RING), [(0, 8), (8, 8), (16, 4864), (4880, 4)]);
        assert_eq!(offsets(1)[3], (24, 4));
        let cfg = Config::parse(include_str!("../powerhint-lancelot.json")).unwrap().adpf.unwrap();
        let s = Arc::new(Sessions::new(cfg, |_, _, _| 0));
        let ch = Channels::new(s.clone(), memfd);
        let id = s.create(1, 2, vec![9], 16_000_000, 2, now()).unwrap();
        let send = |msgs: &[(u64, u64)]| {
            ch.open(1, 2, |_, _| (), |c, g, i| {
                assert_eq!(i, 0);
                let w = c.queue.u64(8);
                for (tag, v) in msgs {
                    let n = (w.load(Relaxed) / QUANTUM as u64) as usize % COUNT;
                    for (k, x) in [(0, id as u64), (2, *tag), (3, *v)] {
                        unsafe { c.queue.ptr.add(16 + n * QUANTUM + k * 8).cast::<u64>().write_volatile(x) };
                    }
                    w.fetch_add(QUANTUM as u64, Release);
                }
                (g.flag.fd, wake(g.flag.flag(1), 1))
            })
            .unwrap()
        };
        let wait_for = |want: &str| {
            let t = Instant::now();
            loop {
                let mut d = String::new();
                s.dump(&mut d);
                if d.contains(want) {
                    return;
                }
                assert!(t.elapsed() < Duration::from_secs(5), "{want} tiada dalam:\n{d}");
                std::thread::sleep(Duration::from_millis(2));
            }
        };
        // lebih banyak daripada kapasiti barisan: mesti berpusing dengan betul
        for n in 1..=50 {
            send(&[(1, 8_000_000), (4, 9_000_000), (4, 30_000_000), (2, 1), (4, 9_000_000)]);
            wait_for(&format!("fmq {}\n", n * 2));
        }
        wait_for("sasaran 8000000 ");
        // penunjuk rosak: diabaikan, tiada ranap
        ch.open(1, 2, |_, _| (), |c, g, _| {
            c.queue.u64(8).store(7, Release);
            wake(g.flag.flag(1), 1)
        });
        std::thread::sleep(Duration::from_millis(50));
        wait_for("fmq 100\n");
        ch.close(1, 2);
        for t in 0..40 {
            assert!(ch.open(t, 3, |_, _| (), |_, _, i| i < SLOTS).unwrap());
        }
        assert_eq!(ch.groups.lock().unwrap().len(), 3);
    }
}
