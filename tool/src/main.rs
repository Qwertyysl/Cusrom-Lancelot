//! lancelot-tool — backup, pasang & baiki CusROM untuk Redmi 9 (lancelot).
//!
//! Tanpa argumen  -> menu.
//! Argumen: setup | backup | backup-full | restore | install | update | doctor | logs | smooth | smoothtest | compat | miui | info

mod autotest;
mod backup;
mod cmd;
mod compat;
mod device;
mod diag;
mod dl;
mod drivers;
mod env;
mod flash;
mod perf;
mod play;
mod release;
mod rescue;
mod services;
mod setup;
mod statusbar;
mod ui;

use device::{Dev, Mode};
use std::time::{SystemTime, UNIX_EPOCH};

/// Cap masa UTC+8 (waktu Malaysia): YYYYMMDD-HHMMSS
pub fn now_stamp() -> String {
    let secs = SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_secs()).unwrap_or(0) as i64 + 8 * 3600;
    let (days, rem) = (secs.div_euclid(86400), secs.rem_euclid(86400));
    // algoritma civil_from_days (Howard Hinnant)
    let z = days + 719468;
    let era = z.div_euclid(146097);
    let doe = z - era * 146097;
    let yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
    let y = yoe + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    let y = if m <= 2 { y + 1 } else { y };
    format!("{y:04}{m:02}{d:02}-{:02}{:02}{:02}", rem / 3600, rem % 3600 / 60, rem % 60)
}

pub fn exit_wait(code: i32) -> ! {
    // launcher .bat sudah ada 'pause' sendiri -> elak tanya dua kali
    if std::env::var_os("LANCELOT_LAUNCHER").is_none() {
        ui::pause_soft("Exit");
    }
    std::process::exit(code)
}

const MENU: &str = "
 \x1b[1;36m==================================================
   LANCELOT TOOL  -  CusROM for Redmi 9
   (c) Muhammad Nazmi a.k.a Sikucing. All rights reserved.
 ==================================================\x1b[0m
   \x1b[1mSTART HERE\x1b[0m
   1. Check & install requirements (drivers, ROM, backup)
   \x1b[1mSAVE FIRST\x1b[0m
   2. Backup IMEI/NV (critical)
   3. Full backup (except personal data)
   4. Restore IMEI/NV from backup
   \x1b[1mINSTALL\x1b[0m
   5. Install CusROM (first time, wipes data)
   6. Update CusROM (keeps data)
   \x1b[1mREPAIR\x1b[0m
   7. Doctor - detect & repair (bootloop, IMEI, VoLTE)
   8. Collect & analyse ROM logs (find the cause)
   9. Restore official MIUI
   11. Smoothness analysis (lag / stutter) + quick fixes
   15. FULL automatic test (smoothness, app launch, 720p, CPU/GPU, logs) -> zip for Claude
   16. ROM/kernel/vendor compatibility test (SELinux, HAL, kernel, boot log) -> zip
   12. Register for Play Protect (Play Store 'uncertified')
   13. Check & fix USB drivers (phone not detected / many ADB in Device Manager)
   14. Check & fix Assistant (no charging notification / CusRom settings missing)
   17. Status bar report (notification icons / media pill missing) -> zip
   \x1b[1mOTHER\x1b[0m
   10. Phone info
   0. Exit
";

pub const COPYRIGHT: &str = "Copyright (c) 2026 Muhammad Nazmi a.k.a Sikucing. All rights reserved.";

fn info(dev: &Dev) -> Result<(), String> {
    let m = dev.mode();
    ui::ok(&format!("Mode: {}", m.name()));
    match m {
        Mode::Android => {
            for (k, p) in [("Model", "ro.product.model"), ("Codename", "ro.product.device"),
                           ("Android", "ro.build.version.release"), ("Build", "ro.build.display.id"),
                           ("CusROM", "ro.cusrom.version"), ("Patch", "ro.build.version.security_patch")] {
                println!("   {k:<10}: {}", dev.prop(p));
            }
            println!("   {:<10}: {}", "Kernel", dev.shell("uname -r"));
            println!("   {:<10}: {}", "Bootloader", if dev.prop("ro.boot.flash.locked") == "0" { "unlocked" } else { "LOCKED / unknown" });
            if let Some(b) = dev.battery() { println!("   {:<10}: {b}%", "Battery"); }
            println!("   {:<10}: {}", "Root", if dev.has_root() { "yes" } else { "no" });
        }
        Mode::Fastboot => {
            for k in ["product", "unlocked", "version"] {
                println!("   {k:<10}: {}", dev.fb_var(k));
            }
        }
        Mode::None => ui::warn("Connect the phone (USB debugging ON) or boot into fastboot."),
        _ => {}
    }
    Ok(())
}

fn run_action(dev: &Dev, a: &str) -> Result<(), String> {
    match a {
        "backup" | "backup-full" => {
            setup::ensure_ready(dev, setup::Purpose::Backup)?;
            backup::run(dev, a == "backup-full").map(|_| ())
        }
        "restore" => backup::restore(dev),
        "install" => flash::install(dev),
        "update" => flash::update(dev),
        "doctor" => rescue::doctor(dev),
        "miui" => rescue::miui_restore(dev),
        "info" => info(dev),
        "setup" => setup::ensure_ready(dev, setup::Purpose::Any),
        "logs" => diag::run(dev),
        "smooth" => perf::run(dev),
        "smoothtest" => autotest::run(dev),
        "compat" => compat::run(dev),
        "statusbar" => statusbar::run(dev),
        "play" => play::run(dev),
        "drivers" => drivers::run(dev),
        "services" => services::check_and_repair(dev).map(|_| ()),
        _ => Err(format!("unknown command: {a}")),
    }
}

fn main() {
    #[cfg(windows)]
    let _ = enable_ansi_support::enable_ansi_support();
    // Jika tool crash: papar sebab & simpan dalam log, jangan tutup tetingkap senyap-senyap
    std::panic::set_hook(Box::new(|info| {
        let msg = format!("INTERNAL ERROR (tool crash): {info}");
        ui::err(&msg);
        ui::err("Take a screenshot of this / send the files in the logs folder.");
        if std::env::var_os("LANCELOT_LAUNCHER").is_none() { ui::pause_soft("Exit"); }
    }));
    match std::env::args().nth(1).as_deref() {
        Some("--version") | Some("-V") => { println!("lancelot-tool {}\n{COPYRIGHT}", env!("CARGO_PKG_VERSION")); return; }
        Some("--help") | Some("-h") => {
            println!("lancelot-tool {}  {COPYRIGHT}\nUsage: lancelot-tool [ACTION]\nWithout an action, the menu is shown.\nActions: setup backup backup-full restore install update doctor logs miui info smooth smoothtest compat play drivers services statusbar",
                env!("CARGO_PKG_VERSION"));
            return;
        }
        _ => {}
    }
    println!("\x1b[1mlancelot-tool v{}\x1b[0m  {COPYRIGHT}", env!("CARGO_PKG_VERSION"));
    release::check_tool_update();
    let e = env::setup();
    let dev = Dev::new(&e);

    if let Some(a) = std::env::args().nth(1) {
        let r = run_action(&dev, &a);
        if let Err(m) = &r { ui::err(m); }
        exit_wait(if r.is_ok() { 0 } else { 1 });
    }
    loop {
        println!("{MENU}");
        let act = match ui::ask("Choose:").as_str() {
            "1" => "setup", "2" => "backup", "3" => "backup-full", "4" => "restore",
            "5" => "install", "6" => "update", "7" => "doctor", "8" => "logs", "9" => "miui", "10" => "info", "11" => "smooth", "12" => "play", "13" => "drivers", "14" => "services", "15" => "smoothtest", "16" => "compat", "17" => "statusbar",
            "0" => return,
            _ => continue,
        };
        match run_action(&dev, act) {
            Ok(()) => {}
            Err(m) => {
                ui::err(&m);
                ui::info(&format!("Full log: {}", e.home.join("logs").display()));
            }
        }
        ui::pause("Back to menu");
    }
}
