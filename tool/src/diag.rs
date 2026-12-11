//! Kumpul log dari phone & analisa masalah biasa secara automatik.
//! Hasil: logs/diag-<masa>/ (semua log mentah) + REPORT.txt (ringkasan untuk dikongsi).

use crate::device::{Dev, Mode};
use crate::ui;
use std::collections::BTreeMap;
use std::fs;

struct Finding { level: u8, title: String, fix: String }

fn top(counts: &BTreeMap<String, usize>, n: usize) -> Vec<(String, usize)> {
    let mut v: Vec<(String, usize)> = counts.iter().map(|(k, c)| (k.clone(), *c)).collect();
    v.sort_by(|a, b| b.1.cmp(&a.1));
    v.truncate(n);
    v
}

pub fn run(dev: &Dev) -> Result<(), String> {
    ui::header("COLLECT & ANALYSE LOGS");
    if dev.mode() != Mode::Android {
        dev.wait(&[Mode::Android], 120, "Power on the phone, USB debugging ON, connect the cable...")
            .ok_or("The phone must be on with USB debugging ON to collect logs.")?;
    }
    let dir = dev.env.dir("logs").join(format!("diag-{}", crate::now_stamp()));
    fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    let grab = |name: &str, c: &str| -> String {
        ui::info(&format!("Collecting {name}..."));
        let t = dev.adb(&["shell", c]).text;
        let _ = fs::write(dir.join(format!("{name}.txt")), &t);
        t
    };
    let props = grab("getprop", "getprop");
    let crash = grab("logcat-crash", "logcat -b crash -d");
    let main = grab("logcat-all", "logcat -b all -d -t 20000");
    let _ = grab("dmesg", "dmesg 2>&1 | tail -n 3000");
    // dmesg ditolak untuk shell, tetapi penimbal kernel logd (ro.logd.kernel) boleh dibaca: termasuk
    // baris boot awal KernelSU yang hilang daripada logcat-all (-t 20000)
    let kern = grab("logcat-kernel", "logcat -b kernel -d");
    let battery = grab("battery", "dumpsys battery");
    let power = grab("power", "dumpsys power | grep -iE 'wake lock|PARTIAL_WAKE_LOCK' | head -50");
    let tel = grab("telephony", "dumpsys telephony.registry | head -200");
    let mem = grab("meminfo", "dumpsys meminfo | head -40");
    let df = grab("storage", "df -h /data");
    let thermal = grab("thermal", "dumpsys thermalservice | head -60");

    let prop = |k: &str| props.lines().find(|l| l.starts_with(&format!("[{k}]")))
        .and_then(|l| l.rsplit_once("[")).map(|(_, v)| v.trim_end_matches(']').to_string()).unwrap_or_default();
    let mut f: Vec<Finding> = vec![];

    // 1. App crash
    let mut crashes = BTreeMap::new();
    for l in crash.lines().chain(main.lines()) {
        if let Some(i) = l.find("Process: ") {
            let p = l[i + 9..].split(',').next().unwrap_or("").trim().to_string();
            *crashes.entry(p).or_insert(0usize) += 1;
        }
    }
    if !crashes.is_empty() {
        let t = top(&crashes, 5).iter().map(|(p, c)| format!("{p} ({c}x)")).collect::<Vec<_>>().join(", ");
        f.push(Finding { level: 2, title: format!("App crash: {t}"),
            fix: "Settings > Apps > [app] > Storage > Clear cache. If it is a system/Google app, send REPORT.txt.".into() });
    }
    // KernelSU: ringkaskan baris boot (pengenalan manager, hook sys_call_table) ke REPORT
    let ksu_all: Vec<&str> = kern.lines()
        .filter(|l| { let x = l.to_ascii_lowercase(); x.contains("kernelsu") || x.contains("ksu") || x.contains("sth:") })
        .collect();
    if !ksu_all.is_empty() {
        // tulis baris penting dahulu (handle_setresuid berulang setiap app dibuka)
        let mut keep: Vec<&str> = ksu_all.iter().copied().filter(|l| !l.contains("handle_setresuid")).collect();
        keep.truncate(200);
        let _ = fs::write(dir.join("kernelsu.txt"), keep.join("\n"));
        let inited = ksu_all.iter().any(|l| l.contains("sth:") || l.contains("hook_manager") || l.contains("KernelSU"));
        let crowned = ksu_all.iter().any(|l| l.contains("Crowning manager") || l.contains("manager uid unchanged")
            || l.contains("install fd for manager"));
        if inited && !crowned {
            f.push(Finding { level: 1, title: "KernelSU: manager app not recognised by the kernel".into(),
                fix: "Open the KernelSU-Next manager once, reboot, then collect logs again and send kernelsu.txt.".into() });
        }
    }
    // 2. ANR (app tak bertindak balas = lag)
    let anr = main.matches("ANR in ").count();
    if anr > 0 {
        f.push(Finding { level: 2, title: format!("{anr} ANR (app not responding) detected"),
            fix: "Usually a heavy app / full storage. Check storage & the apps named in logcat-all.txt.".into() });
    }
    // 3. SELinux
    let mut avc = BTreeMap::new();
    for l in main.lines().filter(|l| l.contains("avc:") && l.contains("denied")) {
        let s = l.split("scontext=u:r:").nth(1).and_then(|x| x.split(':').next()).unwrap_or("?");
        let t = l.split("tcontext=u:object_r:").nth(1).and_then(|x| x.split(':').next()).unwrap_or("?");
        *avc.entry(format!("{s} -> {t}")).or_insert(0usize) += 1;
    }
    if !avc.is_empty() {
        let t = top(&avc, 4).iter().map(|(p, c)| format!("{p} ({c})")).collect::<Vec<_>>().join("; ");
        f.push(Finding { level: 1, title: format!("SELinux denial: {t}"),
            fix: "Not necessarily a problem. If a feature is broken, send REPORT.txt so it can be fixed in the ROM.".into() });
    }
    // 4. Modem / IMEI / VoLTE
    let baseband = prop("gsm.version.baseband");
    if baseband.trim_matches(',').is_empty() {
        f.push(Finding { level: 3, title: "Baseband empty — modem not running (IMEI/signal lost)".into(),
            fix: "Doctor menu > or Restore IMEI/NV from a backup.".into() });
    }
    if tel.contains("mImsRegistered=false") || (prop("gsm.sim.state").contains("READY") && !tel.contains("mImsRegistered=true")) {
        f.push(Finding { level: 2, title: "VoLTE/IMS not registered".into(),
            fix: "Settings > Network > SIM > turn on VoLTE, restart. Malaysia has no 3G — required for calls.".into() });
    }
    // 5. Bateri & suhu
    let temp: i32 = battery.lines().find_map(|l| l.trim().strip_prefix("temperature: ")).and_then(|v| v.parse().ok()).unwrap_or(0);
    if temp >= 420 {
        f.push(Finding { level: 2, title: format!("Battery hot: {}.{}°C", temp / 10, temp % 10),
            fix: "Check apps with high CPU use; avoid gaming while charging.".into() });
    }
    let wl = power.lines().filter(|l| l.contains("PARTIAL_WAKE_LOCK")).count();
    if wl >= 5 {
        f.push(Finding { level: 1, title: format!("{wl} active wake locks (can stop the phone sleeping = fast battery drain)"),
            fix: "See power.txt for the app names; restrict that app's battery (Settings > Apps > Battery > Restricted).".into() });
    }
    if thermal.contains("Throttling") && thermal.contains("SEVERE") {
        f.push(Finding { level: 2, title: "SEVERE thermal throttling".into(), fix: "Let the phone cool down; remove the case while charging.".into() });
    }
    // 6. Storan
    if let Some(use_pct) = df.lines().nth(1).and_then(|l| l.split_whitespace().nth(4)).and_then(|p| p.trim_end_matches('%').parse::<u32>().ok()) {
        if use_pct >= 90 {
            f.push(Finding { level: 2, title: format!("Storage {use_pct}% full — a main cause of lag"), fix: "Free at least 15% of storage.".into() });
        }
    }
    let _ = mem;

    // ---- laporan
    f.sort_by(|a, b| b.level.cmp(&a.level));
    let mut rep = format!(
        "REPORT lancelot-tool {}\nModel: {} ({})\nROM: {} | CusROM {}\nAndroid: {} | patch {}\nKernel: {}\nBaseband: {}\n\n",
        crate::now_stamp(), prop("ro.product.model"), prop("ro.product.device"), prop("ro.build.display.id"),
        prop("ro.cusrom.version"), prop("ro.build.version.release"), prop("ro.build.version.security_patch"),
        dev.shell("uname -r"), baseband);
    println!();
    if f.is_empty() {
        ui::ok("No problems detected in the logs.");
        rep += "No problems detected.\n";
    }
    for x in &f {
        let tag = ["INFO", "LOW", "MEDIUM", "SERIOUS"][x.level as usize];
        match x.level { 3 => ui::err(&x.title), 2 => ui::warn(&x.title), _ => ui::info(&x.title) }
        println!("       -> {}", x.fix);
        rep += &format!("[{tag}] {}\n   Fix: {}\n", x.title, x.fix);
    }
    let _ = fs::write(dir.join("REPORT.txt"), &rep);
    println!();
    ui::ok(&format!("Logs saved: {}", dir.display()));
    ui::info("Share REPORT.txt (and the log folder if asked) to get a fix in the next ROM.");
    Ok(())
}
