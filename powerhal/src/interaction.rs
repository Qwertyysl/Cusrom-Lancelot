//! Boost sentuh: INTERACTION bermula pada sentuhan dan tamat bila paparan melahu (idle_state) atau
//! selepas had masa. Tanpa nod idle_state, tempoh tetap dipakai.
use crate::hints::Hints;
use crate::now;
use std::ffi::CStr;
use std::sync::{Arc, Condvar, Mutex};

/// mt6768 mencipta nod ini pada fb0 (mtkfb_idle_state.c).
const IDLE: [&CStr; 3] = [
    c"/sys/class/drm/card0/device/idle_state",
    c"/sys/class/graphics/fb0/idle_state",
    c"/sys/class/graphics/fb0/device/idle_state",
];

fn open(p: &CStr) -> Option<i32> {
    // SAFETY: laluan C yang sah.
    Some(unsafe { libc::open(p.as_ptr(), libc::O_RDONLY | libc::O_CLOEXEC) }).filter(|f| *f >= 0)
}

/// Nod idle_state pertama yang boleh dibuka; `test` menggantikannya semasa ujian.
pub fn idle_node(test: Option<&CStr>) -> Option<i32> {
    test.map_or_else(|| IDLE.iter().find_map(|p| open(p)), open)
}

#[derive(Clone, Copy, PartialEq)]
enum State {
    Idle,
    Boost,
    Waiting,
}

pub struct Limits {
    pub wait_ms: u32,
    pub min_ms: u32,
    pub max_ms: u32,
    pub offset_ms: u32,
}

struct Inner {
    state: State,
    ms: u32,
    at: i64,
}

pub struct Interaction {
    hints: Arc<Hints>,
    lim: Limits,
    /// (idle_state, eventfd), None = tiada nod: tempoh tetap
    fds: Option<(i32, i32)>,
    inner: Mutex<Inner>,
    wake: Condvar,
}

impl Interaction {
    /// `idle`: fd nod idle_state (`idle_node`), None = tempoh tetap.
    pub fn new(hints: Arc<Hints>, lim: Limits, idle: Option<i32>) -> Arc<Self> {
        let fds = idle.and_then(|f| {
            // SAFETY: tiada prasyarat; hasil disemak.
            let ev = unsafe { libc::eventfd(0, libc::EFD_NONBLOCK | libc::EFD_CLOEXEC) };
            (ev >= 0).then_some((f, ev))
        });
        let s = Arc::new(Self {
            hints,
            lim,
            fds,
            inner: Mutex::new(Inner { state: State::Idle, ms: 0, at: 0 }),
            wake: Condvar::new(),
        });
        if let Some(f) = s.fds {
            let t = s.clone();
            std::thread::Builder::new().name("DispIdle".into()).spawn(move || t.run(f)).expect("thread DispIdle");
        }
        s
    }

    pub fn uses_idle(&self) -> bool {
        self.fds.is_some()
    }

    fn duration(&self, ms: i32) -> u32 {
        // tempoh negatif membalut ke nilai besar, sama seperti HAL C++: had maksimum
        (ms as u32).wrapping_add(self.lim.offset_ms).max(self.lim.min_ms).min(self.lim.max_ms)
    }

    pub fn acquire(&self, ms: i32) {
        let ms = self.duration(ms);
        let Some((_, ev)) = self.fds else {
            self.hints.start("INTERACTION", Some(ms as u64));
            return;
        };
        let mut s = self.inner.lock().unwrap();
        let t = now();
        // boost semasa sudah meliputi permintaan ini
        if s.state != State::Idle && ms <= s.ms && (t - s.at) / 1_000_000 <= (s.ms - ms) as i64 {
            return;
        }
        (s.at, s.ms) = (t, ms);
        match s.state {
            // SAFETY: eventfd hidup selama proses; tulis 8 bait.
            State::Waiting => _ = unsafe { libc::write(ev, (&1u64 as *const u64).cast(), 8) },
            State::Idle => _ = self.hints.start("INTERACTION", None),
            State::Boost => {}
        }
        s.state = State::Boost;
        self.wake.notify_one();
    }

    fn run(&self, (idle, ev): (i32, i32)) {
        loop {
            let mut s = self.wake.wait_while(self.inner.lock().unwrap(), |s| s.state == State::Idle).unwrap();
            s.state = State::Waiting;
            let ms = s.ms;
            drop(s);
            wait_idle(idle, ev, self.lim.wait_ms, ms);
            let mut s = self.inner.lock().unwrap();
            if s.state == State::Waiting {
                self.hints.end("INTERACTION");
                s.state = State::Idle;
            } else {
                // SAFETY: baca 8 bait ke pembolehubah tempatan; kosongkan isyarat lama.
                unsafe { libc::read(ev, (&mut 0u64 as *mut u64).cast(), 8) };
            }
        }
    }
}

fn wait_idle(idle: i32, ev: i32, wait_ms: u32, ms: u32) {
    let mut p = [
        libc::pollfd { fd: ev, events: libc::POLLIN, revents: 0 },
        libc::pollfd { fd: idle, events: libc::POLLPRI | libc::POLLERR, revents: 0 },
    ];
    // SAFETY: `p` dan `b` hidup sepanjang panggilan, saiz tepat.
    unsafe {
        if libc::poll(p.as_mut_ptr(), 1, wait_ms as i32) != 0 {
            return;
        }
        let mut b = [0u8; 64];
        let n = libc::pread(idle, b.as_mut_ptr().cast(), b.len(), 0);
        if n != 0 && !b.starts_with(b"idle") {
            libc::poll(p.as_mut_ptr(), 2, ms as i32);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::config::Config;
    use std::time::{Duration, Instant};

    static PROP: Mutex<Vec<String>> = Mutex::new(Vec::new());
    const CFG: &str = r#"{"Nodes":[{"Name":"P","Type":"Property","Path":"p","Values":["mula","tamat"]}],
        "Actions":[{"PowerHint":"INTERACTION","Node":"P","Value":"mula","Duration":0}]}"#;

    fn hints() -> Arc<Hints> {
        let set = |_: &str, v: &str| {
            PROP.lock().unwrap().push(v.into());
            true
        };
        let h = Arc::new(Hints::new(Config::parse(CFG).unwrap(), set, |_| ()));
        let r = h.clone();
        std::thread::spawn(move || r.run());
        h
    }

    #[test]
    fn tempoh() {
        let i = Interaction::new(hints(), Limits { wait_ms: 100, min_ms: 1400, max_ms: 5650, offset_ms: 650 }, None);
        assert_eq!([0, 700, 751, 4999, 5001, -1, -651].map(|d| i.duration(d)), [1400, 1400, 1401, 5649, 5650, 1400, 5650]);
    }

    /// Garis masa yang sama dijalankan pada InteractionHandler.cpp asal: 0 200 300 1300 1500 1550.
    #[test]
    fn mesin_keadaan() {
        let path = std::env::temp_dir().join(format!("idle-{}", std::process::id()));
        std::fs::write(&path, "active\n").unwrap();
        let node = idle_node(Some(&std::ffi::CString::new(path.to_str().unwrap()).unwrap()));
        let h = hints();
        let i = Interaction::new(h, Limits { wait_ms: 50, min_ms: 100, max_ms: 1000, offset_ms: 50 }, node);
        let t0 = Instant::now();
        let ms = || t0.elapsed().as_millis() as i64;
        let (mut log, mut seen) = (Vec::new(), 0);
        // (masa, tempoh diminta); 600 dilindungi oleh boost 500 lalu diabaikan
        let mut todo = vec![(0, 100), (300, 400), (500, 700), (600, 100), (1500, 400)];
        while ms() < 1800 {
            if todo.first().is_some_and(|t| t.0 <= ms()) {
                let (at, d) = todo.remove(0);
                if at == 1500 {
                    std::fs::write(&path, "idle\n").unwrap();
                }
                i.acquire(d);
            }
            let p = PROP.lock().unwrap();
            if p.len() > seen {
                assert_eq!(p[seen], ["mula", "tamat"][seen % 2]);
                seen += 1;
                log.push(ms());
            }
            drop(p);
            std::thread::sleep(Duration::from_millis(1));
        }
        std::fs::remove_file(&path).unwrap();
        assert_eq!(log.len(), 6, "{log:?}");
        for (got, want) in log.iter().zip([0, 200, 300, 1300, 1500, 1550]) {
            assert!((want - 5..want + 45).contains(got), "{log:?}");
        }
    }

    /// sysfs_notify menaikkan POLLPRI: paparan melahu menamatkan penantian sebelum had masa.
    #[test]
    fn melahu_menamatkan_boost() {
        let mut s = [0; 2];
        unsafe {
            assert_eq!(libc::socketpair(libc::AF_UNIX, libc::SOCK_STREAM, 0, s.as_mut_ptr()), 0);
            let ev = libc::eventfd(0, 0);
            let t = Instant::now();
            std::thread::spawn(move || {
                std::thread::sleep(Duration::from_millis(150));
                libc::shutdown(s[1], libc::SHUT_RDWR);
                libc::close(s[1]);
            });
            wait_idle(s[0], ev, 20, 3000);
            assert!((140..1500).contains(&t.elapsed().as_millis()), "{:?}", t.elapsed());
        }
    }
}
