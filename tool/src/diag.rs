//! Kumpul log dari phone & analisa masalah biasa secara automatik.
//! Hasil: logs/diag-<masa>/ (semua log mentah) + LAPORAN.txt (ringkasan untuk dikongsi).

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
    ui::header("KUMPUL & ANALISA LOG");
    if dev.mode() != Mode::Android {
        dev.wait(&[Mode::Android], 120, "Hidupkan phone, USB debugging ON, sambung kabel...")
            .ok_or("Phone mesti hidup dengan USB debugging ON untuk kumpul log.")?;
    }
    let dir = dev.env.dir("logs").join(format!("diag-{}", crate::now_stamp()));
    fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    let grab = |name: &str, c: &str| -> String {
        ui::info(&format!("Ambil {name}..."));
        let t = dev.adb(&["shell", c]).text;
        let _ = fs::write(dir.join(format!("{name}.txt")), &t);
        t
    };
    let props = grab("getprop", "getprop");
    let crash = grab("logcat-crash", "logcat -b crash -d");
    let main = grab("logcat-all", "logcat -b all -d -t 20000");
    let _ = grab("dmesg", "dmesg 2>&1 | tail -n 3000");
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
            fix: "Settings > Apps > [app] > Storage > Clear cache. Jika app sistem/Google, hantar LAPORAN.txt.".into() });
    }
    // 2. ANR (app tak bertindak balas = lag)
    let anr = main.matches("ANR in ").count();
    if anr > 0 {
        f.push(Finding { level: 2, title: format!("{anr} ANR (app tergantung) dikesan"),
            fix: "Biasanya app berat / storan penuh. Semak storan & app yang disebut dalam logcat-all.txt.".into() });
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
            fix: "Bukan semestinya masalah. Jika ada fungsi rosak, hantar LAPORAN.txt untuk dibaiki dalam ROM.".into() });
    }
    // 4. Modem / IMEI / VoLTE
    let baseband = prop("gsm.version.baseband");
    if baseband.trim_matches(',').is_empty() {
        f.push(Finding { level: 3, title: "Baseband kosong — modem tak jalan (IMEI/signal hilang)".into(),
            fix: "Menu Doktor > atau Restore IMEI/NV dari backup.".into() });
    }
    if tel.contains("mImsRegistered=false") || (prop("gsm.sim.state").contains("READY") && !tel.contains("mImsRegistered=true")) {
        f.push(Finding { level: 2, title: "VoLTE/IMS tidak berdaftar".into(),
            fix: "Settings > Network > SIM > hidupkan VoLTE, restart. Malaysia tiada 3G — wajib untuk call.".into() });
    }
    // 5. Bateri & suhu
    let temp: i32 = battery.lines().find_map(|l| l.trim().strip_prefix("temperature: ")).and_then(|v| v.parse().ok()).unwrap_or(0);
    if temp >= 420 {
        f.push(Finding { level: 2, title: format!("Bateri panas: {}.{}°C", temp / 10, temp % 10),
            fix: "Semak app yang guna CPU tinggi; elak main game sambil cas.".into() });
    }
    let wl = power.lines().filter(|l| l.contains("PARTIAL_WAKE_LOCK")).count();
    if wl >= 5 {
        f.push(Finding { level: 1, title: format!("{wl} wake lock aktif (boleh halang phone tidur = bateri cepat habis)"),
            fix: "Lihat power.txt untuk nama app; hadkan bateri app itu (Settings > Apps > Battery > Restricted).".into() });
    }
    if thermal.contains("Throttling") && thermal.contains("SEVERE") {
        f.push(Finding { level: 2, title: "Throttling haba tahap SEVERE".into(), fix: "Biarkan phone sejuk; tanggalkan case semasa cas.".into() });
    }
    // 6. Storan
    if let Some(use_pct) = df.lines().nth(1).and_then(|l| l.split_whitespace().nth(4)).and_then(|p| p.trim_end_matches('%').parse::<u32>().ok()) {
        if use_pct >= 90 {
            f.push(Finding { level: 2, title: format!("Storan {use_pct}% penuh — punca utama lag"), fix: "Kosongkan sekurang-kurangnya 15% storan.".into() });
        }
    }
    let _ = mem;

    // ---- laporan
    f.sort_by(|a, b| b.level.cmp(&a.level));
    let mut rep = format!(
        "LAPORAN lancelot-tool {}\nModel: {} ({})\nROM: {} | CusROM {}\nAndroid: {} | patch {}\nKernel: {}\nBaseband: {}\n\n",
        crate::now_stamp(), prop("ro.product.model"), prop("ro.product.device"), prop("ro.build.display.id"),
        prop("ro.cusrom.version"), prop("ro.build.version.release"), prop("ro.build.version.security_patch"),
        dev.shell("uname -r"), baseband);
    println!();
    if f.is_empty() {
        ui::ok("Tiada masalah dikesan dalam log.");
        rep += "Tiada masalah dikesan.\n";
    }
    for x in &f {
        let tag = ["INFO", "RENDAH", "SEDERHANA", "SERIUS"][x.level as usize];
        match x.level { 3 => ui::err(&x.title), 2 => ui::warn(&x.title), _ => ui::info(&x.title) }
        println!("       -> {}", x.fix);
        rep += &format!("[{tag}] {}\n   Baiki: {}\n", x.title, x.fix);
    }
    let _ = fs::write(dir.join("LAPORAN.txt"), &rep);
    println!();
    ui::ok(&format!("Log disimpan: {}", dir.display()));
    ui::info("Kongsi LAPORAN.txt (dan folder log jika diminta) untuk dapatkan pembaikan dalam ROM seterusnya.");
    Ok(())
}
