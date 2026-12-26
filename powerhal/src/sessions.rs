//! Sesi ADPF: masa kerja setiap frame -> PID -> undi -> uclamp thread.
//!
//! Semua operasi menerima `now` (ns, CLOCK_MONOTONIC) supaya boleh diuji tanpa menunggu.
use crate::config::Adpf;
use std::cmp::Reverse;
use std::collections::{BTreeMap, BinaryHeap, HashMap};
use std::fmt::Write;
use std::sync::{Condvar, Mutex};
use std::time::Duration;

pub const UCLAMP_MAX: i32 = 1024;
const TAG_SURFACEFLINGER: i32 = 1;
const TAG_SYSUI: i32 = 5;

/// Jenis undi (AdpfVoteType). Undi GPU hanya memegang masa: lancelot tiada nod kapasiti GPU.
#[derive(Clone, Copy)]
pub enum Kind {
    Default,
    LoadUp,
    LoadReset,
    LoadResume,
    GpuLoadUp,
}

#[derive(Clone, Copy)]
struct Vote {
    on: bool,
    start: i64,
    dur: i64,
    min: i32,
}

impl Vote {
    fn end(&self) -> i64 {
        self.start.saturating_add(self.dur)
    }
}

#[derive(Debug, PartialEq)]
pub enum Fail {
    State,
    Argument,
}
type Res<T = ()> = Result<T, Fail>;

struct Session {
    tgid: i32,
    uid: i32,
    tag: i32,
    target: i64,
    /// Thread yang diminta klien, dan yang sedang dipautkan (kosong semasa jeda, tolak thread mati)
    threads: Vec<i32>,
    tids: Vec<i32>,
    /// `active`: keadaan klien. `live`: undinya dikira (dimatikan sekejap semasa thread ditukar)
    active: bool,
    live: bool,
    efficient: bool,
    votes: [Option<Vote>; 5],
    min: i32,
    integral: i64,
    previous: i64,
    updated: i64,
    reports: u64,
}

#[derive(Default)]
struct State {
    next: i64,
    sessions: BTreeMap<i64, Session>,
    tasks: HashMap<i32, Vec<i64>>,
    timers: BinaryHeap<Reverse<(i64, i64, usize)>>,
    /// Jumlah laporan melalui binder dan FMQ (dump)
    pub reports: [u64; 2],
}

pub struct Sessions {
    pub cfg: Adpf,
    state: Mutex<State>,
    wake: Condvar,
    /// (tid, uclamp.min, uclamp.max) -> errno
    set: fn(i32, i32, i32) -> i32,
}

/// Pengawal PID (convertWorkDurationToBoostByPid): pulang perubahan uclamp.min.
pub fn pid(c: &Adpf, target: i64, integral: &mut i64, previous: &mut i64, actual: &[i64]) -> i64 {
    let len = actual.len() as i64;
    let [p0, i0, d0] = c.window.map(|w| if w == 0 || w > len as u64 { 0 } else { len - w as i64 });
    let dt = target / 100_000;
    let (mut err, mut der) = (0i64, 0i64);
    for i in p0.min(i0).min(d0)..len {
        let e = actual[i as usize].wrapping_sub(target) / 100_000;
        if i >= d0 {
            der = der.wrapping_add(e.wrapping_sub(*previous));
        }
        if i >= p0 {
            err = err.wrapping_add(e);
        }
        if i >= i0 {
            *integral = integral.wrapping_add(e.wrapping_mul(dt)).min(c.i_high).max(c.i_low);
        }
        *previous = e;
    }
    let p = ((if err > 0 { c.po } else { c.pu }) * err as f64 / (len - p0) as f64) as i64;
    let i = (c.i * *integral as f64) as i64;
    let d = ((if der > 0 { c.d_o } else { c.du }) * der as f64 / dt as f64 / (len - d0) as f64) as i64;
    p.wrapping_add(i).wrapping_add(d)
}

fn scale(ns: i64, by: f64) -> i64 {
    (ns as f64 * by) as i64
}

impl State {
    fn get(&mut self, id: i64) -> Res<&mut Session> {
        self.sessions.get_mut(&id).ok_or(Fail::State)
    }

    fn apply(&mut self, s: &Sessions, id: i64, now: i64) {
        if !s.cfg.uclamp_on {
            return;
        }
        let Some(tids) = self.sessions.get(&id).map(|x| x.tids.clone()) else { return };
        let mut dead = false;
        for (n, &tid) in tids.iter().enumerate() {
            // undi tertinggi antara semua sesi hidup yang memegang thread ini
            let min = self.tasks.get(&tid).into_iter().flatten()
                .filter_map(|i| self.sessions.get(i))
                .filter(|x| x.live)
                .flat_map(|x| x.votes.iter().flatten())
                .filter(|v| v.on && v.start <= now && v.end() >= now)
                .map(|v| v.min)
                .fold(0, i32::max);
            if (s.set)(tid, min.min(UCLAMP_MAX), UCLAMP_MAX) == libc::ESRCH {
                self.unlink(id, tid);
                self.sessions.get_mut(&id).unwrap().tids[n] = 0;
                dead = true;
            }
        }
        if dead {
            self.sessions.get_mut(&id).unwrap().tids.retain(|t| *t != 0);
        }
    }

    fn unlink(&mut self, id: i64, tid: i32) {
        if let Some(l) = self.tasks.get_mut(&tid) {
            if let Some(i) = l.iter().position(|x| *x == id) {
                l.remove(i);
            }
            if l.is_empty() {
                self.tasks.remove(&tid);
            }
        }
    }

    fn vote(&mut self, s: &Sessions, id: i64, k: Kind, min: i32, now: i64, dur: i64) {
        let Some(x) = self.sessions.get_mut(&id) else { return };
        let (slot, end) = (&mut x.votes[k as usize], now.saturating_add(dur));
        // satu pemasa setiap undi: ia menjadualkan dirinya semula jika undi dipanjangkan
        if slot.is_none_or(|v| !v.on || end < v.end()) {
            if self.timers.peek().is_none_or(|t| end < t.0 .0) {
                s.wake.notify_one();
            }
            self.timers.push(Reverse((end, id, k as usize)));
        }
        *slot = Some(Vote { on: true, start: now, dur, min });
        if !matches!(k, Kind::GpuLoadUp) {
            self.apply(s, id, now);
        }
    }

    fn set_min(&mut self, s: &Sessions, id: i64, min: i32, now: i64) {
        let Some(x) = self.sessions.get_mut(&id) else { return };
        x.min = min;
        let dur = scale(x.target, s.cfg.stale_factor).max(s.cfg.rate_ns.saturating_mul(2));
        self.vote(s, id, Kind::Default, min, now, dur);
    }

    fn live(&mut self, s: &Sessions, id: i64, on: bool, now: i64) {
        if let Some(x) = self.sessions.get_mut(&id) {
            x.live = on;
            self.apply(s, id, now);
        }
    }

    fn link(&mut self, s: &Sessions, id: i64, tids: Vec<i32>, now: i64) {
        let Some(was) = self.sessions.get(&id).map(|x| x.live) else { return };
        self.live(s, id, false, now); // lepaskan thread lama
        for t in std::mem::take(&mut self.sessions.get_mut(&id).unwrap().tids) {
            self.unlink(id, t);
        }
        for t in &tids {
            self.tasks.entry(*t).or_default().push(id);
        }
        self.sessions.get_mut(&id).unwrap().tids = tids;
        self.live(s, id, was, now);
    }

    fn fire(&mut self, s: &Sessions, now: i64) {
        while let Some(&Reverse((at, id, k))) = self.timers.peek() {
            if at > now {
                break;
            }
            self.timers.pop();
            let Some(v) = self.sessions.get_mut(&id).and_then(|x| x.votes[k].as_mut()).filter(|v| v.on) else { continue };
            if v.end() <= now {
                v.on = false;
                self.apply(s, id, now);
            } else {
                let end = v.end();
                self.timers.push(Reverse((end, id, k)));
            }
        }
    }
}

impl Sessions {
    pub fn new(cfg: Adpf, set: fn(i32, i32, i32) -> i32) -> Self {
        Self { cfg, state: Mutex::default(), wake: Condvar::new(), set }
    }

    fn with<T>(&self, f: impl FnOnce(&mut State) -> T) -> T {
        f(&mut self.state.lock().unwrap())
    }

    pub fn create(&self, tgid: i32, uid: i32, threads: Vec<i32>, target: i64, tag: i32, now: i64) -> Res<i64> {
        if threads.is_empty() {
            return Err(Fail::Argument);
        }
        self.with(|st| {
            st.next += 1;
            let id = st.next;
            st.sessions.insert(id, Session {
                tgid, uid, tag, target, threads: threads.clone(), tids: Vec::new(), active: true, live: true,
                efficient: false, votes: [None; 5], min: 0, integral: 0, previous: 0, updated: now, reports: 0,
            });
            st.link(self, id, threads, now);
            st.vote(self, id, Kind::LoadReset, self.cfg.min_load_reset, now, (target as f64 * self.cfg.stale_factor / 2.0) as i64);
            st.vote(self, id, Kind::Default, self.cfg.min_init, now, target);
            Ok(id)
        })
    }

    pub fn close(&self, id: i64, now: i64) -> Res {
        self.with(|st| {
            st.get(id)?;
            st.live(self, id, false, now);
            for t in st.sessions.remove(&id).unwrap().tids {
                st.unlink(id, t);
            }
            Ok(())
        })
    }

    pub fn pause(&self, id: i64, now: i64) -> Res {
        self.with(|st| {
            let x = st.get(id)?;
            if !std::mem::replace(&mut x.active, false) {
                return Err(Fail::State);
            }
            st.live(self, id, false, now);
            st.link(self, id, Vec::new(), now);
            Ok(())
        })
    }

    pub fn resume(&self, id: i64, now: i64) -> Res {
        self.with(|st| {
            let x = st.get(id)?;
            if std::mem::replace(&mut x.active, true) {
                return Err(Fail::State);
            }
            let t = x.threads.clone();
            st.link(self, id, t, now);
            st.live(self, id, true, now);
            Ok(())
        })
    }

    pub fn target(&self, id: i64, ns: i64) -> Res {
        self.with(|st| {
            let x = st.get(id)?;
            if ns <= 0 {
                return Err(Fail::Argument);
            }
            x.target = scale(ns, self.cfg.target_factor);
            if let Some(v) = &mut x.votes[Kind::Default as usize] {
                v.dur = x.target;
            }
            Ok(())
        })
    }

    pub fn threads(&self, id: i64, tids: Vec<i32>, now: i64) -> Res {
        self.with(|st| {
            let x = st.get(id)?;
            if tids.is_empty() {
                return Err(Fail::Argument);
            }
            x.threads.clone_from(&tids);
            st.link(self, id, tids, now);
            st.set_min(self, id, self.cfg.min_init, now);
            Ok(())
        })
    }

    pub fn report(&self, id: i64, actual: &[i64], fmq: bool, now: i64) -> Res {
        self.with(|st| {
            st.reports[fmq as usize] += 1;
            let x = st.get(id)?;
            if x.target == 0 || (!actual.is_empty() && !x.active) {
                return Err(Fail::State);
            }
            if actual.is_empty() {
                return Err(Fail::Argument);
            }
            (x.updated, x.reports) = (now, x.reports + 1);
            for k in [Kind::LoadUp, Kind::LoadReset, Kind::LoadResume, Kind::GpuLoadUp] {
                if let Some(v) = &mut x.votes[k as usize] {
                    v.on = false;
                }
            }
            let c = &self.cfg;
            let min = if c.pid_on {
                let out = pid(c, x.target, &mut x.integral, &mut x.previous, actual);
                x.min.wrapping_add(out as i32).min(c.min_high).max(c.min_low)
            } else {
                c.min_high
            };
            st.set_min(self, id, min, now);
            Ok(())
        })
    }

    /// Pulang true jika EXPENSIVE_RENDERING juga perlu: GPU_LOAD_UP dari SurfaceFlinger atau SysUI.
    pub fn hint(&self, id: i64, hint: i32, now: i64) -> Res<bool> {
        self.with(|st| {
            let c = &self.cfg;
            let x = st.get(id)?;
            if x.target == 0 {
                return Err(Fail::State);
            }
            let (tag, target, min) = (x.tag, x.target, x.min);
            let half = (target as f64 * c.stale_factor / 2.0) as i64;
            match hint {
                0 => {
                    st.set_min(self, id, min, now);
                    st.vote(self, id, Kind::LoadUp, c.min_load_up, now, target.saturating_mul(2));
                }
                1 => st.set_min(self, id, c.min_low, now),
                2 => {
                    x.min = min.max(c.min_init);
                    st.vote(self, id, Kind::LoadReset, c.min_load_reset, now, half);
                }
                3 => st.vote(self, id, Kind::LoadResume, min, now, half),
                4 => st.efficient(self, id, true, now),
                5 => st.vote(self, id, Kind::GpuLoadUp, 0, now, target),
                6..=9 => {}
                _ => return Err(Fail::Argument),
            }
            st.get(id)?.updated = now;
            Ok(hint == 5 && [TAG_SURFACEFLINGER, TAG_SYSUI].contains(&tag))
        })
    }

    pub fn mode(&self, id: i64, mode: i32, on: bool, now: i64) -> Res {
        self.with(|st| {
            st.get(id)?;
            if mode != 0 {
                return Err(Fail::Argument);
            }
            st.efficient(self, id, on, now);
            st.get(id)?.updated = now;
            Ok(())
        })
    }

    /// Matikan undi yang sudah tamat.
    pub fn expire(&self, now: i64) {
        self.with(|st| st.fire(self, now));
    }

    pub fn run(&self) -> ! {
        let mut st = self.state.lock().unwrap();
        loop {
            let now = crate::now();
            st.fire(self, now);
            let wait = st.timers.peek().map_or(86_400_000_000_000, |t| t.0 .0 - now).clamp(1, 86_400_000_000_000);
            st = self.wake.wait_timeout(st, Duration::from_nanos(wait as u64)).unwrap().0;
        }
    }

    pub fn dump(&self, out: &mut String) {
        self.with(|st| {
            _ = writeln!(out, "sesi dibuat {} hidup {} laporan binder {} fmq {}", st.next, st.sessions.len(), st.reports[0], st.reports[1]);
            for (id, x) in &st.sessions {
                _ = writeln!(out, "sesi {id} tgid {} uid {} tag {} sasaran {} min {} aktif {} laporan {} thread {:?}",
                    x.tgid, x.uid, x.tag, x.target, x.min, x.active, x.reports, x.tids);
            }
        });
    }
}

impl State {
    /// Tiada UclampMax_Efficient* dalam konfigurasi: mod ini hanya mengira semula uclamp.
    fn efficient(&mut self, s: &Sessions, id: i64, on: bool, now: i64) {
        if let Some(x) = self.sessions.get_mut(&id) {
            if std::mem::replace(&mut x.efficient, on) != on {
                self.apply(s, id, now);
            }
        }
    }
}
