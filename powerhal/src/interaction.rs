//! Boost sentuh: INTERACTION bermula pada sentuhan dan tamat bila paparan melahu (idle_state) atau
//! selepas had masa. Tanpa nod idle_state, tempoh tetap dipakai.
use crate::hints::Hints;
use crate::now;
use std::ffi::CStr;
use std::sync::{Arc, Condvar, Mutex};

const IDLE: [&CStr; 3] = [
    c"/sys/class/drm/card0/device/idle_state",
    c"/sys/class/graphics/fb0/idle_state",
    c"/sys/class/graphics/fb0/device/idle_state",
];

#[derive(Clone, Copy, PartialEq)]
enum State {
    Idle,
    Boost,
    Waiting,
}

pub struct Limits {
    pub idle_support: bool,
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
    /// (idle_state, eventfd), None = tiada nod
    fds: Option<(i32, i32)>,
    inner: Mutex<Inner>,
    wake: Condvar,
}

impl Interaction {
    pub fn new(hints: Arc<Hints>, lim: Limits) -> Arc<Self> {
        // SAFETY: laluan C yang sah; hasil disemak.
        let fds = lim.idle_support.then(|| unsafe {
            let idle = IDLE.iter().map(|p| libc::open(p.as_ptr(), libc::O_RDONLY | libc::O_CLOEXEC)).find(|f| *f >= 0)?;
            let ev = libc::eventfd(0, libc::EFD_NONBLOCK | libc::EFD_CLOEXEC);
            (ev >= 0).then_some((idle, ev))
        });
        let s = Arc::new(Self {
            hints,
            lim,
            fds: fds.flatten(),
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
        if n > 0 && !b.starts_with(b"idle") {
            libc::poll(p.as_mut_ptr(), 2, ms as i32);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::config::Config;

    #[test]
    fn tempoh() {
        let h = Arc::new(Hints::new(Config::parse(include_str!("../powerhint-lancelot.json")).unwrap(), |_, _| true, |_| ()));
        let lim = Limits { idle_support: false, wait_ms: 100, min_ms: 1400, max_ms: 5650, offset_ms: 650 };
        let i = Interaction::new(h, lim);
        assert_eq!([0, 700, 751, 4999, 5001, -1, -651].map(|d| i.duration(d)), [1400, 1400, 1401, 5649, 5650, 1400, 5650]);
    }
}
