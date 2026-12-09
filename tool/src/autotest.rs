//! Ujian kelancaran AUTOMATIK: tool sendiri skrol pelancar, buka Pusat Pemberitahuan & Pusat
//! Kawalan CusRom (proses Assistant), panel sistem (SystemUI) dan skrol Tetapan (input swipe melalui adb), pada 1080p dan 720p, kemudian papar satu jadual.
//! Tiada root. Saiz/ketumpatan skrin & "skrin kekal hidup" pengguna dipulihkan di hujung.
//! Hasil: logs/lancar-auto-<masa>/HASIL.txt (+ gfxinfo mentah).

use crate::device::{Dev, Mode};
use crate::perf::{num_after, parse_gfx};
use crate::ui;
use std::fs;
use std::thread::sleep;
use std::time::Duration;

struct Row { variant: String, scene: &'static str, frames: u64, jank: f32, p50: u32, p90: u32, p99: u32, gpu90: u32, ui: u64, draw: u64 }

/// "Physical size: 1080x2340\nOverride size: 720x1560" -> (fizikal, override)
fn parse_pair(t: &str, key: &str) -> (Option<String>, Option<String>) {
    let get = |p: &str| t.lines().find_map(|l| l.trim().strip_prefix(p)).map(|v| v.trim().to_string());
    (get(&format!("Physical {key}:")), get(&format!("Override {key}:")))
}

fn dims(s: &str) -> Option<(u32, u32)> {
    let (a, b) = s.split_once('x')?;
    Some((a.trim().parse().ok()?, b.trim().parse().ok()?))
}

/// Skrol berulang (satu arahan adb; gelung di dalam phone supaya tiada lengah adb).
fn swipes(dev: &Dev, x: u32, y1: u32, y2: u32, n: u32) {
    dev.shell(&format!("for i in $(seq {n}); do input swipe {x} {y1} {x} {y2} 160; input swipe {x} {y2} {x} {y1} 160; done"));
}

fn collect(dev: &Dev, pkg: &str, variant: &str, scene: &'static str, dir: &std::path::Path) -> Row {
    let t = dev.shell(&format!("dumpsys gfxinfo {pkg}"));
    let _ = fs::write(dir.join(format!("gfx-{variant}-{scene}.txt")), &t);
    let g = parse_gfx(pkg, &t);
    Row {
        variant: variant.into(), scene, frames: g.total,
        jank: if g.total > 0 { g.janky as f32 * 100.0 / g.total as f32 } else { 0.0 },
        p50: g.p50, p90: g.p90, p99: g.p99, gpu90: num_after(&t, "90th gpu percentile:") as u32,
        ui: g.slow_ui, draw: g.slow_draw,
    }
}

/// Satu ujian dengan satu ulangan jika frame terlalu sedikit (app belum sedia / panel tak terbuka).
fn scene(dev: &Dev, pkg: &str, variant: &str, name: &'static str, dir: &std::path::Path,
         prep: &dyn Fn(), act: &dyn Fn()) -> Row {
    let mut r = Row { variant: String::new(), scene: name, frames: 0, jank: 0.0, p50: 0, p90: 0, p99: 0, gpu90: 0, ui: 0, draw: 0 };
    for _ in 0..2 {
        prep();
        dev.shell(&format!("dumpsys gfxinfo {pkg} reset"));
        act();
        r = collect(dev, pkg, variant, name, dir);
        if r.frames >= 50 { break; }
        ui::warn(&format!("[{variant}] {name}: hanya {} frame, ulang sekali...", r.frames));
        dev.shell("input keyevent KEYCODE_BACK");
        dev.shell("input keyevent KEYCODE_HOME");
        sleep(Duration::from_secs(2));
    }
    r
}

fn run_variant(dev: &Dev, variant: &str, launcher: &str, dir: &std::path::Path, rows: &mut Vec<Row>) {
    let (phys, ovr) = parse_pair(&dev.shell("wm size"), "size");
    let Some((w, h)) = ovr.or(phys).as_deref().and_then(dims) else {
        ui::warn("Saiz skrin tidak dapat dibaca, langkau.");
        return;
    };
    let (x, top, mid, low) = (w / 2, h / 5, h / 2, h * 4 / 5);
    let home = || { dev.shell("input keyevent KEYCODE_HOME"); sleep(Duration::from_millis(1500)); };

    // 1) Pelancar: leret atas/bawah di skrin utama (buka & tutup laci app) + skrol laci
    ui::info(&format!("[{variant}] Pelancar..."));
    rows.push(scene(dev, launcher, variant, "pelancar", dir, &home, &|| swipes(dev, x, low, top, 10)));
    home();

    // 2) Pusat Pemberitahuan CusRom (leret atas kiri/tengah; dilukis proses Assistant)
    ui::info(&format!("[{variant}] Pusat Pemberitahuan CusRom..."));
    let (xl, xr) = (w * 3 / 10, w * 17 / 20);
    let panel = |px: u32| format!("for i in $(seq 8); do input swipe {px} 3 {px} {mid} 250; sleep 0.9; \
        input swipe {x} {low} {x} {top} 200; sleep 0.3; input keyevent KEYCODE_BACK; sleep 0.7; done");
    rows.push(scene(dev, "my.cusrom.assistant", variant, "notif-cusrom", dir, &home, &|| { dev.shell(&panel(xl)); }));
    home();

    // 3) Pusat Kawalan CusRom (leret atas kanan)
    ui::info(&format!("[{variant}] Pusat Kawalan CusRom..."));
    rows.push(scene(dev, "my.cusrom.assistant", variant, "pusat-kawalan", dir, &home, &|| { dev.shell(&panel(xr)); }));
    home();

    // 4) Panel sistem Android (SystemUI)
    ui::info(&format!("[{variant}] Panel sistem..."));
    rows.push(scene(dev, "com.android.systemui", variant, "panel-sistem", dir, &home, &|| {
        dev.shell("for i in $(seq 6); do cmd statusbar expand-notifications; sleep 0.8; cmd statusbar expand-settings; sleep 0.8; \
            cmd statusbar collapse; sleep 0.7; done");
    }));
    home();

    // 5) Tetapan: buka & skrol senarai
    ui::info(&format!("[{variant}] Tetapan..."));
    let open_settings = || {
        dev.shell("am force-stop com.android.settings");
        dev.shell("am start -W -a android.settings.SETTINGS");
        sleep(Duration::from_millis(1500));
    };
    rows.push(scene(dev, "com.android.settings", variant, "tetapan", dir, &open_settings, &|| swipes(dev, x, low, top, 10)));
    dev.shell("am force-stop com.android.settings");
    home();
}

pub fn run(dev: &Dev) -> Result<(), String> {
    ui::header("UJIAN KELANCARAN AUTOMATIK (1080p lawan 720p, 2 pusingan)");
    if dev.mode() != Mode::Android {
        dev.wait_patient(&[Mode::Android], 120, "Hidupkan phone, USB debugging ON, sambung kabel...")
            .ok_or("Phone mesti hidup dengan USB debugging ON.")?;
    }
    println!("\n   Tool akan skrol & tarik notifikasi SENDIRI (~6 minit). Semasa ujian:");
    println!("     - buka kunci skrin, letak phone atas meja");
    println!("     - JANGAN sentuh skrin sehingga tool kata SIAP");
    println!("     - skrin akan bertukar ke 720p seketika, kemudian dipulihkan\n");
    ui::pause("Sedia? Buka kunci phone, tekan ENTER");

    let dir = dev.env.dir("logs").join(format!("lancar-auto-{}", crate::now_stamp()));
    fs::create_dir_all(&dir).map_err(|e| e.to_string())?;

    let home = dev.shell("cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN | tail -n 1");
    let launcher = match home.split('/').next().map(|s| s.trim()) {
        Some(p) if p.contains('.') && !p.contains(' ') => p.to_string(),
        _ => "com.android.launcher3".to_string(),
    };

    // simpan keadaan asal pengguna (dipulihkan walau apa pun berlaku)
    let (psize, osize) = parse_pair(&dev.shell("wm size"), "size");
    let (pden, oden) = parse_pair(&dev.shell("wm density"), "density");
    let stay = dev.shell("settings get global stay_on_while_plugged_in");
    dev.shell("settings put global stay_on_while_plugged_in 7");
    dev.shell("input keyevent KEYCODE_WAKEUP");

    let mut rows = vec![];
    let small = match (psize.as_deref().and_then(dims), pden.as_deref().and_then(|d| d.parse::<u32>().ok())) {
        (Some((pw, ph)), Some(d)) => {
            let (sw, sh) = if pw <= ph { (720, ph * 720 / pw) } else { (pw * 720 / ph, 720) };
            Some((sw, sh, (d * 720 + pw.min(ph) / 2) / pw.min(ph)))
        }
        _ => { ui::warn("Saiz/ketumpatan fizikal tidak dapat dibaca: ujian 720p dilangkau."); None }
    };
    // dua pusingan berselang (1080p, 720p, 1080p, 720p): keputusan pelik dapat dikesan
    for round in 1..=2 {
        ui::info(&format!("Pusingan {round}/2"));
        dev.shell("wm size reset");
        dev.shell("wm density reset");
        sleep(Duration::from_secs(4));
        run_variant(dev, &format!("1080p#{round}"), &launcher, &dir, &mut rows);
        if let Some((sw, sh, sd)) = small {
            dev.shell(&format!("wm size {sw}x{sh}"));
            dev.shell(&format!("wm density {sd}"));
            sleep(Duration::from_secs(4));
            run_variant(dev, &format!("720p#{round}"), &launcher, &dir, &mut rows);
        }
    }

    // pulihkan
    match osize { Some(s) => { dev.shell(&format!("wm size {s}")); } None => { dev.shell("wm size reset"); } }
    match oden { Some(d) => { dev.shell(&format!("wm density {d}")); } None => { dev.shell("wm density reset"); } }
    let stay = stay.trim();
    dev.shell(&format!("settings put global stay_on_while_plugged_in {}", if stay.is_empty() || stay == "null" { "0" } else { stay }));
    dev.shell("input keyevent KEYCODE_HOME");

    // jadual
    let mut rep = String::new();
    let mut line = |s: String| { println!("   {s}"); rep += &s; rep.push('\n'); };
    println!();
    line(format!("lancelot-tool {} | renderer={} | uptime={}s | {}", env!("CARGO_PKG_VERSION"),
        dev.prop("debug.hwui.renderer"), dev.shell("cut -d. -f1 /proc/uptime"),
        dev.shell("dumpsys battery | grep -E 'level|temperature' | tr -d ' ' | tr '\\n' ' '")));
    line(format!("{:<8} {:<14} {:>6} {:>7} {:>5} {:>5} {:>5} {:>7} {:>5} {:>5}",
        "skrin", "ujian", "frame", "jank%", "p50", "p90", "p99", "gpu90", "UI", "draw"));
    for r in &rows {
        line(format!("{:<8} {:<14} {:>6} {:>6.2}% {:>5} {:>5} {:>5} {:>7} {:>5} {:>5}",
            r.variant, r.scene, r.frames, r.jank, r.p50, r.p90, r.p99, r.gpu90, r.ui, r.draw));
    }
    if rows.iter().any(|r| r.frames < 50) {
        line("! Sesetengah ujian kurang 50 frame (skrin terkunci/disentuh?). Ulang jika perlu.".into());
    }
    let _ = fs::write(dir.join("HASIL.txt"), &rep);
    println!();
    ui::ok(&format!("SIAP. Hasil: {}", dir.join("HASIL.txt").display()));
    ui::info("Salin jadual di atas (atau isi HASIL.txt) dan hantar kepada Claude.");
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
        let (p, o) = parse_pair("Physical density: 440", "density");
        assert_eq!((p.as_deref(), o), (Some("440"), None));
    }
}
