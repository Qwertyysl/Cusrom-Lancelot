//! Ujian kelancaran AUTOMATIK: tool sendiri skrol pelancar, tarik bar notifikasi dan skrol
//! Tetapan (input swipe melalui adb), pada 1080p dan 720p, kemudian papar satu jadual.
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

fn run_variant(dev: &Dev, variant: &str, launcher: &str, dir: &std::path::Path, rows: &mut Vec<Row>) {
    let (phys, ovr) = parse_pair(&dev.shell("wm size"), "size");
    let Some((w, h)) = ovr.or(phys).as_deref().and_then(dims) else {
        ui::warn("Saiz skrin tidak dapat dibaca, langkau.");
        return;
    };
    let (x, top, mid, low) = (w / 2, h / 5, h / 2, h * 4 / 5);

    // 1) Pelancar: buka laci app, skrol
    ui::info(&format!("[{variant}] Pelancar: skrol laci app..."));
    dev.shell("input keyevent KEYCODE_HOME");
    sleep(Duration::from_millis(800));
    dev.shell(&format!("input swipe {x} {} {x} {top} 250", h * 9 / 10));
    sleep(Duration::from_millis(800));
    dev.shell(&format!("dumpsys gfxinfo {launcher} reset"));
    swipes(dev, x, low, top, 12);
    rows.push(collect(dev, launcher, variant, "pelancar", dir));
    dev.shell("input keyevent KEYCODE_HOME");
    sleep(Duration::from_millis(600));

    // 2) Bar notifikasi: tarik turun / Tetapan Pantas / tutup
    ui::info(&format!("[{variant}] Bar notifikasi: tarik turun & naik..."));
    dev.shell("dumpsys gfxinfo com.android.systemui reset");
    dev.shell(&format!("for i in $(seq 8); do input swipe {x} 2 {x} {mid} 220; sleep 0.4; input swipe {x} 2 {x} {low} 220; sleep 0.4; \
        cmd statusbar collapse; sleep 0.5; done"));
    rows.push(collect(dev, "com.android.systemui", variant, "notifikasi", dir));

    // 3) Tetapan: buka & skrol senarai
    ui::info(&format!("[{variant}] Tetapan: buka & skrol..."));
    dev.shell("am start -W -a android.settings.SETTINGS");
    sleep(Duration::from_millis(1200));
    dev.shell("dumpsys gfxinfo com.android.settings reset");
    swipes(dev, x, low, top, 12);
    rows.push(collect(dev, "com.android.settings", variant, "tetapan", dir));
    dev.shell("am force-stop com.android.settings");
    dev.shell("input keyevent KEYCODE_HOME");
}

pub fn run(dev: &Dev) -> Result<(), String> {
    ui::header("UJIAN KELANCARAN AUTOMATIK (1080p lawan 720p)");
    if dev.mode() != Mode::Android {
        dev.wait_patient(&[Mode::Android], 120, "Hidupkan phone, USB debugging ON, sambung kabel...")
            .ok_or("Phone mesti hidup dengan USB debugging ON.")?;
    }
    println!("\n   Tool akan skrol & tarik notifikasi SENDIRI (~3 minit). Semasa ujian:");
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
    // 1080p (saiz asal panel)
    dev.shell("wm size reset");
    dev.shell("wm density reset");
    sleep(Duration::from_secs(3));
    run_variant(dev, "1080p", &launcher, &dir, &mut rows);
    // 720p (ketumpatan diskala sama nisbah -> susun atur sama)
    if let (Some((pw, ph)), Some(d)) = (psize.as_deref().and_then(dims), pden.as_deref().and_then(|d| d.parse::<u32>().ok())) {
        let (sw, sh) = if pw <= ph { (720, ph * 720 / pw) } else { (pw * 720 / ph, 720) };
        let sd = (d * 720 + pw.min(ph) / 2) / pw.min(ph);
        dev.shell(&format!("wm size {sw}x{sh}"));
        dev.shell(&format!("wm density {sd}"));
        sleep(Duration::from_secs(4));
        run_variant(dev, "720p", &launcher, &dir, &mut rows);
    } else {
        ui::warn("Saiz/ketumpatan fizikal tidak dapat dibaca: ujian 720p dilangkau.");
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
    line(format!("{:<6} {:<11} {:>6} {:>7} {:>5} {:>5} {:>5} {:>7} {:>5} {:>5}",
        "skrin", "ujian", "frame", "jank%", "p50", "p90", "p99", "gpu90", "UI", "draw"));
    for r in &rows {
        line(format!("{:<6} {:<11} {:>6} {:>6.2}% {:>5} {:>5} {:>5} {:>7} {:>5} {:>5}",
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
