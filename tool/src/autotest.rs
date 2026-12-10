//! UJIAN PENUH AUTOMATIK: tool sendiri menggerakkan phone (input swipe / am start melalui adb,
//! tiada root) dan mengukur semua yang mempengaruhi rasa "lancar":
//!   - skrol & animasi: pelancar, laci app, panel kiri (notifikasi), Pusat Kawalan CusRom,
//!     Tetapan Pantas, Recents, Tetapan, app popular yang dipasang
//!   - masa buka app: sejuk (proses baharu) & panas, 3 kali, median
//!   - perbandingan 1080p lawan 720p untuk skrol utama
//!   - sepanjang ujian: frekuensi CPU kecil/besar, GPU, suhu (setiap 0.5 s) + logcat penuh
//!   - selepas: memori, proses, haba, bateri, dropbox (crash/ANR) + ujian keserasian kernel/vendor (compat.rs)
//! Analisa automatik logcat: frame terlangkau (Choreographer), "Davey!" (frame > 700 ms), ANR,
//! crash, app dibunuh lmkd, Looper lambat, ralat tag CusRom.
//! Hasil: logs/full-test-<masa>/ (mentah) + SUMMARY.txt + full-test-<masa>.zip.
//! Saiz/ketumpatan skrin & "kekal hidup" pengguna dipulihkan di hujung.

use crate::device::{Dev, Mode};
use crate::perf::{num_after, parse_gfx};
use crate::ui;
use std::collections::BTreeMap;
use std::fs;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::thread::sleep;
use std::time::Duration;

const SAMPLE: &str = "/data/local/tmp/cusrom-uji-sampel.txt";
const LOGCAT: &str = "/data/local/tmp/cusrom-uji-logcat.txt";
/// App pihak ketiga popular: diuji jika dipasang (maksimum 4)
const APPS: &[&str] = &["com.android.vending", "com.android.chrome", "org.telegram.messenger", "com.whatsapp",
    "com.google.android.youtube", "com.facebook.katana", "com.instagram.android", "com.shopee.my",
    "com.zhiliaoapp.musically", "com.twitter.android"];

struct Row { variant: String, scene: String, pkg: String, frames: u64, jank: f32, p50: u32, p90: u32, p99: u32,
             gpu90: u32, ui: u64, draw: u64, t0: f64, t1: f64, temp: f32 }

struct Launch { pkg: String, cold: Vec<u32>, warm: Vec<u32> }

struct T<'a> { dev: &'a Dev<'a>, dir: PathBuf, w: u32, h: u32, rows: Vec<Row>, launcher: String }

/// "Physical size: 1080x2340\nOverride size: 720x1560" -> (fizikal, override)
fn parse_pair(t: &str, key: &str) -> (Option<String>, Option<String>) {
    let get = |p: &str| t.lines().find_map(|l| l.trim().strip_prefix(p)).map(|v| v.trim().to_string());
    (get(&format!("Physical {key}:")), get(&format!("Override {key}:")))
}

fn dims(s: &str) -> Option<(u32, u32)> {
    let (a, b) = s.split_once('x')?;
    Some((a.trim().parse().ok()?, b.trim().parse().ok()?))
}

fn median(v: &[u32]) -> u32 {
    if v.is_empty() { return 0; }
    let mut s = v.to_vec();
    s.sort();
    s[s.len() / 2]
}

impl<'a> T<'a> {
    fn sh(&self, c: &str) -> String { self.dev.shell(c) }
    /// Arahan panjang (gelung swipe) dengan had masa sendiri.
    fn sh_long(&self, c: &str) { crate::cmd::run(&self.dev.env.adb, &["shell", c], 240); }
    fn uptime(&self) -> f64 {
        self.sh("cat /proc/uptime").split_whitespace().next().and_then(|v| v.parse().ok()).unwrap_or(0.0)
    }
    fn pause(&self, ms: u64) { sleep(Duration::from_millis(ms)); }
    /// Selepas tukar saiz skrin: pelancar memuat semula ikon/susun atur. Skrol tanpa diukur dahulu
    /// (ujian 1.6.2: pelancar 720p 8.8% jank tanpa pemanasan lawan 1.6% sebelumnya).
    fn warmup(&self) { self.home(); self.swipes(3); self.home(); }
    fn home(&self) { self.sh("input keyevent KEYCODE_HOME"); self.pause(1500); }
    fn mark(&self, s: &str) { self.sh(&format!("log -t CusRomUji '{s}'")); }

    fn refresh_size(&mut self) {
        let (phys, ovr) = parse_pair(&self.sh("wm size"), "size");
        if let Some((w, h)) = ovr.or(phys).as_deref().and_then(dims) { self.w = w; self.h = h; }
    }

    /// Skrol atas/bawah berulang (gelung dalam phone: tiada lengah adb).
    fn swipes(&self, n: u32) {
        let (x, top, low) = (self.w / 2, self.h / 5, self.h * 4 / 5);
        self.sh_long(&format!("for i in $(seq {n}); do input swipe {x} {low} {x} {top} 160; input swipe {x} {top} {x} {low} 160; done"));
    }

    fn collect(&mut self, variant: &str, scene: &str, pkg: &str, t0: f64) -> u64 {
        let t = self.sh(&format!("dumpsys gfxinfo {pkg}"));
        let fname = format!("gfx-{variant}-{scene}-{pkg}.txt").replace([':', '/', '\\'], "-");
        let _ = fs::write(self.dir.join(fname), &t);
        let g = parse_gfx(pkg, &t);
        let t1 = self.uptime();
        let temp = num_after(&self.sh("dumpsys battery | grep temperature"), "temperature:") as f32 / 10.0;
        self.rows.push(Row {
            variant: variant.into(), scene: scene.into(), pkg: pkg.into(), frames: g.total,
            jank: if g.total > 0 { g.janky as f32 * 100.0 / g.total as f32 } else { 0.0 },
            p50: g.p50, p90: g.p90, p99: g.p99, gpu90: num_after(&t, "90th gpu percentile:") as u32,
            ui: g.slow_ui, draw: g.slow_draw, t0, t1, temp,
        });
        g.total
    }

    /// Satu ujian: sedia -> reset gfxinfo semua pakej -> tindakan -> kumpul. Diulang sekali jika
    /// pakej utama < 50 frame (app belum sedia / panel tak terbuka).
    fn scene(&mut self, variant: &str, name: &str, pkgs: &[&str], prep: &dyn Fn(&T), act: &dyn Fn(&T)) {
        ui::info(&format!("[{variant}] {name}..."));
        for attempt in 0..2 {
            prep(self);
            for p in pkgs { self.sh(&format!("dumpsys gfxinfo {p} reset")); }
            self.mark(&format!("START {variant} {name}"));
            let t0 = self.uptime();
            act(self);
            self.mark(&format!("END {variant} {name}"));
            let before = self.rows.len();
            let mut main = 0;
            for (i, p) in pkgs.iter().enumerate() {
                let f = self.collect(variant, name, p, t0);
                if i == 0 { main = f; }
            }
            // pakej tambahan tanpa frame tidak dipaparkan
            let keep: Vec<Row> = self.rows.drain(before..).enumerate()
                .filter(|(i, r)| *i == 0 || r.frames > 0).map(|(_, r)| r).collect();
            let total: u64 = keep.iter().map(|r| r.frames).sum();
            if (main >= 50 || total >= 50) || attempt == 1 { self.rows.extend(keep); break; }
            ui::warn(&format!("[{variant}] {name}: only {total} frames, repeating once..."));
            self.sh("input keyevent KEYCODE_BACK");
            self.home();
        }
    }

    fn scroll_suite(&mut self, variant: &str, full: bool) {
        self.refresh_size();
        let (w, h) = (self.w, self.h);
        let launcher = self.launcher.clone();
        let l = launcher.as_str();

        self.scene(variant, "launcher+drawer", &[l], &|t| t.home(), &|t| t.swipes(10));
        self.home();

        // panel kiri: Android (SystemUI) atau Pusat Pemberitahuan CusRom (Assistant) jika aktif
        let panel = move |px: u32| format!("for i in $(seq 8); do input swipe {px} 3 {px} {} 250; sleep 0.9; \
            input swipe {} {} {} {} 200; sleep 0.4; input keyevent KEYCODE_BACK; cmd statusbar collapse; sleep 0.7; done",
            h / 2, w / 2, h * 4 / 5, w / 2, h / 5);
        self.scene(variant, "left-panel", &["com.android.systemui", "my.cusrom.assistant"], &|t| t.home(),
            &|t| t.sh_long(&panel(w * 3 / 10)));
        self.home();
        self.scene(variant, "control-centre", &["my.cusrom.assistant", "com.android.systemui"], &|t| t.home(),
            &|t| t.sh_long(&panel(w * 17 / 20)));
        self.home();
        // Tetapan Pantas dengan sentuhan sebenar (bukan "cmd statusbar": tiada input = tiada
        // rangsangan sentuh CPU, keputusan 1.6.0 jadi terlalu teruk): leret kiri dua kali
        let qx = w * 3 / 10;
        let qs = format!("for i in $(seq 6); do input swipe {qx} 3 {qx} {} 250; sleep 0.5; \
            input swipe {qx} {} {qx} {} 250; sleep 0.9; cmd statusbar collapse; sleep 0.8; done", h / 2, h / 4, h * 4 / 5);
        self.scene(variant, "quick-settings", &["com.android.systemui"], &|t| t.home(), &|t| t.sh_long(&qs));
        self.home();
        if full {
            // Recents: buka, leret kiri/kanan antara app, tutup
            let (y, xa, xb) = (h / 2, w * 4 / 5, w / 5);
            self.scene(variant, "recents", &[l, "com.android.systemui"], &|t| t.home(), &|t| {
                t.sh_long(&format!("for i in $(seq 5); do input keyevent KEYCODE_APP_SWITCH; sleep 1.2; \
                    input swipe {xb} {y} {xa} {y} 200; sleep 0.5; input swipe {xa} {y} {xb} {y} 200; sleep 0.5; \
                    input keyevent KEYCODE_HOME; sleep 1; done"));
            });
            self.home();
        }
        let open_settings = |t: &T| {
            t.sh("am force-stop com.android.settings");
            // The Settings homepage can hand off to an existing task and finish itself right after a
            // cold start; then nothing of Settings is on screen. Start it again until it is on top.
            for _ in 0..3 {
                t.sh("am start -W -a android.settings.SETTINGS");
                t.pause(1500);
                if t.sh("dumpsys activity activities | grep -m1 topResumedActivity").contains("com.android.settings") { break; }
            }
        };
        self.scene(variant, "settings", &["com.android.settings"], &open_settings, &|t| t.swipes(10));
        self.sh("am force-stop com.android.settings");
        self.home();
    }

    fn app_scroll(&mut self, apps: &[String]) {
        for p in apps {
            let pkg = p.clone();
            let open = move |t: &T| {
                t.sh(&format!("monkey -p {pkg} -c android.intent.category.LAUNCHER 1"));
                t.pause(4000);
            };
            self.scene("1080p", &format!("app:{}", p.rsplit('.').next().unwrap_or(p)), &[p.as_str()], &open, &|t| t.swipes(8));
            self.home();
        }
    }

    fn launches(&self, pkgs: &[String]) -> Vec<Launch> {
        let mut out = vec![];
        for p in pkgs {
            let comp = self.sh(&format!("cmd package resolve-activity --brief -c android.intent.category.LAUNCHER {p} | tail -n 1"));
            if !comp.contains('/') { continue; }
            ui::info(&format!("Launch time: {p}..."));
            let mut l = Launch { pkg: p.clone(), cold: vec![], warm: vec![] };
            // TotalTime is missing when the launched activity hands off to another one (trampoline);
            // WaitTime still covers the whole launch.
            let time = |t: &str| match num_after(t, "TotalTime:") { 0 => num_after(t, "WaitTime:") as u32, n => n as u32 };
            for _ in 0..3 {
                self.sh(&format!("am force-stop {p}"));
                self.pause(1200);
                let c = time(&self.sh(&format!("am start -W -n {comp}")));
                if c > 0 { l.cold.push(c); }
                self.pause(1500);
                self.sh("input keyevent KEYCODE_HOME");
                self.pause(1200);
                let w = time(&self.sh(&format!("am start -W -n {comp}")));
                if w > 0 { l.warm.push(w); }
                self.pause(1200);
                self.sh("input keyevent KEYCODE_HOME");
                self.pause(800);
            }
            out.push(l);
        }
        out
    }
}

/// Analisa logcat: kira petanda lag & ralat. Pulang baris ringkasan.
fn analyse_logcat(log: &str, pids: &BTreeMap<String, String>) -> Vec<String> {
    let mut pids = pids.clone();
    for l in log.lines() {
        if let Some(r) = l.split("Start proc ").nth(1) {
            if let Some((pid, rest)) = r.split_once(':') {
                if let Some(n) = rest.split('/').next() { pids.insert(pid.trim().to_string(), n.trim().to_string()); }
            }
        }
    }
    let mut tags: BTreeMap<String, (u32, String)> = BTreeMap::new();
    let name = |l: &str| -> String {
        let pid = l.split_whitespace().nth(2).unwrap_or("");
        pids.get(pid).cloned().unwrap_or_else(|| format!("pid {pid}"))
    };
    let mut skipped: BTreeMap<String, (u32, u64)> = BTreeMap::new();
    let mut davey: BTreeMap<String, (u32, u64)> = BTreeMap::new();
    let mut cusrom_err: BTreeMap<String, (u32, String)> = BTreeMap::new();
    let mut crash = BTreeMap::new();
    let mut anr = BTreeMap::new();
    let (mut lmk, mut slow_looper, mut gc_pause) = (0u32, 0u32, 0u32);
    let mut lmk_names: BTreeMap<String, u32> = BTreeMap::new();
    for l in log.lines() {
        if let Some(i) = l.find("Skipped ") {
            if l.contains("Choreographer") {
                let n: u64 = l[i + 8..].split_whitespace().next().and_then(|v| v.parse().ok()).unwrap_or(0);
                let e = skipped.entry(name(l)).or_insert((0, 0));
                e.0 += 1; e.1 += n;
            }
        }
        if let Some(i) = l.find("Davey! duration=") {
            let ms: u64 = l[i + 16..].trim_end_matches(|c: char| !c.is_ascii_digit()).split("ms").next()
                .and_then(|v| v.trim().parse().ok()).unwrap_or(0);
            let e = davey.entry(name(l)).or_insert((0, 0));
            e.0 += 1; e.1 = e.1.max(ms);
        }
        if let Some(i) = l.find(" AndroidRuntime: Process: ").map(|i| i + 17) {
            *crash.entry(l[i + 9..].split(',').next().unwrap_or("").trim().to_string()).or_insert(0u32) += 1;
        }
        if let Some(i) = l.find("ANR in ") {
            *anr.entry(l[i + 7..].split_whitespace().next().unwrap_or("").to_string()).or_insert(0u32) += 1;
        }
        if l.contains("lowmemorykiller") && l.contains("Kill '") {
            lmk += 1;
            if let Some(n) = l.split("Kill '").nth(1).and_then(|x| x.split('\'').next()) {
                *lmk_names.entry(n.to_string()).or_insert(0) += 1;
            }
        }
        if l.contains("Slow dispatch") || l.contains("Slow delivery") || l.contains("Slow Looper") { slow_looper += 1; }
        if l.contains("paused") && l.contains("GC freed") { gc_pause += 1; }
        // ralat CusRom: "<tarikh> <masa> pid tid E Tag: mesej"
        let f: Vec<&str> = l.split_whitespace().take(6).collect();
        if f.len() >= 6 && f[4].len() == 1 {
            let e = tags.entry(format!("{} {}", f[4], f[5].trim_end_matches(':'))).or_insert((0, String::new()));
            e.0 += 1;
            if e.1.is_empty() { e.1 = l.splitn(2, ": ").nth(1).unwrap_or("").chars().take(110).collect(); }
        }
        if f.len() >= 6 && (f[4] == "E" || f[4] == "W") {
            let tag = f[5].trim_end_matches(':');
            if tag.starts_with("CusRom") && tag != "CusRomUji" {
                let msg = l.split(&format!("{tag}:")).nth(1).unwrap_or("").trim().chars().take(140).collect::<String>();
                let e = cusrom_err.entry(format!("{} {tag}", f[4])).or_insert((0, msg));
                e.0 += 1;
            }
        }
    }
    let mut out = vec![];
    let top = |m: &BTreeMap<String, (u32, u64)>, n: usize| -> Vec<(String, (u32, u64))> {
        let mut v: Vec<_> = m.iter().map(|(k, v)| (k.clone(), *v)).collect();
        v.sort_by(|a, b| b.1 .1.cmp(&a.1 .1));
        v.truncate(n);
        v
    };
    out.push(format!("Skipped frames (Choreographer, heavy UI-thread work): {}",
        if skipped.is_empty() { "none".into() } else {
            top(&skipped, 8).iter().map(|(k, (c, n))| format!("{k} {c}x/{n} frame")).collect::<Vec<_>>().join(", ") }));
    out.push(format!("Davey! (frame > 700 ms): {}",
        if davey.is_empty() { "none".into() } else {
            top(&davey, 8).iter().map(|(k, (c, m))| format!("{k} {c}x max {m}ms")).collect::<Vec<_>>().join(", ") }));
    out.push(format!("Crash: {}", if crash.is_empty() { "none".into() } else { format!("{crash:?}") }));
    out.push(format!("ANR: {}", if anr.is_empty() { "none".into() } else { format!("{anr:?}") }));
    out.push(format!("Apps killed by lmkd (memory): {lmk}{}", if lmk_names.is_empty() { String::new() } else { format!(" {lmk_names:?}") }));
    out.push(format!("Slow looper: {slow_looper} | GC with pause: {gc_pause}"));
    let mut noisy: Vec<_> = tags.into_iter().collect();
    noisy.sort_by(|a, b| b.1 .0.cmp(&a.1 .0));
    out.push("Noisiest log tags:".into());
    for (k, (c, m)) in noisy.into_iter().take(10) { out.push(format!("  {c:>6} {k}: {m}")); }
    if cusrom_err.is_empty() {
        out.push("CusRom errors/warnings: none".into());
    } else {
        out.push("CusRom errors/warnings:".into());
        for (k, (c, m)) in &cusrom_err { out.push(format!("  {k} {c}x: {m}")); }
    }
    out
}

/// Purata frekuensi CPU kecil/besar dan peratus masa teras besar >= 1.8 GHz dalam tetingkap masa.
fn window_stats(samples: &[(f64, u64, u64)], t0: f64, t1: f64) -> String {
    let s: Vec<_> = samples.iter().filter(|x| x.0 >= t0 && x.0 <= t1).collect();
    if s.is_empty() { return "-".into(); }
    let n = s.len() as u64;
    let f0 = s.iter().map(|x| x.1).sum::<u64>() / n / 1000;
    let f6 = s.iter().map(|x| x.2).sum::<u64>() / n / 1000;
    let hi = s.iter().filter(|x| x.2 >= 1_800_000).count() as u64 * 100 / n;
    format!("{f0}/{f6} MHz big>=1.8G {hi}%")
}

pub fn zip_dir(dir: &Path) -> Result<PathBuf, String> {
    let out = dir.with_extension("zip");
    let f = fs::File::create(&out).map_err(|e| e.to_string())?;
    let mut z = zip::ZipWriter::new(f);
    let opt = zip::write::SimpleFileOptions::default().compression_method(zip::CompressionMethod::Deflated);
    let mut entries: Vec<_> = fs::read_dir(dir).map_err(|e| e.to_string())?.flatten().collect();
    entries.sort_by_key(|e| e.file_name());
    for e in entries {
        let p = e.path();
        if !p.is_file() { continue; }
        let name = p.file_name().unwrap_or_default().to_string_lossy().to_string();
        z.start_file(name, opt).map_err(|e| e.to_string())?;
        z.write_all(&fs::read(&p).map_err(|e| e.to_string())?).map_err(|e| e.to_string())?;
    }
    z.finish().map_err(|e| e.to_string())?;
    Ok(out)
}

pub fn run(dev: &Dev) -> Result<(), String> {
    ui::header("FULL AUTOMATIC TEST (smoothness, app launch time, 720p, CPU/GPU/temperature, logs)");
    if dev.mode() != Mode::Android {
        dev.wait_patient(&[Mode::Android], 120, "Power on the phone, USB debugging ON, connect the cable...")
            .ok_or("The phone must be on with USB debugging ON.")?;
    }
    println!("\n   The tool will operate the phone BY ITSELF (~12-15 minutes). During the test:");
    println!("     - unlock the screen, put the phone on a table, plug in the charger if possible");
    println!("     - DO NOT touch the screen until the tool says DONE");
    println!("     - apps will open/close & the screen switches to 720p for a while (restored at the end)\n");
    ui::pause("Ready? Unlock the phone");

    let stamp = crate::now_stamp();
    let dir = dev.env.dir("logs").join(format!("full-test-{stamp}"));
    fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    let save = |n: &str, t: &str| { let _ = fs::write(dir.join(n), t); };

    let home = dev.shell("cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN | tail -n 1");
    let launcher = match home.split('/').next().map(|s| s.trim()) {
        Some(p) if p.contains('.') && !p.contains(' ') => p.to_string(),
        _ => "com.android.launcher3".to_string(),
    };
    let mut t = T { dev, dir: dir.clone(), w: 1080, h: 2340, rows: vec![], launcher };

    // ---- keadaan sebelum
    ui::info("Recording the phone state...");
    save("getprop.txt", &dev.shell("getprop"));
    let before = format!("{}\n\n{}\n\n{}\n\n{}\n\n{}",
        dev.shell("cat /proc/meminfo"), dev.shell("dumpsys battery"),
        dev.shell("dumpsys thermalservice | head -40"), dev.shell("df -h /data"),
        dev.shell("for k in window_animation_scale transition_animation_scale animator_duration_scale; do echo $k=$(settings get global $k); done"));
    save("before.txt", &before);
    let installed = dev.shell("pm list packages");
    let apps: Vec<String> = APPS.iter().filter(|p| installed.lines().any(|l| l.trim() == format!("package:{p}")))
        .take(4).map(|s| s.to_string()).collect();

    // simpan keadaan asal pengguna (dipulihkan di hujung)
    let (psize, osize) = parse_pair(&dev.shell("wm size"), "size");
    let (pden, oden) = parse_pair(&dev.shell("wm density"), "density");
    let stay = dev.shell("settings get global stay_on_while_plugged_in");
    dev.shell("settings put global stay_on_while_plugged_in 7");
    dev.shell("input keyevent KEYCODE_WAKEUP");

    // ---- perakam latar: sampel CPU + logcat
    dev.shell(&format!("rm -f {SAMPLE} {LOGCAT}"));
    // hanya cpufreq: thermal/GED ditolak SELinux untuk shell dan setiap cubaan membanjiri logcat (avc)
    dev.shell(&format!("nohup setsid sh -c ': cusromuji; while true; do \
        echo \"$(cut -d\" \" -f1 /proc/uptime) $(cat /sys/devices/system/cpu/cpufreq/policy0/scaling_cur_freq) \
        $(cat /sys/devices/system/cpu/cpufreq/policy6/scaling_cur_freq)\"; sleep 0.5; done' > {SAMPLE} 2>/dev/null < /dev/null &"));
    dev.shell(&format!("nohup setsid logcat -v threadtime -b main,system,crash,events -T 1 > {LOGCAT} 2>/dev/null < /dev/null &"));

    // ---- ujian (1080p dahulu)
    dev.shell("wm size reset");
    dev.shell("wm density reset");
    sleep(Duration::from_secs(4));
    t.warmup();
    t.scroll_suite("1080p", true);
    t.app_scroll(&apps);
    let mut lpk = vec!["com.android.settings".to_string(), "my.cusrom.assistant".to_string(), "my.cusrom.camera".to_string()];
    lpk.extend(apps.iter().cloned());
    let launches = t.launches(&lpk);
    // 720p
    if let (Some((pw, ph)), Some(d)) = (psize.as_deref().and_then(dims), pden.as_deref().and_then(|d| d.parse::<u32>().ok())) {
        let (sw, sh) = if pw <= ph { (720, ph * 720 / pw) } else { (pw * 720 / ph, 720) };
        let sd = (d * 720 + pw.min(ph) / 2) / pw.min(ph);
        dev.shell(&format!("wm size {sw}x{sh}"));
        dev.shell(&format!("wm density {sd}"));
        sleep(Duration::from_secs(4));
        t.refresh_size();
        t.warmup();
        t.scroll_suite("720p", false);
    }

    // ---- hentikan perakam & ambil fail
    ui::info("Collecting logs...");
    dev.shell("pkill -f cusromuji; pkill -x logcat");
    let pids: BTreeMap<String, String> = dev.shell("ps -A -o PID,NAME").lines().skip(1)
        .filter_map(|l| { let mut s = l.split_whitespace(); Some((s.next()?.to_string(), s.next()?.to_string())) }).collect();
    save("ps.txt", &dev.shell("ps -A -o PID,NAME,RSS"));
    let _ = dev.adb(&["pull", SAMPLE, &dir.join("samples.txt").to_string_lossy()]);
    let _ = dev.adb(&["pull", LOGCAT, &dir.join("logcat.txt").to_string_lossy()]);
    dev.shell(&format!("rm -f {SAMPLE} {LOGCAT}"));
    let after = format!("{}\n\n{}\n\n{}\n\n{}\n\n{}",
        dev.shell("cat /proc/meminfo"), dev.shell("dumpsys meminfo | head -60"),
        dev.shell("dumpsys cpuinfo | head -40"), dev.shell("dumpsys thermalservice | head -40"),
        dev.shell("dumpsys dropbox | tail -40"));
    save("after.txt", &after);
    // dmesg ditolak untuk shell; log kernel dibaca melalui logcat -b all dalam ujian keserasian
    let compat = crate::compat::collect(dev, &dir, false);

    // ---- pulihkan
    match osize { Some(s) => { dev.shell(&format!("wm size {s}")); } None => { dev.shell("wm size reset"); } }
    match oden { Some(d) => { dev.shell(&format!("wm density {d}")); } None => { dev.shell("wm density reset"); } }
    let stay = stay.trim();
    dev.shell(&format!("settings put global stay_on_while_plugged_in {}", if stay.is_empty() || stay == "null" { "0" } else { stay }));
    dev.shell("input keyevent KEYCODE_HOME");

    // ---- analisa
    let samples: Vec<(f64, u64, u64)> = fs::read_to_string(dir.join("samples.txt")).unwrap_or_default().lines()
        .filter_map(|l| {
            let f: Vec<&str> = l.split_whitespace().collect();
            Some((f.first()?.parse().ok()?, f.get(1)?.parse().ok()?, f.get(2)?.parse().ok()?))
        }).collect();
    let log = fs::read_to_string(dir.join("logcat.txt")).unwrap_or_default();

    let mut rep = String::new();
    let mut line = |s: String| { println!("   {s}"); rep += &s; rep.push('\n'); };
    let prop = |k: &str| dev.prop(k);
    println!();
    line(format!("FULL TEST SUMMARY {stamp} | lancelot-tool {}", env!("CARGO_PKG_VERSION")));
    line(format!("ROM {} | CusRom {} | renderer prop='{}' | initial uptime {}s | samples {} | logcat {} lines",
        prop("ro.build.display.id"), prop("ro.cusrom.version"), prop("debug.hwui.renderer"),
        t.rows.first().map(|r| r.t0 as u64).unwrap_or(0), samples.len(), log.lines().count()));
    line(String::new());
    line(format!("{:<6} {:<15} {:<22} {:>5} {:>6} {:>4} {:>4} {:>4} {:>5} {:>3} {:>4}  {}",
        "screen", "test", "process", "frame", "jank%", "p50", "p90", "p99", "gpu90", "UI", "draw", "battery, CPU little/big"));
    for r in &t.rows {
        let pk = if r.pkg.len() > 22 { r.pkg[r.pkg.len() - 22..].to_string() } else { r.pkg.clone() };
        line(format!("{:<6} {:<15} {:<22} {:>5} {:>5.1}% {:>4} {:>4} {:>4} {:>5} {:>3} {:>4}  {:.1}°C {}",
            r.variant, r.scene, pk, r.frames, r.jank, r.p50, r.p90, r.p99, r.gpu90, r.ui, r.draw, r.temp,
            window_stats(&samples, r.t0, r.t1)));
    }
    line(String::new());
    line("App launch time (ms, median of 3): cold = new process, warm = from background".into());
    for l in &launches {
        line(format!("  {:<32} cold {:>5}  warm {:>5}   {:?} / {:?}", l.pkg, median(&l.cold), median(&l.warm), l.cold, l.warm));
    }
    line(String::new());
    for s in analyse_logcat(&log, &pids) { line(s); }
    let mem = |t: &str, k: &str| num_after(t, k) / 1024;
    line(format!("Available memory: before {} MB, after {} MB | swap used after {} MB",
        mem(&before, "MemAvailable:"), mem(&after, "MemAvailable:"),
        mem(&after, "SwapTotal:").saturating_sub(mem(&after, "SwapFree:"))));
    if t.rows.iter().any(|r| r.frames < 50) {
        line("! Some tests had under 50 frames (app missing / screen touched). Those rows are less accurate.".into());
    }
    line(String::new());
    for s in &compat { line(s.clone()); }
    let _ = fs::write(dir.join("SUMMARY.txt"), &rep);
    let z = zip_dir(&dir);
    println!();
    ui::ok(&format!("DONE. Summary: {}", dir.join("SUMMARY.txt").display()));
    match z {
        Ok(p) => ui::ok(&format!("All logs in one file: {}", p.display())),
        Err(e) => ui::warn(&format!("Zip failed ({e}); send the folder above.")),
    }
    ui::info("Send that ZIP file to Claude (or copy the SUMMARY above).");
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn pairs() {
        let (p, o) = parse_pair("Physical size: 1080x2340\nOverride size: 720x1560", "size");
        assert_eq!((p.as_deref(), o.as_deref()), (Some("1080x2340"), Some("720x1560")));
        assert_eq!(dims("1080x2340"), Some((1080, 2340)));
        assert_eq!(median(&[300, 100, 200]), 200);
    }
    #[test]
    fn logcat() {
        let mut pids = BTreeMap::new();
        pids.insert("123".to_string(), "com.android.systemui".to_string());
        let log = "12-09 11:00:00.000   123   130 I Choreographer: Skipped 42 frames!  The application may be doing too much work on its main thread.\n\
                   12-09 11:00:01.000   123   140 I HWUI    : Davey! duration=812ms; Flags=0\n\
                   12-09 11:00:02.000   555   555 E CusRomCc: gagal buka panel\n\
                   12-09 11:00:03.000   700   700 I lowmemorykiller: Kill 'com.foo' (1234), uid 10100\n\
                   12-09 11:00:04.000  1675  1751 W ZygoteProcess: Got error connecting to zygote, retrying.\n\
                   12-09 11:00:04.500  1675  1700 I ActivityManager: Start proc 4741:com.bar/u0a1 for activity\n\
                   12-09 11:00:05.000  4741  4741 I Choreographer: Skipped 7 frames!  The application\n\
                   12-09 11:00:06.000  4741  4741 E AndroidRuntime: Process: com.bar, PID: 4741\n";
        let out = analyse_logcat(log, &pids).join("\n");
        assert!(out.contains("com.android.systemui 1x/42 frame"), "{out}");
        assert!(out.contains("max 812ms"), "{out}");
        assert!(out.contains("E CusRomCc 1x: gagal buka panel"), "{out}");
        assert!(out.contains("lmkd (memory): 1"), "{out}");
        assert!(out.contains("Crash: {\"com.bar\": 1}"), "{out}");
        assert!(out.contains("com.bar 1x/7 frame"), "{out}");
        assert!(out.contains("W ZygoteProcess: Got error"), "{out}");
    }
}
