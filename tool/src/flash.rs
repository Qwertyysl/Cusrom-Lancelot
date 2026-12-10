//! Pasang / update CusROM dengan semakan awal, pengesanan masalah & pembaikan automatik.

use crate::backup;
use crate::cmd;
use crate::device::{Allow, Dev, Mode, CODENAMES};
use crate::env::{self, Env};
use crate::release::{self, Release};
use crate::ui;
use std::fs;
use std::thread;
use std::time::{Duration, Instant};

// ------------------------------------------------------------------ semakan awal

pub struct Checks { pub on_cusrom: bool, pub android: String, pub in_recovery: bool }

/// Semakan sebelum flash. Err = berhenti (dengan sebab & cara baiki).
pub fn preflight(dev: &Dev, need_backup: bool) -> Result<Checks, String> {
    ui::info("Detecting the phone...");
    let mode = match dev.mode() {
        Mode::None | Mode::Offline => dev.wait(&[Mode::Android, Mode::Fastboot, Mode::Recovery, Mode::Sideload], 90,
            "Connect the phone (USB debugging ON) or enter FASTBOOT (Volume DOWN + Power)...")
            .ok_or("Phone not detected.\n   FIX: original data cable, another USB port, install the drivers (README > Drivers).")?,
        Mode::Unauthorized if dev.ask_if_recovery() => Mode::Recovery,
        Mode::Unauthorized => dev.wait(&[Mode::Android], 60, "Press 'Allow' on the phone screen...")
            .ok_or("USB debugging is not allowed on the phone.")?,
        m => m,
    };
    ui::ok(&format!("Mode: {}", mode.name()));
    let mut c = Checks { on_cusrom: false, android: String::new(),
                         in_recovery: matches!(mode, Mode::Recovery | Mode::Sideload) };
    if c.in_recovery {
        ui::warn("Phone is in recovery — model/battery/firmware checks skipped (already checked earlier).");
    }

    if mode == Mode::Android {
        let code = dev.prop("ro.product.device");
        let code2 = dev.prop("ro.build.product");
        if !CODENAMES.iter().any(|n| *n == code || *n == code2) {
            return Err(format!("This phone is '{code}', not a Redmi 9 (lancelot). Tool stopped — this ROM would damage another phone."));
        }
        ui::ok(&format!("Phone: {} ({code})", dev.prop("ro.product.model")));
        if dev.prop("ro.boot.flash.locked") == "1" || dev.prop("ro.boot.verifiedbootstate") == "green" {
            return Err("The bootloader is still LOCKED. Unlock it first with Mi Unlock (README > Unlock).".into());
        }
        ui::ok("Bootloader: unlocked");
        if let Some(b) = dev.battery() {
            if b < 50 { return Err(format!("Battery {b}% — charge to at least 50% first (phone dying while flashing = danger).")); }
            ui::ok(&format!("Battery: {b}%"));
        }
        c.android = dev.prop("ro.build.version.release");
        c.on_cusrom = is_cusrom(dev);
        let miui = dev.prop("ro.miui.ui.version.name");
        if c.on_cusrom {
            ui::ok(&format!("Currently on CusROM {}", dev.prop("ro.cusrom.version")));
        } else if !miui.is_empty() {
            if c.android != "12" {
                return Err(format!("Current firmware is MIUI {miui} / Android {}. MIUI 13 (Android 12) is required first.\n   \
                    FIX: update MIUI to the latest version (V13.x) via Settings > About phone, then try again.", c.android));
            }
            ui::ok(&format!("Firmware: MIUI {miui} / Android 12 — suitable"));
        } else {
            ui::warn(&format!("Currently on another ROM (Android {}). The firmware may not be suitable.", c.android));
            ui::warn("If it fails/bootloops after installing: Doctor menu > Restore MIUI, then try again.");
            if !ui::yes("Continue anyway?", false) { return Err("Cancelled.".into()); }
        }
    } else if mode == Mode::Fastboot {
        let p = dev.fb_var("product");
        if p.is_empty() {
            return Err("Cannot read 'product' from fastboot — cannot confirm this phone is lancelot.\n   \
                FIX: unplug & replug the cable (USB 2.0 port at the back of the PC), then try again.".into());
        }
        if !CODENAMES.contains(&p.as_str()) {
            return Err(format!("Fastboot reports product '{p}', not lancelot. Stopping."));
        }
        match dev.fb_var("unlocked").as_str() {
            "yes" => {}
            "no" => return Err("The bootloader is LOCKED. Unlock it first with Mi Unlock.".into()),
            u => {
                // Sesetengah bootloader MTK tak kenal 'getvar unlocked' -> jangan sekat terus, tanya
                ui::warn(&format!("Fastboot did not confirm the unlock status (reported '{u}')."));
                if !ui::yes("Are you SURE this phone's bootloader is already unlocked (Mi Unlock)?", false) {
                    return Err("Cancelled. Boot the phone into Android & use USB debugging so the tool can check.".into());
                }
            }
        }
        ui::ok("Fastboot: lancelot, unlocked");
        ui::warn("Phone is in fastboot — cannot check battery & firmware. Make sure the battery is > 50%.");
    }

    if need_backup {
        match backup::has_valid(dev) {
            Some(b) => ui::ok(&format!("IMEI/NV backup present: {}", b.file_name().unwrap().to_string_lossy())),
            None => {
                ui::warn("No IMEI/NV backup yet. This is REQUIRED before the first install.");
                if ui::yes("Make a backup now?", true) {
                    backup::run(dev, false)?;
                    dev.wait(&[Mode::Android, Mode::Fastboot], 300, "Power the phone back on and connect the cable...");
                } else if !ui::confirm_word("Continue WITHOUT a backup? (risk of losing IMEI forever)", "I UNDERSTAND") {
                    return Err("Cancelled — make a backup first (menu 2).".into());
                }
            }
        }
    }
    Ok(c)
}

// ------------------------------------------------------------------ langkah kecil

fn to_fastboot(dev: &Dev) -> Result<(), String> {
    match dev.mode() {
        Mode::Fastboot => return Ok(()),
        Mode::Android | Mode::Recovery | Mode::Sideload => { dev.adb(&["reboot", "bootloader"]); }
        _ => ui::warn("Enter FASTBOOT: power the phone off, hold Volume DOWN + Power."),
    }
    dev.wait_patient(&[Mode::Fastboot], 120, "Waiting for fastboot...")
        .map(|_| ()).ok_or("Fastboot not detected. Windows: install the fastboot driver (README > Drivers).".into())
}

/// Masuk recovery dari fastboot, dengan pembaikan jika MIUI tulis semula recovery.
fn to_recovery_after_flash(dev: &Dev, rel: &Release) -> Result<(), String> {
    for attempt in 1..=3 {
        let o = dev.fb(&["reboot", "recovery"], Allow::Normal);
        if !o.ok() || o.has("unknown") {
            println!("\n   Enter RECOVERY now: hold Volume UP + Power until the 'Redmi' logo appears,\n   then release. DO NOT let the phone boot into the old system.\n");
        }
        match dev.wait(&[Mode::Recovery, Mode::Sideload, Mode::Android, Mode::Unauthorized], 180, "Waiting for recovery...") {
            Some(Mode::Recovery) | Some(Mode::Sideload) => { ui::ok("In CusROM recovery."); return Ok(()); }
            Some(Mode::Unauthorized) if dev.ask_if_recovery() => { ui::ok("In CusROM recovery."); return Ok(()); }
            Some(_) => {
                ui::fix(&format!("Phone booted into the old system — recovery may have been overwritten (attempt {attempt}/3). Reflashing..."));
                to_fastboot(dev)?;
                dev.flash("recovery", &rel.file("recovery.img"), Allow::Normal)?;
                println!("\n   IMPORTANT: right after this, hold Volume UP + Power until the 'Redmi' logo.\n");
            }
            None => {
                ui::warn("Recovery not detected over USB. If the phone screen already shows LineageOS recovery, ignore this.");
                if ui::yes("Is the phone screen showing the recovery menu?", true) { return Ok(()); }
            }
        }
    }
    Err("Failed to enter recovery after 3 attempts.".into())
}

/// adb sideload + kesan keputusan.
fn sideload(dev: &Dev, rel: &Release) -> Result<(), String> {
    for attempt in 1..=2 {
        println!("\n   In recovery choose:  \x1b[1mApply update\x1b[0m  >  \x1b[1mApply from ADB\x1b[0m");
        dev.wait_patient(&[Mode::Sideload], 600, "Waiting for sideload mode...")
            .ok_or("Sideload mode not detected within 10 minutes.")?;
        ui::info("Sending the ROM... (stopping at ~47% or 'Total xfer' is NORMAL)");
        ui::warn("If recovery says 'Signature verification failed' -> choose YES (normal for a custom ROM).");
        let zip = rel.zip();
        let o = cmd::run_live(&dev.env.adb, &["sideload", &zip.to_string_lossy()]);
        let sent = o.ok() || o.has("total xfer") || o.has("failed to read command: success")
            || o.has("failed to read command: no error");
        // cuba baca log recovery untuk keputusan sebenar
        std::thread::sleep(Duration::from_secs(5));
        let log = dev.shell("cat /tmp/recovery.log 2>/dev/null | tail -n 60");
        let verdict = if log.contains("status 0") || log.contains("result was [1.0") {
            Some(true)
        } else if log.contains("E3004") {
            return Err("Recovery says the package is NOT for this phone (E3004). Stopping.".into());
        } else if ["E1001", "E2001", "status 1", "Installation aborted"].iter().any(|k| log.contains(k)) {
            Some(false)
        } else { None };
        let success = match verdict {
            Some(v) => v,
            None if sent => ui::yes("Does the recovery screen show 'Install completed with status 0'?", true),
            None => false,
        };
        if success { ui::ok("ROM installed successfully."); return Ok(()); }
        ui::fix(&format!("Installation did not succeed (attempt {attempt}/2)."));
        if attempt == 1 {
            ui::fix("Re-verifying the ROM file before retrying...");
            rel.verify(&[rel.manifest["zip"].as_str().unwrap_or("").to_string()])?;
        }
    }
    Err("Installation failed twice. Take a photo of the recovery screen & the logs/ files, then use the Doctor menu.".into())
}

/// Pantau boot pertama. Ok(true)=berjaya, Ok(false)=bootloop dikesan.
pub fn monitor_boot(dev: &Dev, minutes: u64, adb_expected: bool) -> bool {
    ui::info(&format!("Monitoring boot (max {minutes} minutes). The first boot can take 5-10 minutes."));
    if !adb_expected {
        ui::info("Press ENTER when you see the Setup / Home screen. The tool detects a bootloop by itself.");
    }
    // ENTER yang ditaip SEBELUM ini (tersesat) tidak dikira sebagai "dah boot".
    // Input dibaca melalui pembaca stdin tunggal (ui) -> tiada jawapan seterusnya ditelan.
    let mut listen = !adb_expected && !ui::drain_input();
    let t0 = Instant::now();
    // Phone mungkin masih dalam recovery/fastboot sehingga pengguna tekan reboot.
    // Bootloop hanya dikira SELEPAS phone keluar dari mod itu sekurang-kurangnya sekali.
    let mut departed = false;
    let mut reminded = false;
    let mut seen_bad = 0;
    while t0.elapsed() < Duration::from_secs(minutes * 60) {
        match dev.mode() {
            Mode::Android => {
                departed = true;
                if dev.prop("sys.boot_completed") == "1" { ui::ok("Android has fully booted."); return true; }
            }
            Mode::Fastboot | Mode::Recovery | Mode::Sideload if departed => {
                seen_bad += 1;
                if seen_bad >= 2 { ui::err("The phone went back to fastboot/recovery by itself — BOOTLOOP detected."); return false; }
            }
            Mode::Fastboot | Mode::Recovery | Mode::Sideload => {
                if !reminded && t0.elapsed() > Duration::from_secs(60) {
                    ui::warn("Phone is still in recovery/fastboot. Choose 'Reboot system now' on the phone screen.");
                    reminded = true;
                }
            }
            _ => departed = true, // tiada sambungan = sedang reboot
        }
        if listen {
            // tunggu 4s sambil dengar ENTER (hanya ENTER sebenar dikira; EOF bukan pengesahan)
            match ui::try_line(Duration::from_secs(4)) {
                Ok(Some(_)) => { ui::log(">> ENTER: user confirmed boot"); return true; }
                Ok(None) => listen = false,
                Err(()) => {}
            }
        } else {
            thread::sleep(Duration::from_secs(4));
        }
    }
    if adb_expected {
        if departed && seen_bad == 0 {
            // USB debugging mati / kabel dicabut: JANGAN terus flash boot lama pada phone yang mungkin sihat
            ui::warn("The phone did not return to fastboot/recovery, but adb cannot confirm the boot.");
            ui::warn("(USB debugging may be off after the update, or the cable came loose.)");
            ui::drain_input();
            return ui::yes("The tool cannot confirm over adb. Has the phone reached the Home screen?", false);
        }
        ui::err("Android did not finish booting within the expected time.");
        return false;
    }
    ui::drain_input();
    ui::yes("Has the phone reached the Setup/Home screen?", false)
}

// ------------------------------------------------------------------ known-good

/// Selepas update/pasang: semak Assistant & kompil app (selepas update, app sistem yang
/// diubah berjalan tanpa kod terkompil -> lag beberapa jam sehingga phone dicas & rehat).
pub fn after_boot(dev: &Dev) {
    if dev.mode() != Mode::Android { return; }
    let _ = crate::services::check_and_repair(dev);
    if ui::yes("Optimise apps now (5-15 minutes, avoids lag after the update)?", true) {
        ui::info("Optimising apps... keep the phone connected. (You can keep using the phone.)");
        let o = crate::cmd::run(&dev.env.adb, &["shell", "cmd package bg-dexopt-job"], 1800);
        if o.ok() { ui::ok("Apps optimised."); } else { ui::warn("Optimisation did not finish — the system will continue while the phone charges."); }
    }
}

pub fn save_known_good(dev: &Dev, rel: &Release) {
    let kg = dev.env.dir("state").join("known_good");
    let _ = fs::create_dir_all(&kg);
    for f in ["boot.img", "dtbo.img", "vbmeta.img", "recovery.img"] {
        let _ = fs::copy(rel.file(f), kg.join(f));
    }
    // serde_json: laluan Windows (\\) mesti di-escape supaya JSON sah
    let cur = serde_json::json!({"tag": rel.tag, "version": rel.version(), "zip": rel.zip().to_string_lossy()});
    let _ = fs::write(dev.env.dir("state").join("current.json"), format!("{cur}\n"));
    ui::ok("Current images saved as 'known-good' for automatic recovery.");
}

/// Tag release yang terpasang (dari state/current.json), jika ada.
pub fn current_tag(env: &Env) -> Option<String> {
    let t = fs::read_to_string(env.home.join("state").join("current.json")).ok()?;
    parse_current_tag(&t)
}

fn parse_current_tag(t: &str) -> Option<String> {
    if let Ok(v) = serde_json::from_str::<serde_json::Value>(t) {
        return v["tag"].as_str().filter(|s| !s.is_empty()).map(|s| s.to_string());
    }
    // fail lama ditulis tanpa escape (laluan Windows '\' -> JSON tak sah): cari "tag":"..." terus
    let i = t.find("\"tag\":\"")? + 7;
    let tag: String = t[i..].chars().take_while(|c| *c != '"').collect();
    (!tag.is_empty()).then_some(tag)
}

/// Pembaikan automatik tahap 1: flash semula boot/dtbo/vbmeta yang diketahui baik.
/// Ok(true) jika sekurang-kurangnya satu imej known-good LAMA (berbeza dari release ini) digunakan.
pub fn auto_fix_boot(dev: &Dev, rel: &Release) -> Result<bool, String> {
    ui::fix("Automatic repair: reflashing valid boot, dtbo & vbmeta...");
    let kg = dev.env.dir("state").join("known_good");
    to_fastboot(dev)?;
    let mut used_old = false;
    for part in ["vbmeta", "dtbo", "boot"] {
        let mut img = kg.join(format!("{part}.img"));
        let new = rel.file(&format!("{part}.img"));
        if img.is_file() {
            let same = env::sha256_file(&img).ok().zip(env::sha256_file(&new).ok()).map(|(a, b)| a == b).unwrap_or(false);
            if !same { used_old = true; }
        } else {
            img = new;
        }
        dev.flash(part, &img, Allow::Normal)?;
    }
    dev.fb(&["reboot"], Allow::Normal);
    Ok(used_old)
}

/// Pembaikan automatik tahap 1b: kernel custom disyaki — guna boot & vbmeta ASAL (stok).
/// Ok(false) jika release tiada imej stok.
pub fn fallback_stock_kernel(dev: &Dev, rel: &Release) -> Result<bool, String> {
    let (b, v) = (rel.file("boot-stock.img"), rel.file("vbmeta-stock.img"));
    if !b.is_file() || !v.is_file() { return Ok(false); }
    ui::fix("Automatic repair: switching to the STOCK kernel (data kept)...");
    to_fastboot(dev)?;
    dev.flash("vbmeta", &v, Allow::Normal)?;
    dev.flash("dtbo", &rel.file("dtbo.img"), Allow::Normal)?;
    dev.flash("boot", &b, Allow::Normal)?;
    dev.fb(&["reboot"], Allow::Normal);
    Ok(true)
}

// ------------------------------------------------------------------ aliran utama

pub fn install(dev: &Dev) -> Result<(), String> {
    ui::header("INSTALL CusROM (CLEAN — DATA WIPED)");
    let total = 6;
    ui::step(1, total, "Check PC & phone readiness");
    crate::setup::ensure_ready(dev, crate::setup::Purpose::Install)?;
    let c = preflight(dev, true)?;
    if c.on_cusrom && ui::yes("Already on CusROM. Only UPDATE instead (data kept)?", true) {
        return update(dev);
    }
    ui::step(2, total, "Get the ROM & verify checksum");
    let rel = release::choose(dev.env, true)?;
    rel.summary();
    println!();
    ui::warn("ALL data on the phone will be wiped (photos, apps, accounts).");
    if !ui::confirm_word("Continue installing?", "WIPE") { return Err("Cancelled.".into()); }

    let resume = c.in_recovery && ui::yes("Was CusROM recovery installed just now? Go straight to format data & install ROM", true);
    if resume {
        ui::ok("Resuming from recovery — the flash recovery step is skipped.");
    } else {
        ui::step(3, total, "Flash recovery");
        to_fastboot(dev)?;
        dev.flash("recovery", &rel.file("recovery.img"), Allow::Normal)?;
    }

    ui::step(4, total, "Enter recovery & format data");
    if !resume { to_recovery_after_flash(dev, &rel)?; }
    println!("\n   In recovery:\n     1. \x1b[1mFactory reset\x1b[0m  >  \x1b[1mFormat data / factory reset\x1b[0m  >  confirm\n     2. Press the back arrow to return to the main menu\n");
    ui::pause("Data formatted?");

    ui::step(5, total, "Install ROM");
    sideload(dev, &rel)?;

    ui::step(6, total, "First boot & checks");
    println!("\n   In recovery choose  \x1b[1mReboot system now\x1b[0m\n");
    let mut booted = monitor_boot(dev, 20, false);
    let mut stock_kernel = false;
    let mut fixed_by_old = false;
    if !booted {
        ui::fix("Trying automatic repair (data not affected)...");
        let used_old = auto_fix_boot(dev, &rel)?;
        booted = monitor_boot(dev, 15, false);
        fixed_by_old = booted && used_old;
    }
    if !booted && fallback_stock_kernel(dev, &rel)? {
        booted = monitor_boot(dev, 15, false);
        stock_kernel = booted;
    }
    if !booted {
        return Err("Still bootlooping. Usually because data was not formatted or the firmware is wrong.\n   \
            FIX: the Doctor menu (guides you to format data / restore MIUI).".into());
    }
    if stock_kernel {
        ui::warn("The phone runs on the STOCK kernel — this release's custom kernel has a problem on your phone.");
        ui::warn("Run '5-LOG-REPORT' and send REPORT.txt so the kernel can be fixed.");
    } else if fixed_by_old {
        // imej release ini bootloop -> JANGAN timpa known-good yang lama dengannya
        ui::warn("The phone runs on the OLD known-good boot/kernel — this release's boot image has a problem on your phone.");
        ui::warn("The old known-good is kept. Run '5-LOG-REPORT' and send REPORT.txt so the release can be fixed.");
    } else {
        save_known_good(dev, &rel);
    }
    ui::ok("DONE! Enjoy CusROM.");
    after_boot(dev);
    println!("   Next: make a test call (check VoLTE), WiFi, Bluetooth, camera.");
    println!("   Turn on USB debugging (Settings > About > tap Build number 7x) so that");
    println!("   future updates can be monitored & repaired automatically.");
    Ok(())
}

/// CusRom dikesan melalui beberapa tanda (prop lama/baharu atau app CusROM Services).
fn is_cusrom(dev: &Dev) -> bool {
    let ok = |v: String| !v.is_empty() && !v.contains("error") && !v.contains("not found");
    ok(dev.prop("ro.cusrom.version")) || ok(dev.prop("ro.cusrom.name")) || ok(dev.prop("ro.cusrom.release"))
        || dev.shell("pm path my.cusrom.assistant").starts_with("package:")
}

pub fn update(dev: &Dev) -> Result<(), String> {
    ui::header("UPDATE CusROM (DATA KEPT)");
    let total = 4;
    ui::step(1, total, "Safety checks");
    let c = preflight(dev, false)?;
    let in_fastboot = dev.mode() == Mode::Fastboot;
    if !c.on_cusrom {
        let miui = !in_fastboot && !c.in_recovery && !dev.prop("ro.miui.ui.version.name").is_empty();
        if miui {
            return Err("The phone is still on MIUI. Use 'Install ROM' (first time) — update is only for CusRom to CusRom.".into());
        }
        if in_fastboot || c.in_recovery {
            ui::warn("Phone is in fastboot/recovery — the tool cannot read the ROM version in this mode.");
        } else {
            ui::warn("The tool cannot confirm CusRom automatically.");
        }
        if !ui::yes("Is this phone REALLY already on CusRom? (update keeps data)", false) {
            return Err("Cancelled. If the phone is not on CusRom yet, choose 'Install ROM'.".into());
        }
    }
    ui::step(2, total, "Get the ROM & verify checksum");
    let rel = release::choose(dev.env, true)?;
    rel.summary();
    if !ui::yes("Continue with the update?", true) { return Err("Cancelled.".into()); }

    ui::step(3, total, "Install through recovery");
    if dev.mode() == Mode::Fastboot {
        // dari fastboot: pasang recovery CusRom dari release & terus masuk recovery
        dev.flash("recovery", &rel.file("recovery.img"), Allow::Normal)?;
        to_recovery_after_flash(dev, &rel)?;
    } else {
        dev.adb(&["reboot", "recovery"]);
        dev.wait_patient(&[Mode::Recovery, Mode::Sideload], 180, "Waiting for recovery...")
            .ok_or("Recovery not detected. Enter it manually: hold Volume UP + Power.")?;
    }
    sideload(dev, &rel)?;
    println!("\n   Choose  \x1b[1mReboot system now\x1b[0m\n");

    ui::step(4, total, "Monitor boot");
    if monitor_boot(dev, 15, true) {
        save_known_good(dev, &rel);
        ui::ok("Update successful.");
        after_boot(dev);
        return Ok(());
    }
    // known_good masih versi SEBELUM update (disimpan hanya selepas berjaya)
    ui::fix("Boot failed after the update — restoring the known-good boot/kernel...");
    auto_fix_boot(dev, &rel)?;
    if monitor_boot(dev, 15, true) || (fallback_stock_kernel(dev, &rel)? && monitor_boot(dev, 15, true)) {
        ui::warn("The phone booted with the old kernel. Report this release's problem; your data is safe.");
        return Ok(());
    }
    Err("Still failing. Use the Doctor menu to reinstall the previous version.".into())
}

#[cfg(test)]
mod tests {
    use super::parse_current_tag;
    #[test]
    fn current_json() {
        assert_eq!(parse_current_tag("{\"tag\":\"rom-20261207-15\",\"version\":\"1\",\"zip\":\"C:\\\\a\\\\b.zip\"}"), Some("rom-20261207-15".into()));
        // format lama (laluan Windows tanpa escape = JSON tak sah)
        assert_eq!(parse_current_tag("{\"tag\":\"rom-20261206-3\",\"version\":\"1\",\"zip\":\"C:\\a\\b.zip\"}\n"), Some("rom-20261206-3".into()));
        assert_eq!(parse_current_tag("corrupt"), None);
    }
}
