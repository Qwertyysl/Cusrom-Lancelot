//! powerhint.json. Kunci yang tidak dikenali = ralat: HAL C++ mungkin melakukan sesuatu dengannya.
use serde_json::{Map, Value};
use std::collections::{HashMap, HashSet};

type Res<T> = Result<T, String>;

#[derive(Debug)]
pub struct NodeCfg {
    pub name: String,
    pub paths: Vec<String>,
    pub property: bool,
    pub values: Vec<String>,
    pub default: usize,
    pub reset: bool,
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Action {
    pub node: usize,
    pub value: usize,
    /// 0 = sehingga dibatalkan
    pub ms: u64,
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Follow {
    Do,
    End,
    Mask,
}

#[derive(Debug, Default)]
pub struct Hint {
    pub actions: Vec<Action>,
    pub follow: Vec<(Follow, String)>,
}

#[derive(Clone, Debug)]
pub struct Adpf {
    pub name: String,
    pub pid_on: bool,
    pub po: f64,
    pub pu: f64,
    pub i: f64,
    pub i_high: i64,
    pub i_low: i64,
    pub d_o: f64,
    pub du: f64,
    pub window: [u64; 3],
    pub uclamp_on: bool,
    pub min_init: i32,
    pub min_high: i32,
    pub min_low: i32,
    pub min_load_up: i32,
    pub min_load_reset: i32,
    pub rate_ns: i64,
    pub target_factor: f64,
    pub stale_factor: f64,
}

#[derive(Debug)]
pub struct Config {
    pub nodes: Vec<NodeCfg>,
    pub hints: HashMap<String, Hint>,
    pub adpf: Option<Adpf>,
}

struct Obj<'a>(&'a Map<String, Value>, String);

impl<'a> Obj<'a> {
    fn new(v: &'a Value, at: String, keys: &[&str]) -> Res<Self> {
        let m = v.as_object().ok_or(format!("{at}: bukan objek"))?;
        match m.keys().find(|k| !keys.contains(&k.as_str())) {
            Some(k) => Err(format!("{at}: kunci {k} tidak disokong")),
            None => Ok(Self(m, at)),
        }
    }
    fn opt<T>(&self, k: &str, f: impl Fn(&'a Value) -> Option<T>) -> Res<Option<T>> {
        self.0.get(k).map(|v| f(v).ok_or(format!("{}: {k} tidak sah", self.1))).transpose()
    }
    fn get<T>(&self, k: &str, f: impl Fn(&'a Value) -> Option<T>) -> Res<T> {
        self.opt(k, f)?.ok_or(format!("{}: {k} tiada", self.1))
    }
    fn name(&self, k: &str) -> Res<String> {
        self.get(k, |v| v.as_str().filter(|s| !s.is_empty()).map(String::from))
    }
}

fn strings(v: &Value) -> Option<Vec<String>> {
    v.as_array()?.iter().map(|s| s.as_str().map(String::from)).collect()
}

fn list<'a>(root: &Obj<'a>, k: &str) -> Res<&'a Vec<Value>> {
    root.get(k, Value::as_array)
}

impl Config {
    pub fn parse(text: &str) -> Res<Self> {
        let v: Value = serde_json::from_str(text).map_err(|e| e.to_string())?;
        let root = Obj::new(&v, "akar".into(), &["Nodes", "Actions", "AdpfConfig"])?;
        let nodes = nodes(list(&root, "Nodes")?)?;
        let hints = hints(list(&root, "Actions")?, &nodes)?;
        let adpf = match root.opt("AdpfConfig", Value::as_array)?.map(Vec::as_slice) {
            None | Some([]) => None,
            Some([one]) => Some(adpf(one)?),
            Some(_) => return Err("lebih satu profil AdpfConfig tidak disokong".into()),
        };
        Ok(Self { nodes, hints, adpf })
    }

    /// Hint atau profil ADPF dengan nama ini wujud.
    pub fn supports(&self, name: &str) -> bool {
        self.hints.contains_key(name) || self.adpf.as_ref().is_some_and(|a| a.name == name)
    }
}

fn nodes(list: &[Value]) -> Res<Vec<NodeCfg>> {
    let (mut out, mut names, mut paths) = (Vec::new(), HashSet::new(), HashSet::new());
    for (i, v) in list.iter().enumerate() {
        let o = Obj::new(v, format!("Nodes[{i}]"), &["Name", "Path", "Paths", "Type", "Values", "DefaultIndex", "ResetOnInit"])?;
        let name = o.name("Name")?;
        let mut p: Vec<String> = o.opt("Path", |v| v.as_str().map(String::from))?.into_iter().filter(|p| !p.is_empty()).collect();
        p.extend(o.opt("Paths", strings)?.unwrap_or_default());
        let values = o.get("Values", strings)?;
        let property = match o.opt("Type", Value::as_str)?.unwrap_or("File") {
            "File" | "" => false,
            "Property" => true,
            t => return Err(format!("{name}: Type {t} tidak disokong")),
        };
        let default = o.opt("DefaultIndex", Value::as_u64)?.map_or(values.len().wrapping_sub(1), |i| i as usize);
        if p.is_empty() || p.iter().any(|p| p.is_empty() || !paths.insert(p.clone())) || !names.insert(name.clone()) {
            return Err(format!("{name}: nama atau laluan kosong/berulang"));
        }
        if default >= values.len()
            || values.iter().collect::<HashSet<_>>().len() != values.len()
            || (!property && values.iter().any(String::is_empty))
        {
            return Err(format!("{name}: Values atau DefaultIndex tidak sah"));
        }
        out.push(NodeCfg { name, paths: p, property, values, default, reset: o.opt("ResetOnInit", Value::as_bool)?.unwrap_or(false) });
    }
    if out.is_empty() { Err("tiada Nodes".into()) } else { Ok(out) }
}

fn hints(list: &[Value], nodes: &[NodeCfg]) -> Res<HashMap<String, Hint>> {
    let mut out: HashMap<String, Hint> = HashMap::new();
    for (i, v) in list.iter().enumerate() {
        let o = Obj::new(v, format!("Actions[{i}]"), &["PowerHint", "Type", "Node", "Value", "Duration"])?;
        let name = o.name("PowerHint")?;
        if name.ends_with("_FIRST_FRAME") {
            return Err(format!("hint {name} tidak disokong"));
        }
        let hint = out.entry(name.clone()).or_default();
        let follow = match o.opt("Type", Value::as_str)?.unwrap_or("") {
            "" => None,
            "DoHint" => Some(Follow::Do),
            "EndHint" => Some(Follow::End),
            "MaskHint" => Some(Follow::Mask),
            t => return Err(format!("{name}: Type {t} tidak disokong")),
        };
        if let Some(f) = follow {
            hint.follow.push((f, o.name("Value")?));
            continue;
        }
        let (n, val) = (o.name("Node")?, o.get("Value", Value::as_str)?);
        let node = nodes.iter().position(|x| x.name == n).ok_or(format!("{name}: node {n} tiada"))?;
        let value = nodes[node].values.iter().position(|x| x == val).ok_or(format!("{name}: nilai {val} tiada dalam {n}"))?;
        if hint.actions.iter().any(|a| a.node == node) {
            return Err(format!("{name}: node {n} berulang"));
        }
        hint.actions.push(Action { node, value, ms: o.get("Duration", Value::as_u64)? });
    }
    // DoHint berantai yang berpusing akan memanggil dirinya tanpa henti
    for name in out.keys() {
        let (mut at, mut seen) = (vec![name], HashSet::new());
        while let Some(h) = at.pop().and_then(|n| out.get(n)) {
            for (f, n) in &h.follow {
                if *f == Follow::Do {
                    if n == name {
                        return Err(format!("{name}: DoHint berpusing"));
                    }
                    if seen.insert(n) {
                        at.push(n);
                    }
                }
            }
        }
    }
    if out.is_empty() { Err("tiada Actions".into()) } else { Ok(out) }
}

fn adpf(v: &Value) -> Res<Adpf> {
    const KEYS: [&str; 22] = [
        "Name", "PID_On", "PID_Po", "PID_Pu", "PID_I", "PID_I_Init", "PID_I_High", "PID_I_Low", "PID_Do", "PID_Du",
        "SamplingWindow_P", "SamplingWindow_I", "SamplingWindow_D", "UclampMin_On", "UclampMin_Init", "UclampMin_High",
        "UclampMin_Low", "UclampMin_LoadUp", "UclampMin_LoadReset", "ReportingRateLimitNs", "TargetTimeFactor", "StaleTimeFactor",
    ];
    let o = Obj::new(v, "AdpfConfig".into(), &KEYS)?;
    let int = |k| o.get(k, Value::as_i64);
    let num = |k| o.get(k, Value::as_f64);
    let clamp = |v: &Value| v.as_u64().filter(|v| *v <= 1024).map(|v| v as i32);
    let i = num("PID_I")?;
    // getPidIHighDivI / getPidILowDivI
    let div = |v: i64| if i == 0.0 { 0 } else { (v as f64 / i) as i64 };
    let window = |k| o.get(k, Value::as_u64);
    let min_high = o.get("UclampMin_High", clamp)?;
    Ok(Adpf {
        name: o.name("Name")?,
        pid_on: o.get("PID_On", Value::as_bool)?,
        po: num("PID_Po")?,
        pu: num("PID_Pu")?,
        i,
        i_high: div(int("PID_I_High")?),
        i_low: div(int("PID_I_Low")?),
        d_o: num("PID_Do")?,
        du: num("PID_Du")?,
        window: [window("SamplingWindow_P")?, window("SamplingWindow_I")?, window("SamplingWindow_D")?],
        uclamp_on: o.get("UclampMin_On", Value::as_bool)?,
        min_init: o.get("UclampMin_Init", clamp)?,
        min_high,
        min_low: o.get("UclampMin_Low", clamp)?,
        min_load_up: o.opt("UclampMin_LoadUp", clamp)?.unwrap_or(min_high),
        min_load_reset: o.opt("UclampMin_LoadReset", clamp)?.unwrap_or(min_high),
        rate_ns: int("ReportingRateLimitNs")?,
        target_factor: num("TargetTimeFactor")?,
        stale_factor: num("StaleTimeFactor")?,
    })
}
