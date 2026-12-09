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
mod drivers;
mod env;
mod flash;
mod perf;
mod play;
mod release;
mod rescue;
mod services;
mod setup;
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
        ui::pause_soft("Tekan ENTER untuk keluar");
    }
    std::process::exit(code)
}

const MENU: &str = "
 \x1b[1;36m==================================================
   LANCELOT TOOL  -  CusROM untuk Redmi 9
 ==================================================\x1b[0m
   \x1b[1mMULA DI SINI\x1b[0m
   1. Semak & pasang keperluan (driver, ROM, backup)
   \x1b[1mSELAMATKAN DULU\x1b[0m
   2. Backup IMEI/NV (kritikal)
   3. Backup penuh (kecuali data peribadi)
   4. Restore IMEI/NV dari backup
   \x1b[1mPASANG\x1b[0m
   5. Pasang CusROM (kali pertama, padam data)
   6. Update CusROM (data kekal)
   \x1b[1mBAIKI\x1b[0m
   7. Doktor - kesan & baiki (bootloop, IMEI, VoLTE)
   8. Kumpul & analisa log ROM (cari punca masalah)
   9. Pulih ke MIUI rasmi
   11. Analisa kelancaran (lag / tersekat) + pembaikan segera
   15. UJIAN PENUH automatik (lancar, buka app, 720p, CPU/GPU, log) -> zip untuk Claude
   16. Ujian keserasian ROM/kernel/vendor (SELinux, HAL, kernel, log boot) -> zip
   12. Daftar Play Protect (Play Store 'uncertified')
   13. Semak & baiki driver USB (phone tak dikesan / banyak ADB dalam Device Manager)
   14. Semak & baiki Assistant (tiada notifikasi cas / tetapan CusRom hilang)
   \x1b[1mLAIN\x1b[0m
   10. Info phone
   0. Keluar
";

fn info(dev: &Dev) -> Result<(), String> {
    let m = dev.mode();
    ui::ok(&format!("Mod: {}", m.name()));
    match m {
        Mode::Android => {
            for (k, p) in [("Model", "ro.product.model"), ("Codename", "ro.product.device"),
                           ("Android", "ro.build.version.release"), ("Build", "ro.build.display.id"),
                           ("CusROM", "ro.cusrom.version"), ("Patch", "ro.build.version.security_patch")] {
                println!("   {k:<10}: {}", dev.prop(p));
            }
            println!("   {:<10}: {}", "Kernel", dev.shell("uname -r"));
            println!("   {:<10}: {}", "Bootloader", if dev.prop("ro.boot.flash.locked") == "0" { "unlocked" } else { "LOCKED / tak pasti" });
            if let Some(b) = dev.battery() { println!("   {:<10}: {b}%", "Bateri"); }
            println!("   {:<10}: {}", "Root", if dev.has_root() { "ya" } else { "tidak" });
        }
        Mode::Fastboot => {
            for k in ["product", "unlocked", "version"] {
                println!("   {k:<10}: {}", dev.fb_var(k));
            }
        }
        Mode::None => ui::warn("Sambungkan phone (USB debugging ON) atau masuk fastboot."),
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
        "play" => play::run(dev),
        "drivers" => drivers::run(dev),
        "services" => services::check_and_repair(dev).map(|_| ()),
        _ => Err(format!("arahan tak dikenali: {a}")),
    }
}

fn main() {
    #[cfg(windows)]
    let _ = enable_ansi_support::enable_ansi_support();
    // Jika tool crash: papar sebab & simpan dalam log, jangan tutup tetingkap senyap-senyap
    std::panic::set_hook(Box::new(|info| {
        let msg = format!("RALAT DALAMAN (tool crash): {info}");
        ui::err(&msg);
        ui::err("Ambil gambar skrin ini / hantar fail dalam folder logs.");
        if std::env::var_os("LANCELOT_LAUNCHER").is_none() { ui::pause_soft("Tekan ENTER untuk keluar"); }
    }));
    println!("\x1b[1mlancelot-tool v{}\x1b[0m", env!("CARGO_PKG_VERSION"));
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
        let act = match ui::ask("Pilih:").as_str() {
            "1" => "setup", "2" => "backup", "3" => "backup-full", "4" => "restore",
            "5" => "install", "6" => "update", "7" => "doctor", "8" => "logs", "9" => "miui", "10" => "info", "11" => "smooth", "12" => "play", "13" => "drivers", "14" => "services", "15" => "smoothtest", "16" => "compat",
            "0" => return,
            _ => continue,
        };
        match run_action(&dev, act) {
            Ok(()) => {}
            Err(m) => {
                ui::err(&m);
                ui::info(&format!("Log penuh: {}", e.home.join("logs").display()));
            }
        }
        ui::pause("Kembali ke menu");
    }
}
