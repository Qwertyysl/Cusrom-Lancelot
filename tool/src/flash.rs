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
    ui::info("Kesan phone...");
    let mode = match dev.mode() {
        Mode::None | Mode::Offline => dev.wait(&[Mode::Android, Mode::Fastboot, Mode::Recovery, Mode::Sideload], 90,
            "Sambungkan phone (USB debugging ON) atau masuk FASTBOOT (Volume DOWN + Power)...")
            .ok_or("Phone tak dikesan.\n   BAIKI: kabel data asal, port USB lain, pasang driver (README > Driver).")?,
        Mode::Unauthorized if dev.ask_if_recovery() => Mode::Recovery,
        Mode::Unauthorized => dev.wait(&[Mode::Android], 60, "Tekan 'Allow' pada skrin phone...")
            .ok_or("USB debugging tak dibenarkan pada phone.")?,
        m => m,
    };
    ui::ok(&format!("Mod: {}", mode.name()));
    let mut c = Checks { on_cusrom: false, android: String::new(),
                         in_recovery: matches!(mode, Mode::Recovery | Mode::Sideload) };
    if c.in_recovery {
        ui::warn("Phone dalam recovery — semakan model/bateri/firmware dilangkau (dah disemak sebelum ini).");
    }

    if mode == Mode::Android {
        let code = dev.prop("ro.product.device");
        let code2 = dev.prop("ro.build.product");
        if !CODENAMES.iter().any(|n| *n == code || *n == code2) {
            return Err(format!("Phone ini '{code}', bukan Redmi 9 (lancelot). Tool berhenti — ROM ini akan merosakkan phone lain."));
        }
        ui::ok(&format!("Phone: {} ({code})", dev.prop("ro.product.model")));
        if dev.prop("ro.boot.flash.locked") == "1" || dev.prop("ro.boot.verifiedbootstate") == "green" {
            return Err("Bootloader masih TERKUNCI. Unlock dulu dengan Mi Unlock (README > Unlock).".into());
        }
        ui::ok("Bootloader: unlocked");
        if let Some(b) = dev.battery() {
            if b < 50 { return Err(format!("Bateri {b}% — cas sekurang-kurangnya 50% dulu (phone mati semasa flash = bahaya).")); }
            ui::ok(&format!("Bateri: {b}%"));
        }
        c.android = dev.prop("ro.build.version.release");
        c.on_cusrom = is_cusrom(dev);
        let miui = dev.prop("ro.miui.ui.version.name");
        if c.on_cusrom {
            ui::ok(&format!("Sekarang guna CusROM {}", dev.prop("ro.cusrom.version")));
        } else if !miui.is_empty() {
            if c.android != "12" {
                return Err(format!("Firmware sekarang MIUI {miui} / Android {}. Wajib MIUI 13 (Android 12) dulu.\n   \
                    BAIKI: update MIUI ke versi terakhir (V13.x) melalui Settings > About phone, kemudian cuba semula.", c.android));
            }
            ui::ok(&format!("Firmware: MIUI {miui} / Android 12 — sesuai"));
        } else {
            ui::warn(&format!("Sekarang guna ROM lain (Android {}). Firmware mungkin tak sesuai.", c.android));
            ui::warn("Jika gagal/bootloop selepas pasang: menu Doktor > Pulih ke MIUI, kemudian cuba semula.");
            if !ui::yes("Teruskan juga?", false) { return Err("Dibatalkan.".into()); }
        }
    } else if mode == Mode::Fastboot {
        let p = dev.fb_var("product");
        if p.is_empty() {
            return Err("Tak dapat baca 'product' dari fastboot — tak dapat sahkan phone ini lancelot.\n   \
                BAIKI: cabut & sambung semula kabel (port USB 2.0 belakang PC), kemudian cuba lagi.".into());
        }
        if !CODENAMES.contains(&p.as_str()) {
            return Err(format!("Fastboot lapor product '{p}', bukan lancelot. Berhenti."));
        }
        match dev.fb_var("unlocked").as_str() {
            "yes" => {}
            "no" => return Err("Bootloader TERKUNCI. Unlock dulu dengan Mi Unlock.".into()),
            u => {
                // Sesetengah bootloader MTK tak kenal 'getvar unlocked' -> jangan sekat terus, tanya
                ui::warn(&format!("Fastboot tak sahkan status unlock (lapor '{u}')."));
                if !ui::yes("Anda PASTI bootloader phone ini sudah di-unlock (Mi Unlock)?", false) {
                    return Err("Dibatalkan. Hidupkan phone ke Android & guna USB debugging supaya tool boleh semak.".into());
                }
            }
        }
        ui::ok("Fastboot: lancelot, unlocked");
        ui::warn("Phone dalam fastboot — tak dapat semak bateri & firmware. Pastikan bateri > 50%.");
    }

    if need_backup {
        match backup::has_valid(dev) {
            Some(b) => ui::ok(&format!("Backup IMEI/NV ada: {}", b.file_name().unwrap().to_string_lossy())),
            None => {
                ui::warn("Tiada backup IMEI/NV lagi. Ini WAJIB sebelum pasang kali pertama.");
                if ui::yes("Buat backup sekarang?", true) {
                    backup::run(dev, false)?;
                    dev.wait(&[Mode::Android, Mode::Fastboot], 300, "Hidupkan semula phone dan sambung kabel...");
                } else if !ui::confirm_word("Teruskan TANPA backup? (risiko IMEI hilang selamanya)", "SAYA FAHAM") {
                    return Err("Dibatalkan — buat backup dulu (menu 1).".into());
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
        _ => ui::warn("Masuk FASTBOOT: matikan phone, tahan Volume DOWN + Power."),
    }
    dev.wait_patient(&[Mode::Fastboot], 120, "Menunggu fastboot...")
        .map(|_| ()).ok_or("Fastboot tak dikesan. Windows: pasang driver fastboot (README > Driver).".into())
}

/// Masuk recovery dari fastboot, dengan pembaikan jika MIUI tulis semula recovery.
fn to_recovery_after_flash(dev: &Dev, rel: &Release) -> Result<(), String> {
    for attempt in 1..=3 {
        let o = dev.fb(&["reboot", "recovery"], Allow::Normal);
        if !o.ok() || o.has("unknown") {
            println!("\n   Masuk RECOVERY sekarang: tahan Volume UP + Power sehingga logo 'Redmi' keluar,\n   kemudian lepas. JANGAN biar phone boot ke sistem lama.\n");
        }
        match dev.wait(&[Mode::Recovery, Mode::Sideload, Mode::Android, Mode::Unauthorized], 180, "Menunggu recovery...") {
            Some(Mode::Recovery) | Some(Mode::Sideload) => { ui::ok("Dalam recovery CusROM."); return Ok(()); }
            Some(Mode::Unauthorized) if dev.ask_if_recovery() => { ui::ok("Dalam recovery CusROM."); return Ok(()); }
            Some(_) => {
                ui::fix(&format!("Phone boot ke sistem lama — recovery mungkin ditimpa semula (cubaan {attempt}/3). Flash semula..."));
                to_fastboot(dev)?;
                dev.flash("recovery", &rel.file("recovery.img"), Allow::Normal)?;
                println!("\n   PENTING: lepas ini terus tahan Volume UP + Power sampai logo 'Redmi'.\n");
            }
            None => {
                ui::warn("Recovery tak dikesan melalui USB. Jika skrin phone dah tunjuk recovery LineageOS, abaikan.");
                if ui::yes("Skrin phone sedang tunjuk menu recovery?", true) { return Ok(()); }
            }
        }
    }
    Err("Gagal masuk recovery selepas 3 cubaan.".into())
}

/// adb sideload + kesan keputusan.
fn sideload(dev: &Dev, rel: &Release) -> Result<(), String> {
    for attempt in 1..=2 {
        println!("\n   Dalam recovery pilih:  \x1b[1mApply update\x1b[0m  >  \x1b[1mApply from ADB\x1b[0m");
        dev.wait_patient(&[Mode::Sideload], 600, "Menunggu mod sideload...")
            .ok_or("Mod sideload tak dikesan dalam 10 minit.")?;
        ui::info("Menghantar ROM... (berhenti di ~47% atau 'Total xfer' itu NORMAL)");
        ui::warn("Jika recovery tanya 'Signature verification failed' -> pilih YES (normal untuk ROM custom).");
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
            return Err("Recovery kata pakej BUKAN untuk phone ini (E3004). Berhenti.".into());
        } else if ["E1001", "E2001", "status 1", "Installation aborted"].iter().any(|k| log.contains(k)) {
            Some(false)
        } else { None };
        let success = match verdict {
            Some(v) => v,
            None if sent => ui::yes("Skrin recovery tunjuk 'Install completed with status 0'?", true),
            None => false,
        };
        if success { ui::ok("ROM berjaya dipasang."); return Ok(()); }
        ui::fix(&format!("Pemasangan tak berjaya (cubaan {attempt}/2)."));
        if attempt == 1 {
            ui::fix("Semak semula fail ROM sebelum cuba lagi...");
            rel.verify(&[rel.manifest["zip"].as_str().unwrap_or("").to_string()])?;
        }
    }
    Err("Pemasangan gagal 2 kali. Ambil gambar skrin recovery & fail logs/, kemudian guna menu Doktor.".into())
}

/// Pantau boot pertama. Ok(true)=berjaya, Ok(false)=bootloop dikesan.
pub fn monitor_boot(dev: &Dev, minutes: u64, adb_expected: bool) -> bool {
    ui::info(&format!("Memantau boot (maks {minutes} minit). Boot pertama boleh ambil 5-10 minit."));
    if !adb_expected {
        ui::info("Tekan ENTER bila nampak skrin Setup / Home. Tool akan kesan sendiri kalau phone bootloop.");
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
                if dev.prop("sys.boot_completed") == "1" { ui::ok("Android dah boot sepenuhnya."); return true; }
            }
            Mode::Fastboot | Mode::Recovery | Mode::Sideload if departed => {
                seen_bad += 1;
                if seen_bad >= 2 { ui::err("Phone kembali ke fastboot/recovery sendiri — BOOTLOOP dikesan."); return false; }
            }
            Mode::Fastboot | Mode::Recovery | Mode::Sideload => {
                if !reminded && t0.elapsed() > Duration::from_secs(60) {
                    ui::warn("Phone masih dalam recovery/fastboot. Pilih 'Reboot system now' pada skrin phone.");
                    reminded = true;
                }
            }
            _ => departed = true, // tiada sambungan = sedang reboot
        }
        if listen {
            // tunggu 4s sambil dengar ENTER (hanya ENTER sebenar dikira; EOF bukan pengesahan)
            match ui::try_line(Duration::from_secs(4)) {
                Ok(Some(_)) => { ui::log(">> ENTER: pengguna sahkan boot"); return true; }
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
            ui::warn("Phone tak kembali ke fastboot/recovery, tetapi adb tak dapat sahkan boot.");
            ui::warn("(USB debugging mungkin mati selepas update, atau kabel tercabut.)");
            ui::drain_input();
            return ui::yes("Tool tak dapat sahkan melalui adb. Phone dah sampai skrin Home?", false);
        }
        ui::err("Android tak siap boot dalam masa yang dijangka.");
        return false;
    }
    ui::drain_input();
    ui::yes("Phone dah sampai skrin Setup/Home?", false)
}

// ------------------------------------------------------------------ known-good

/// Selepas update/pasang: semak Assistant & kompil app (selepas update, app sistem yang
/// diubah berjalan tanpa kod terkompil -> lag beberapa jam sehingga phone dicas & rehat).
pub fn after_boot(dev: &Dev) {
    if dev.mode() != Mode::Android { return; }
    let _ = crate::services::check_and_repair(dev);
    if ui::yes("Optimumkan app sekarang (5-15 minit, elak lag selepas update)?", true) {
        ui::info("Mengoptimumkan app... biarkan phone bersambung. (Boleh terus guna phone.)");
        let o = crate::cmd::run(&dev.env.adb, &["shell", "cmd package bg-dexopt-job"], 1800);
        if o.ok() { ui::ok("App dioptimumkan."); } else { ui::warn("Pengoptimuman tak selesai — sistem akan sambung semasa phone dicas."); }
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
    ui::ok("Imej semasa disimpan sebagai 'known-good' untuk pemulihan automatik.");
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
    ui::fix("Pembaikan automatik: flash semula boot, dtbo & vbmeta yang sah...");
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
    ui::fix("Pembaikan automatik: tukar ke kernel ASAL (data kekal)...");
    to_fastboot(dev)?;
    dev.flash("vbmeta", &v, Allow::Normal)?;
    dev.flash("dtbo", &rel.file("dtbo.img"), Allow::Normal)?;
    dev.flash("boot", &b, Allow::Normal)?;
    dev.fb(&["reboot"], Allow::Normal);
    Ok(true)
}

// ------------------------------------------------------------------ aliran utama

pub fn install(dev: &Dev) -> Result<(), String> {
    ui::header("PASANG CusROM (BERSIH — DATA DIPADAM)");
    let total = 6;
    ui::step(1, total, "Semak persediaan PC & phone");
    crate::setup::ensure_ready(dev, crate::setup::Purpose::Install)?;
    let c = preflight(dev, true)?;
    if c.on_cusrom && ui::yes("Dah guna CusROM. Nak UPDATE (data kekal) sahaja?", true) {
        return update(dev);
    }
    ui::step(2, total, "Dapatkan ROM & semak checksum");
    let rel = release::choose(dev.env, true)?;
    rel.summary();
    println!();
    ui::warn("SEMUA data dalam phone akan dipadam (gambar, app, akaun).");
    if !ui::confirm_word("Teruskan pasang?", "PADAM") { return Err("Dibatalkan.".into()); }

    let resume = c.in_recovery && ui::yes("Recovery CusROM dah dipasang tadi? Terus ke format data & pasang ROM", true);
    if resume {
        ui::ok("Sambung dari recovery — langkah flash recovery dilangkau.");
    } else {
        ui::step(3, total, "Flash recovery");
        to_fastboot(dev)?;
        dev.flash("recovery", &rel.file("recovery.img"), Allow::Normal)?;
    }

    ui::step(4, total, "Masuk recovery & format data");
    if !resume { to_recovery_after_flash(dev, &rel)?; }
    println!("\n   Dalam recovery:\n     1. \x1b[1mFactory reset\x1b[0m  >  \x1b[1mFormat data / factory reset\x1b[0m  >  sahkan\n     2. Tekan anak panah kembali ke menu utama\n");
    ui::pause("Dah format data?");

    ui::step(5, total, "Pasang ROM");
    sideload(dev, &rel)?;

    ui::step(6, total, "Boot pertama & semakan");
    println!("\n   Dalam recovery pilih  \x1b[1mReboot system now\x1b[0m\n");
    let mut booted = monitor_boot(dev, 20, false);
    let mut stock_kernel = false;
    let mut fixed_by_old = false;
    if !booted {
        ui::fix("Cuba pembaikan automatik (data tak terjejas)...");
        let used_old = auto_fix_boot(dev, &rel)?;
        booted = monitor_boot(dev, 15, false);
        fixed_by_old = booted && used_old;
    }
    if !booted && fallback_stock_kernel(dev, &rel)? {
        booted = monitor_boot(dev, 15, false);
        stock_kernel = booted;
    }
    if !booted {
        return Err("Masih bootloop. Biasanya sebab data tak diformat atau firmware salah.\n   \
            BAIKI: menu Doktor (akan bimbing format data / pulih ke MIUI).".into());
    }
    if stock_kernel {
        ui::warn("Phone hidup dengan kernel ASAL — kernel custom release ini bermasalah pada phone anda.");
        ui::warn("Jalankan '5-LAPORAN-LOG' dan hantar LAPORAN.txt supaya kernel dibaiki.");
    } else if fixed_by_old {
        // imej release ini bootloop -> JANGAN timpa known-good yang lama dengannya
        ui::warn("Phone hidup dengan boot/kernel known-good LAMA — imej boot release ini bermasalah pada phone anda.");
        ui::warn("Known-good lama dikekalkan. Jalankan '5-LAPORAN-LOG' dan hantar LAPORAN.txt supaya release dibaiki.");
    } else {
        save_known_good(dev, &rel);
    }
    ui::ok("SIAP! Selamat menggunakan CusROM.");
    after_boot(dev);
    println!("   Seterusnya: buat panggilan ujian (semak VoLTE), WiFi, Bluetooth, kamera.");
    println!("   Hidupkan USB debugging (Settings > About > tekan Build number 7x) supaya");
    println!("   update akan datang boleh dipantau & dibaiki secara automatik.");
    Ok(())
}

/// CusRom dikesan melalui beberapa tanda (prop lama/baharu atau app CusROM Services).
fn is_cusrom(dev: &Dev) -> bool {
    let ok = |v: String| !v.is_empty() && !v.contains("error") && !v.contains("not found");
    ok(dev.prop("ro.cusrom.version")) || ok(dev.prop("ro.cusrom.name")) || ok(dev.prop("ro.cusrom.release"))
        || dev.shell("pm path my.cusrom.assistant").starts_with("package:")
}

pub fn update(dev: &Dev) -> Result<(), String> {
    ui::header("UPDATE CusROM (DATA KEKAL)");
    let total = 4;
    ui::step(1, total, "Semakan keselamatan");
    let c = preflight(dev, false)?;
    let in_fastboot = dev.mode() == Mode::Fastboot;
    if !c.on_cusrom {
        let miui = !in_fastboot && !c.in_recovery && !dev.prop("ro.miui.ui.version.name").is_empty();
        if miui {
            return Err("Phone masih guna MIUI. Guna 'Pasang ROM' (kali pertama) — update hanya untuk CusRom ke CusRom.".into());
        }
        if in_fastboot || c.in_recovery {
            ui::warn("Phone dalam fastboot/recovery — tool tak dapat baca versi ROM dalam mod ini.");
        } else {
            ui::warn("Tool tak dapat sahkan CusRom secara automatik.");
        }
        if !ui::yes("Phone ini MEMANG sudah guna CusRom? (update kekalkan data)", false) {
            return Err("Dibatalkan. Jika phone belum guna CusRom, pilih 'Pasang ROM'.".into());
        }
    }
    ui::step(2, total, "Dapatkan ROM & semak checksum");
    let rel = release::choose(dev.env, true)?;
    rel.summary();
    if !ui::yes("Teruskan update?", true) { return Err("Dibatalkan.".into()); }

    ui::step(3, total, "Pasang melalui recovery");
    if dev.mode() == Mode::Fastboot {
        // dari fastboot: pasang recovery CusRom dari release & terus masuk recovery
        dev.flash("recovery", &rel.file("recovery.img"), Allow::Normal)?;
        to_recovery_after_flash(dev, &rel)?;
    } else {
        dev.adb(&["reboot", "recovery"]);
        dev.wait_patient(&[Mode::Recovery, Mode::Sideload], 180, "Menunggu recovery...")
            .ok_or("Recovery tak dikesan. Masuk manual: tahan Volume UP + Power.")?;
    }
    sideload(dev, &rel)?;
    println!("\n   Pilih  \x1b[1mReboot system now\x1b[0m\n");

    ui::step(4, total, "Pantau boot");
    if monitor_boot(dev, 15, true) {
        save_known_good(dev, &rel);
        ui::ok("Update berjaya.");
        after_boot(dev);
        return Ok(());
    }
    // known_good masih versi SEBELUM update (disimpan hanya selepas berjaya)
    ui::fix("Boot gagal selepas update — pulihkan boot/kernel yang diketahui baik...");
    auto_fix_boot(dev, &rel)?;
    if monitor_boot(dev, 15, true) || (fallback_stock_kernel(dev, &rel)? && monitor_boot(dev, 15, true)) {
        ui::warn("Phone boot dengan kernel lama. Laporkan masalah release ini; data anda selamat.");
        return Ok(());
    }
    Err("Masih gagal. Guna menu Doktor untuk pasang semula versi sebelum ini.".into())
}

#[cfg(test)]
mod tests {
    use super::parse_current_tag;
    #[test]
    fn current_json() {
        assert_eq!(parse_current_tag("{\"tag\":\"rom-20261207-15\",\"version\":\"1\",\"zip\":\"C:\\\\a\\\\b.zip\"}"), Some("rom-20261207-15".into()));
        // format lama (laluan Windows tanpa escape = JSON tak sah)
        assert_eq!(parse_current_tag("{\"tag\":\"rom-20261206-3\",\"version\":\"1\",\"zip\":\"C:\\a\\b.zip\"}\n"), Some("rom-20261206-3".into()));
        assert_eq!(parse_current_tag("rosak"), None);
    }
}
