//! Tuning power HAL (libperfmgr) lancelot, sama dengan `repack/tuning.py`. Sebab setiap nilai
//! dipilih diterangkan di sana; fail ini hanya menyalin peraturannya.
//!
//! Satu beza format: nombor bereksponen ditulis 1e-7, Python menulis 1e-07 (nilai sama).
use crate::Res;
use serde_json::{json, Map, Value};
use std::fs;

const UCLAMP: [&str; 5] = ["100", "75", "50", "25", "0"];
const BIG_TOUCH_MIN: &str = "1800000";
const BIG_SAVER_MAX: &str = "1443000";
const LITTLE_MIN: &str = "CPULittleClusterMinFreq";
const BIG_MIN: &str = "CPUBigClusterMinFreq";

type Doc = Map<String, Value>;

pub fn main(src: &str, out: &str, profile: &str) -> Res {
    let Value::Object(mut d) = serde_json::from_str(&fs::read_to_string(src)?)? else {
        return Err("powerhint.json bukan objek".into());
    };
    match profile {
        "asal" => {}
        "seimbang" => seimbang(&mut d)?,
        "laju" => laju(&mut d)?,
        _ => return Err(format!("profil tak dikenali: {profile}").into()),
    }
    if profile != "asal" {
        gpu_floor_fix(&mut d)?;
        modes(&mut d)?;
        adpf(&mut d);
    }
    validate(&d)?;
    fs::write(out, ascii(&serde_json::to_string_pretty(&d)?))?;
    println!("[tuning] profil '{profile}' -> {out}");
    Ok(())
}

/// json.dump Python menulis aksara bukan ASCII sebagai \uXXXX; ia hanya wujud dalam rentetan.
fn ascii(s: &str) -> String {
    let mut o = String::with_capacity(s.len());
    for c in s.chars() {
        if c < '\x7f' {
            o.push(c);
        } else {
            for u in c.encode_utf16(&mut [0; 2]) {
                o += &format!("\\u{u:04x}");
            }
        }
    }
    o
}

fn list<'a>(d: &'a mut Doc, k: &str) -> Res<&'a mut Vec<Value>> {
    d.get_mut(k).and_then(Value::as_array_mut).ok_or_else(|| format!("tiada senarai {k}").into())
}

fn text<'a>(v: &'a Value, k: &str) -> &'a str {
    v.get(k).and_then(Value::as_str).unwrap_or("")
}

fn drop_actions(d: &mut Doc, hints: &[&str], nodes: &[&str]) -> Res {
    list(d, "Actions")?.retain(|a| !(hints.contains(&text(a, "PowerHint")) && nodes.contains(&text(a, "Node"))));
    Ok(())
}

fn action(d: &mut Doc, hint: &str, node: &str, value: &str) -> Res {
    list(d, "Actions")?.push(json!({"PowerHint": hint, "Node": node, "Duration": 0, "Value": value}));
    Ok(())
}

fn seimbang(d: &mut Doc) -> Res {
    for n in list(d, "Nodes")? {
        if ["TAUclampMin", "FGUclampMin"].contains(&text(n, "Name")) {
            n["Values"] = json!(UCLAMP);
            n["DefaultIndex"] = json!(UCLAMP.len() - 1);
        }
    }
    drop_actions(d, &["INTERACTION"], &[BIG_MIN, LITTLE_MIN, "FGUclampMin", "TAUclampMin"])?;
    action(d, "INTERACTION", LITTLE_MIN, "1275000")?;
    action(d, "INTERACTION", "TAUclampMin", "50")?;
    action(d, "INTERACTION", "FGUclampMin", "25")
}

fn laju(d: &mut Doc) -> Res {
    seimbang(d)?;
    drop_actions(d, &["INTERACTION"], &[LITTLE_MIN, BIG_MIN])?;
    drop_actions(d, &["INTERACTION", "LAUNCH", "EXPENSIVE_RENDERING"], &["GPUMinFreq"])?;
    action(d, "INTERACTION", LITTLE_MIN, "1500000")?;
    action(d, "INTERACTION", BIG_MIN, BIG_TOUCH_MIN)?;
    for a in list(d, "Actions")? {
        if text(a, "PowerHint") == "LAUNCH"
            && [BIG_MIN, LITTLE_MIN, "TAUclampMin", "DRAMOppMin"].contains(&text(a, "Node"))
            && a.get("Duration").and_then(Value::as_f64) == Some(3000.0)
        {
            a["Duration"] = json!(1500);
        }
    }
    Ok(())
}

fn gpu_floor_fix(d: &mut Doc) -> Res {
    for n in list(d, "Nodes")? {
        if text(n, "Name") == "GPUMinFreq" {
            n["Values"] = json!(["0", "6", "31"]);
            n["DefaultIndex"] = json!(2);
        }
    }
    Ok(())
}

fn modes(d: &mut Doc) -> Res {
    list(d, "Actions")?.retain(|a| !["GAME", "LOW_POWER"].contains(&text(a, "PowerHint")));
    for (hint, node, value) in [
        ("GAME", LITTLE_MIN, "1275000"),
        ("GAME", BIG_MIN, "1295000"),
        ("GAME", "TAUclampMin", "75"),
        ("GAME", "DRAMOppMin", "0"),
        ("LOW_POWER", "CPUBigClusterMaxFreq", BIG_SAVER_MAX),
        ("LOW_POWER", "CPULittleClusterMaxFreq", "1500000"),
    ] {
        if list(d, "Nodes")?.iter().any(|n| text(n, "Name") == node) {
            action(d, hint, node, value)?;
        }
    }
    Ok(())
}

fn adpf(d: &mut Doc) {
    if d.get("AdpfConfig").and_then(Value::as_array).is_none_or(Vec::is_empty) {
        d.insert(
            "AdpfConfig".into(),
            json!([{
                "Name": "REFRESH_60FPS",
                "PID_On": true, "PID_Po": 5.0, "PID_Pu": 3.0, "PID_I": 0.001,
                "PID_I_Init": 200, "PID_I_High": 512, "PID_I_Low": -30,
                "PID_Do": 500.0, "PID_Du": 0.0,
                "SamplingWindow_P": 1, "SamplingWindow_I": 0, "SamplingWindow_D": 1,
                "UclampMin_On": true, "UclampMin_Init": 200, "UclampMin_High": 640, "UclampMin_Low": 0,
                "ReportingRateLimitNs": 166666660, "TargetTimeFactor": 1.0, "StaleTimeFactor": 20.0,
            }]),
        );
    }
}

fn validate(d: &Doc) -> Res {
    let get = |k: &str| d.get(k).and_then(Value::as_array).ok_or(format!("tiada senarai {k}"));
    let nodes = get("Nodes")?;
    for a in get("Actions")? {
        let Some(name) = a.get("Node") else { continue };
        // nama berulang: yang terakhir dipakai, seperti dict Python
        let n = nodes.iter().rfind(|n| n.get("Name") == Some(name)).ok_or(format!("Action rujuk node tiada: {name}"))?;
        let values = n.get("Values").and_then(Value::as_array).ok_or(format!("node tanpa Values: {name}"))?;
        let value = a.get("Value").ok_or(format!("Action tanpa Value: {name}"))?;
        if !values.contains(value) {
            return Err(format!("Nilai {value} tiada dalam Values {name}").into());
        }
        if n.get("DefaultIndex").is_some_and(|i| i.as_f64().is_none_or(|i| i >= values.len() as f64)) {
            return Err(format!("DefaultIndex luar julat: {name}").into());
        }
    }
    const FLOAT: [&str; 7] = ["PID_Po", "PID_Pu", "PID_I", "PID_Do", "PID_Du", "TargetTimeFactor", "StaleTimeFactor"];
    const OTHER: [&str; 13] = [
        "Name", "PID_On", "PID_I_Init", "PID_I_High", "PID_I_Low", "SamplingWindow_P", "SamplingWindow_I",
        "SamplingWindow_D", "UclampMin_On", "UclampMin_Init", "UclampMin_High", "UclampMin_Low", "ReportingRateLimitNs",
    ];
    for c in d.get("AdpfConfig").and_then(Value::as_array).into_iter().flatten() {
        if let Some(k) = FLOAT.iter().chain(&OTHER).find(|k| c.get(**k).is_none()) {
            return Err(format!("AdpfConfig tak lengkap: {k}").into());
        }
        if let Some(k) = FLOAT.iter().find(|k| !c[**k].is_f64()) {
            return Err(format!("AdpfConfig {k} mesti nombor perpuluhan (jsoncpp isDouble)").into());
        }
    }
    Ok(())
}
