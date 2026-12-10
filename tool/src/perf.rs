//! Analisa kelancaran (jank): ukur frame yang lambat semasa pengguna guna phone,
//! rekod frekuensi CPU / boost / suhu / memori, cari punca & tawar pembaikan segera.
//! Hasil: logs/smooth-<masa>/ (data mentah) + LANCAR.txt (ringkasan).

use crate::device::{Dev, Mode};
use crate::ui;
use std::fs;

#[derive(Default, Debug)]
pub struct Gfx {
    pub pkg: String,
    pub total: u64,
    pub janky: u64,
    pub p50: u32,
    pub p90: u32,
    pub p99: u32,
    pub slow_ui: u64,
    pub slow_draw: u64,
    pub slow_bitmap: u64,
    pub deadline_missed: u64,
    pub pipeline: String,
}

pub fn num_after(text: &str, key: &str) -> u64 {
    text.lines().find_map(|l| l.trim().strip_prefix(key)).and_then(|v| {
        v.trim().split(|c: char| !c.is_ascii_digit()).find(|s| !s.is_empty()).and_then(|n| n.parse().ok())
    }).unwrap_or(0)
}

pub fn parse_gfx(pkg: &str, t: &str) -> Gfx {
    let pct = |k: &str| num_after(t, k) as u32;
    Gfx {
        pkg: pkg.into(),
        total: num_after(t, "Total frames rendered:"),
        janky: num_after(t, "Janky frames:"),
        p50: pct("50th percentile:"),
        p90: pct("90th percentile:"),
        p99: pct("99th percentile:"),
        slow_ui: num_after(t, "Number Slow UI thread:"),
        slow_draw: num_after(t, "Number Slow issue draw commands:"),
        slow_bitmap: num_after(t, "Number Slow bitmap uploads:"),
        deadline_missed: num_after(t, "Number Frame deadline missed:"),
        pipeline: t.lines().find(|l| l.contains("Pipeline=")).map(|l| l.trim().to_string()).unwrap_or_default(),
    }
}

pub fn run(dev: &Dev) -> Result<(), String> {
    ui::header("SMOOTHNESS ANALYSIS (JANK)");
    if dev.mode() != Mode::Android {
        dev.wait_patient(&[Mode::Android], 120, "Power on the phone, USB debugging ON (Settings > About > tap Build number 7x > Developer options), connect the cable...")
            .ok_or("The phone must be on with USB debugging ON.")?;
    }
    let dir = dev.env.dir("logs").join(format!("smooth-{}", crate::now_stamp()));
    fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    let save = |n: &str, t: &str| { let _ = fs::write(dir.join(n), t); };

    // ---- keadaan sebelum ujian
    let home = dev.shell("cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN | tail -n 1");
    let launcher = match home.split('/').next().map(|s| s.trim()) {
        Some(p) if p.contains('.') && !p.contains(' ') => p.to_string(),
        _ => "com.android.launcher3".to_string(),
    };
    let pkgs = vec!["com.android.systemui".to_string(), launcher.clone()];
    for p in &pkgs { dev.shell(&format!("dumpsys gfxinfo {p} reset")); }
    let uptime = dev.shell("cat /proc/uptime | cut -d' ' -f1");

    println!("\n   Now USE the phone for ~40 seconds as usual:");
    println!("     - scroll the home screen & app drawer up/down");
    println!("     - pull the notification shade down/up a few times");
    println!("     - open & close 2-3 apps (Settings, Play Store)\n");
    ui::pause("Ready? Press ENTER then start using the phone");

    // sampel CPU / boost / suhu setiap saat semasa pengguna guna phone (~40s)
    ui::info("Recording... (use the phone now, don't wait for the tool)");
    let sampler = "for i in $(seq 40); do \
        f0=$(cat /sys/devices/system/cpu/cpufreq/policy0/scaling_cur_freq 2>/dev/null); \
        f6=$(cat /sys/devices/system/cpu/cpufreq/policy6/scaling_cur_freq 2>/dev/null); \
        ta=$(cat /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null); \
        gpu=$(cat /sys/kernel/ged/hal/current_freqency 2>/dev/null | tr -d '\\n'); \
        echo \"$i $f0 $f6 $ta $gpu\"; sleep 1; done";
    let samples = dev.adb(&["shell", sampler]).text;
    save("cpu-samples.txt", &samples);
    // tekanan CPU/memori/IO (PSI) sejurus selepas guna: avg10 tinggi = punca sentakan
    let psi = dev.shell("for r in cpu memory io; do echo \"$r: $(head -n1 /proc/pressure/$r 2>/dev/null)\"; done");
    save("pressure.txt", &psi);
    let top = dev.shell("top -b -n 1 -m 12");
    save("top.txt", &top);

    // ---- kumpul hasil
    let mut gfx = vec![];
    for p in &pkgs {
        let t = dev.shell(&format!("dumpsys gfxinfo {p}"));
        save(&format!("gfxinfo-{p}.txt"), &t);
        gfx.push(parse_gfx(p, &t));
    }
    let scales: Vec<String> = ["window_animation_scale", "transition_animation_scale", "animator_duration_scale"]
        .iter().map(|k| dev.shell(&format!("settings get global {k}"))).collect();
    let thermal = dev.shell("dumpsys thermalservice | grep -iE 'Thermal Status|mStatus|Current temperatures' | head -5");
    let meminfo = dev.shell("cat /proc/meminfo | grep -E 'MemTotal|MemAvailable|SwapTotal|SwapFree'");
    let dexopt = dev.shell("ps -A -o NAME | grep -cE 'dex2oat'");
    let renderer = dev.prop("debug.hwui.renderer");
    let use_vk = dev.prop("ro.hwui.use_vulkan");
    let ged = dev.shell("echo margin=$(cat /sys/kernel/ged/hal/dvfs_margin_value 2>/dev/null) step=$(cat /sys/kernel/ged/hal/loading_base_dvfs_step 2>/dev/null)");
    let wmsize = dev.shell("wm size; wm density").replace('\n', " | ");
    // komposisi: lapisan CLIENT = GPU terpaksa gubah (kos tambahan), DEVICE = HWC
    let comp = dev.shell("dumpsys SurfaceFlinger | grep -oE 'composition type *[:=]? *[A-Z_]+|Composition type *[:=]? *[A-Z_]+' | sort | uniq -c");
    save("sf-composition.txt", &comp);
    let ph = dev.shell("grep -c 'TAUclampMin' /vendor/etc/powerhint.json; grep -o '\"1275000\"' /vendor/etc/powerhint.json | head -1");
    // bajet frame (VsyncConfiguration) & ADPF power HAL — untuk banding sebelum/selepas tuning ROM
    save("vsync-adpf.txt", &format!("{}\n\n{}\n\nphase_app={}",
        dev.shell("dumpsys SurfaceFlinger | grep -iE -m12 'duration|offset'"),
        dev.shell("dumpsys android.hardware.power.IPower/default 2>/dev/null | head -n 60"),
        dev.prop("ro.surface_flinger.vsync_event_phase_offset_ns")));
    let refresh = dev.shell("dumpsys display | grep -m3 -oE 'supportedModes [^]]*\\]|renderFrameRate [0-9.]*|refreshRate=[0-9.]*'");
    save("info.txt", &format!("launcher={launcher}\nuptime={uptime}\nscales={scales:?}\nthermal={thermal}\nmem={meminfo}\ndex2oat={dexopt}\nrenderer={renderer}\nuse_vulkan={use_vk}\nged={ged}\nwm={wmsize}\npsi={psi}\npowerhint={ph}\nrefresh={refresh}\n"));

    // CPU sampel
    let mut f0s = vec![]; let mut f6s = vec![]; let mut boosted = 0; let mut n = 0;
    for l in samples.lines() {
        let f: Vec<&str> = l.split_whitespace().collect();
        if f.len() < 3 { continue; }
        let (Ok(a), Ok(b)) = (f[1].parse::<u64>(), f[2].parse::<u64>()) else { continue };
        n += 1; f0s.push(a); f6s.push(b);
        // uclamp.min top-app: "50.00" / "max" / "0.00"
        let ta = f.get(3).map(|x| if *x == "max" { 100.0 } else { x.parse::<f32>().unwrap_or(0.0) }).unwrap_or(0.0);
        if ta > 0.0 { boosted += 1; }
    }
    let avg = |v: &Vec<u64>| if v.is_empty() { 0 } else { v.iter().sum::<u64>() / v.len() as u64 / 1000 };
    let max = |v: &Vec<u64>| v.iter().max().copied().unwrap_or(0) / 1000;

    // ---- analisa
    let mut rep = String::new();
    let mut fixes: Vec<(&str, String)> = vec![];
    let mut line = |s: String| { println!("   {s}"); rep += &s; rep.push('\n'); };
    println!();
    for g in &gfx {
        let jp = if g.total > 0 { g.janky * 100 / g.total } else { 0 };
        line(format!("{:<26} frame {:>5} | jank {:>3}% | p50 {}ms p90 {}ms p99 {}ms | slow UI {} | slow draw {} | slow bitmap {} | deadline missed {}",
            g.pkg, g.total, jp, g.p50, g.p90, g.p99, g.slow_ui, g.slow_draw, g.slow_bitmap, g.deadline_missed));
    }
    if let Some(g) = gfx.first() { if !g.pipeline.is_empty() { line(format!("Renderer: {}", g.pipeline)); } }
    line(format!("Little CPU avg {} MHz (max {}) | Big CPU avg {} MHz (max {}) | samples {n}, top-app boost active {boosted}x",
        avg(&f0s), max(&f0s), avg(&f6s), max(&f6s)));
    line(format!("Animation: {} | dex2oat running: {} | uptime {}s", scales.join("/"), dexopt.trim(), uptime.split('.').next().unwrap_or("?")));
    line(format!("Memory: {}", meminfo.replace('\n', " | ")));
    if !thermal.is_empty() { line(format!("Thermal: {}", thermal.replace('\n', " | "))); }
    if !refresh.is_empty() { line(format!("Display: {}", refresh.replace('\n', " | "))); }
    line(format!("Render size: {} | renderer prop='{}' ro.hwui.use_vulkan='{}' | GED {}", wmsize.trim(), renderer.trim(), use_vk.trim(), ged.trim()));
    if !psi.trim().is_empty() { line(format!("Pressure (PSI): {}", psi.trim().replace('\n', " | "))); }
    if !comp.trim().is_empty() { line(format!("SF composition: {}", comp.split_whitespace().collect::<Vec<_>>().join(" "))); }
    let blur_off = dev.shell("settings get global disable_window_blurs").trim() == "1"
        || dev.prop("ro.surface_flinger.supports_background_blur") == "0";
    line(format!("Window blur: {}", if blur_off { "OFF" } else { "ON (expensive for the Mali-G52 GPU)" }));
    line(String::new());

    let total: u64 = gfx.iter().map(|g| g.total).sum();
    let janky: u64 = gfx.iter().map(|g| g.janky).sum();
    let jank_pct = if total > 0 { janky * 100 / total } else { 0 };
    let up: u64 = uptime.split('.').next().and_then(|s| s.parse().ok()).unwrap_or(99999);
    let compiling = dexopt.trim().parse::<u32>().unwrap_or(0) > 0;

    if total < 50 {
        line("! Too few frames recorded — repeat and use the phone more actively while recording.".into());
    }
    let verdict = if total < 50 { "NOT ENOUGH DATA" } else {
        match jank_pct { 0..=5 => "SMOOTH", 6..=15 => "MODERATE", _ => "STUTTERING" } };
    line(format!("RESULT: {verdict} ({jank_pct}% slow frames)"));

    if compiling {
        line("MAJOR CAUSE: the system is compiling apps (dex2oat). Normal for the first 1-2 hours after install.".into());
    }
    if compiling || up < 3 * 3600 {
        fixes.push(("Compile all apps NOW (10-20 min, keep charging)", "cmd package bg-dexopt-job".into()));
    }
    let gpu90: u32 = gfx.iter().map(|g| num_after(&fs::read_to_string(dir.join(format!("gfxinfo-{}.txt", g.pkg))).unwrap_or_default(), "90th gpu percentile:") as u32).max().unwrap_or(0);
    if gpu90 > 16 {
        line(format!("Slow GPU: 90% of frames need up to {gpu90} ms of GPU (60fps limit = 16.6 ms)."));
        if !wmsize.contains("Override size") {
            line("Suggestion: turn on Smooth Mode (720p) in CusRom Optimize > Smoothness.".into());
        }
    }
    if !blur_off {
        fixes.push(("Turn off window blur (the biggest GPU load; new CusROM turns it off by default)",
            "settings put global disable_window_blurs 1".into()));
    }
    fixes.push(("Show battery percentage in the status bar",
        "content insert --uri content://lineagesettings/system --bind name:s:status_bar_show_battery_percent --bind value:s:2; settings put system status_bar_show_battery_percent 1".into()));
    if renderer.trim() == "skiavk" {
        // Driver Vulkan Mali G52 (r32p1) melukis bucu bulat/teks dengan salah -> kembalikan ke OpenGL
        line("Vulkan renderer active — the cause of odd-looking PIN buttons/keyboard. Revert to default.".into());
        fixes.push(("Revert the UI renderer to default (OpenGL)", "setprop debug.hwui.renderer skiagl".into()));
    }
    fixes.push(("Compile SystemUI & launcher in 'speed' mode (less stutter when scrolling/pulling notifications)",
        format!("cmd package compile -m speed -f com.android.systemui; cmd package compile -m speed -f {launcher}")));
    if scales.iter().any(|s| s.trim() != "0.75") {
        line("Animation is not 0.75x — restart once (CusRom sets it back to 0.75x on the next boot).".into());
        fixes.push(("Set animation to 0.75x", "settings put global window_animation_scale 0.75; settings put global transition_animation_scale 0.75; settings put global animator_duration_scale 0.75".into()));
    }
    let slow_ui: u64 = gfx.iter().map(|g| g.slow_ui).sum();
    let slow_draw: u64 = gfx.iter().map(|g| g.slow_draw + g.deadline_missed).sum();
    if slow_ui > slow_draw && jank_pct > 5 {
        line("Pattern: slow UI thread (CPU) -> the CPU boost tuning needs to be raised in the ROM.".into());
    } else if slow_draw > 0 && jank_pct > 5 {
        line("Pattern: slow drawing/GPU -> the renderer & GPU frequency need checking in the ROM.".into());
    }
    if avg(&f6s) < 1100 && jank_pct > 10 {
        line("The big CPU rarely ramps up during interaction — boost may be too low ('balanced' tuning).".into());
    }
    if thermal.to_lowercase().contains("severe") || thermal.to_lowercase().contains("critical") {
        line("The phone is hot & throttling — let it cool down first.".into());
    }
    let _ = fs::write(dir.join("SMOOTH.txt"), &rep);

    // ---- pembaikan segera (selamat, tiada root, boleh diulang)
    println!();
    ui::ok(&format!("Data saved: {}", dir.display()));
    if !fixes.is_empty() {
        println!("\n   Safe quick fixes (no data lost):");
        for (i, (d, _)) in fixes.iter().enumerate() { println!("    {}. {d}", i + 1); }
        let ch = ui::ask("Choose numbers (e.g. 1,2), A = all, ENTER = skip:").to_uppercase();
        let picks: Vec<usize> = if ch == "A" { (0..fixes.len()).collect() } else {
            ch.split([',', ' ']).filter_map(|s| s.trim().parse::<usize>().ok()).map(|n| n.wrapping_sub(1)).filter(|n| *n < fixes.len()).collect()
        };
        for i in picks {
            let (d, c) = &fixes[i];
            ui::info(&format!("{d} ... (please wait, don't unplug the cable)"));
            let o = crate::cmd::run(&dev.env.adb, &["shell", c], 3600);
            let _ = fs::write(dir.join(format!("fix-{}.txt", i + 1)), &o.text);
            if o.ok() { ui::ok(&format!("Done: {d}")) } else { ui::warn(&format!("{d}: {}", o.text.lines().last().unwrap_or(""))) }
        }
        ui::info("After the fixes, restart the phone and run this analysis again to compare.");
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn gfx_parse() {
        let t = "Stats since: 123ns\nTotal frames rendered: 1520\nJanky frames: 312 (20.53%)\n\
                 50th percentile: 9ms\n90th percentile: 21ms\n95th percentile: 28ms\n99th percentile: 53ms\n\
                 Number Missed Vsync: 40\nNumber High input latency: 2\nNumber Slow UI thread: 150\n\
                 Number Slow bitmap uploads: 3\nNumber Slow issue draw commands: 80\nNumber Frame deadline missed: 201\n\
                 Pipeline=Skia (OpenGL)\n";
        let g = parse_gfx("x", t);
        assert_eq!((g.total, g.janky, g.p50, g.p90, g.p99), (1520, 312, 9, 21, 53));
        assert_eq!((g.slow_ui, g.slow_draw, g.slow_bitmap, g.deadline_missed), (150, 80, 3, 201));
        assert!(g.pipeline.contains("OpenGL"));
    }
}
