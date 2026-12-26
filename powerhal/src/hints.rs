//! Hint -> nod sysfs/property. Permintaan masuk barisan; satu thread sahaja menulis nod.
use crate::config::{Action, Config, Follow, NodeCfg};
use crate::now;
use std::collections::{HashMap, HashSet};
use std::fmt::Write;
use std::io::Write as _;
use std::sync::{Condvar, Mutex};
use std::time::Duration;

const MS: i64 = 1_000_000;

struct Node {
    cfg: NodeCfg,
    /// Untuk setiap nilai: hint -> masa tamat (ns)
    req: Vec<HashMap<String, i64>>,
    current: usize,
    reset: bool,
}

struct Job {
    hint: String,
    cancel: bool,
    actions: Vec<Action>,
    at: i64,
}

pub struct Hints {
    pub cfg: Config,
    masks: Mutex<HashMap<String, HashSet<String>>>,
    queue: Mutex<Vec<Job>>,
    wake: Condvar,
    nodes: Mutex<Vec<Node>>,
    counts: Mutex<HashMap<String, u32>>,
    set_prop: fn(&str, &str) -> bool,
    log: fn(&str),
}

impl Node {
    /// Tulis nod bila nilai berubah. Pulang ms sehingga perlu dikemas kini semula.
    fn update(&mut self, now: i64, set_prop: fn(&str, &str) -> bool, log: Option<fn(&str)>) -> i64 {
        let (mut want, mut wait) = (self.cfg.default, i64::MAX);
        // indeks terendah yang masih diminta menang
        for (i, r) in self.req.iter_mut().enumerate() {
            r.retain(|_, end| end.saturating_sub(now) / MS > 0);
            if let Some(end) = r.values().min() {
                (want, wait) = (i, end.saturating_sub(now) / MS);
                break;
            }
        }
        if want == self.current && !self.reset {
            return wait;
        }
        let v = &self.cfg.values[want];
        let mut ok = true;
        for p in &self.cfg.paths {
            let done = if self.cfg.property {
                set_prop(p, v)
            } else {
                std::fs::OpenOptions::new().write(true).truncate(true).open(p).and_then(|mut f| f.write_all(v.as_bytes())).is_ok()
            };
            if !done {
                ok = false;
                if let Some(log) = log {
                    log(&format!("gagal menulis {p} = {v}"));
                }
            }
        }
        if ok {
            (self.current, self.reset) = (want, false);
            wait
        } else {
            wait.min(500)
        }
    }
}

impl Hints {
    pub fn new(mut cfg: Config, set_prop: fn(&str, &str) -> bool, log: fn(&str)) -> Self {
        let nodes = std::mem::take(&mut cfg.nodes)
            .into_iter()
            .map(|c| Node { req: vec![HashMap::new(); c.values.len()], current: c.default, reset: c.reset, cfg: c })
            .collect();
        Self {
            cfg,
            masks: Mutex::default(),
            queue: Mutex::default(),
            wake: Condvar::new(),
            nodes: Mutex::new(nodes),
            counts: Mutex::default(),
            set_prop,
            log,
        }
    }

    /// `ms`: gantikan tempoh dalam konfigurasi.
    pub fn start(&self, name: &str, ms: Option<u64>) -> bool {
        let Some(h) = self.cfg.hints.get(name) else { return false };
        if self.masks.lock().unwrap().get(name).is_some_and(|m| !m.is_empty()) {
            return false;
        }
        let actions = h.actions.iter().map(|a| Action { ms: ms.unwrap_or(a.ms), ..*a }).collect();
        self.push(name, false, actions);
        *self.counts.lock().unwrap().entry(name.into()).or_default() += 1;
        for (f, n) in &h.follow {
            match f {
                Follow::Do => _ = self.start(n, None),
                Follow::End => _ = self.end(n),
                Follow::Mask => _ = self.masks.lock().unwrap().entry(n.clone()).or_default().insert(name.into()),
            }
        }
        true
    }

    pub fn end(&self, name: &str) -> bool {
        let Some(h) = self.cfg.hints.get(name) else { return false };
        self.push(name, true, h.actions.clone());
        for (_, n) in h.follow.iter().filter(|(f, _)| *f == Follow::Mask) {
            if let Some(m) = self.masks.lock().unwrap().get_mut(n) {
                m.remove(name);
            }
        }
        true
    }

    fn push(&self, hint: &str, cancel: bool, actions: Vec<Action>) {
        self.queue.lock().unwrap().push(Job { hint: hint.into(), cancel, actions, at: now() });
        self.wake.notify_one();
    }

    /// Laksanakan semua kerja menunggu dan kemas kini nod. Pulang ms sehingga giliran seterusnya.
    /// (HAL C++ menulis nod selepas setiap kerja; di sini sekali sahaja, keadaan akhir sama.)
    pub fn step(&self, now: i64) -> i64 {
        let jobs = std::mem::take(&mut *self.queue.lock().unwrap());
        let mut nodes = self.nodes.lock().unwrap();
        for j in jobs {
            for a in &j.actions {
                let n = &mut nodes[a.node];
                if j.cancel {
                    n.req.iter_mut().for_each(|r| _ = r.remove(&j.hint));
                } else {
                    let end = if a.ms == 0 { i64::MAX } else { j.at.saturating_add((a.ms as i64).saturating_mul(MS)) };
                    let e = n.req[a.value].entry(j.hint.clone()).or_insert(end);
                    *e = end.max(*e);
                }
            }
        }
        // Dua pusingan: min tidak boleh ditulis selagi max nod lain masih di bawahnya
        for n in nodes.iter_mut() {
            n.update(now, self.set_prop, None);
        }
        nodes.iter_mut().map(|n| n.update(now, self.set_prop, Some(self.log))).min().unwrap_or(i64::MAX)
    }

    pub fn run(&self) -> ! {
        loop {
            let wait = self.step(now());
            let q = self.queue.lock().unwrap();
            if q.is_empty() {
                // had sehari: Condvar tidak menerima tempoh tak terhingga
                drop(self.wake.wait_timeout(q, Duration::from_millis(wait.clamp(1, 86_400_000) as u64)));
            }
        }
    }

    pub fn dump(&self, out: &mut String) {
        for n in self.nodes.lock().unwrap().iter() {
            let req: Vec<_> = n.req.iter().zip(&n.cfg.values).flat_map(|(r, v)| r.keys().map(move |k| format!("{k}={v}"))).collect();
            _ = writeln!(out, "nod {} = {} [{}]", n.cfg.name, n.cfg.values[n.current], req.join(" "));
        }
        let counts = self.counts.lock().unwrap();
        let mut c: Vec<_> = counts.iter().collect();
        c.sort();
        for (k, v) in c {
            _ = writeln!(out, "hint {k} x{v}");
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs;

    #[test]
    fn nod_ikut_hint() {
        let d = std::env::temp_dir().join(format!("powerhal-{}", std::process::id()));
        fs::create_dir_all(&d).unwrap();
        let (a, b) = (d.join("a"), d.join("b"));
        fs::write(&a, "x").unwrap();
        fs::write(&b, "x").unwrap();
        let cfg = format!(
            r#"{{"Nodes":[{{"Name":"A","Path":"{}","Values":["9","5","1"],"ResetOnInit":true}},
            {{"Name":"B","Path":"{}","Values":["7","0"]}}],
            "Actions":[{{"PowerHint":"L","Node":"A","Value":"9","Duration":100}},
            {{"PowerHint":"I","Node":"A","Value":"5","Duration":0}},{{"PowerHint":"I","Node":"B","Value":"7","Duration":0}},
            {{"PowerHint":"E","Type":"EndHint","Value":"I"}},{{"PowerHint":"M","Type":"MaskHint","Value":"L"}}]}}"#,
            a.display(),
            b.display()
        );
        let h = Hints::new(Config::parse(&cfg).unwrap(), |_, _| true, |_| ());
        let is = |x: &str, y: &str| assert_eq!((fs::read_to_string(&a).unwrap(), fs::read_to_string(&b).unwrap()), (x.into(), y.into()));
        assert_eq!(h.step(now()), i64::MAX);
        is("1", "x"); // hanya ResetOnInit ditulis semasa mula
        assert!(h.start("I", None) && h.start("L", None) && !h.start("tiada", None));
        let t = now();
        assert!((1..=100).contains(&h.step(t)));
        is("9", "7"); // indeks rendah menang
        assert!(h.step(t + 200 * MS) > 1 << 40);
        is("5", "7"); // L tamat, I kekal
        h.start("E", None);
        h.step(now());
        is("1", "0");
        h.start("M", None);
        assert!(!h.start("L", None));
        h.end("M");
        assert!(h.start("L", Some(5000)));
        assert!(h.step(now()) > 4000);
        fs::remove_file(&b).unwrap();
        h.start("I", None);
        assert_eq!(h.step(now()), 500); // gagal tulis: cuba semula
        fs::remove_dir_all(&d).unwrap();
    }

    #[test]
    fn konfigurasi_asing_ditolak() {
        let ok = r#"{"Nodes":[{"Name":"A","Path":"/a","Values":["1","0"]}],"Actions":[{"PowerHint":"L","Node":"A","Value":"1","Duration":0}]}"#;
        assert!(Config::parse(ok).is_ok());
        for (a, b) in [
            (r#""Path""#, r#""HoldFd":true,"Path""#),
            (r#""Values":["1","0"]"#, r#""Type":"Event","Values":["1","0"]"#),
            (r#""Value":"1""#, r#""Value":"3""#),
            (r#""Duration":0"#, r#""Duration":0,"EnableFlag":"x""#),
            (r#"{"Nodes""#, r#"{"OtherConfigs":{},"Nodes""#),
            (r#""0"]"#, r#""0"],"DefaultIndex":2"#),
        ] {
            assert!(Config::parse(&ok.replacen(a, b, 1)).is_err(), "{b}");
        }
        let ring = ok.replace(r#""Duration":0}"#, r#""Duration":0},{"PowerHint":"L","Type":"DoHint","Value":"X"},{"PowerHint":"X","Type":"DoHint","Value":"L"}"#);
        assert!(Config::parse(&ring).is_err());
    }
}
