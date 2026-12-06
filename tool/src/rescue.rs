//! "Doktor": kesan keadaan phone & cadang/jalankan pembaikan, dari paling selamat ke paling berat.
//!  Tahap 1 (automatik) : flash semula boot/dtbo/vbmeta yang sah         -> data kekal
//!  Tahap 2             : pasang semula ROM melalui recovery              -> data kekal
//!  Tahap 3 (sahkan)    : format data + pasang semula                      -> data hilang
//!  Tahap 4 (sahkan)    : pulih ke MIUI rasmi (Fastboot ROM Xiaomi)       -> data hilang
//!  IMEI hilang         : restore dari backup (menu Restore)

use crate::backup;
use crate::device::{Allow, Dev, Mode};
use crate::flash;
use crate::release;
use crate::ui;
use std::fs;
use std::path::{Path, PathBuf};

pub fn doctor(dev: &Dev) -> Result<(), String> {
    ui::header("DOKTOR — kesan & baiki masalah");
    let mut mode = dev.mode();
    if mode == Mode::None || mode == Mode::Offline {
        println!("   Tiada phone dikesan. Cuba:\n   - Masuk FASTBOOT: tahan Volume DOWN + Power (paling selamat untuk dibaiki)\n   - Kabel data asal, port USB 2.0 belakang PC\n   - Skrin 'The system has been destroyed'? Tahan Power sampai mati, kemudian Volume DOWN + Power.");
        mode = dev.wait(&[Mode::Fastboot, Mode::Android, Mode::Recovery, Mode::Sideload], 180, "Menunggu phone...")
            .ok_or("Masih tiada phone. Semak driver (README > Driver) dan kabel.")?;
    }
    ui::ok(&format!("Mod sekarang: {}", mode.name()));

    match mode {
        Mode::Android | Mode::Unauthorized => health_check(dev),
        _ => repair_ladder(dev, mode),
    }
}

/// Phone boleh hidup — semak kesihatan.
fn health_check(dev: &Dev) -> Result<(), String> {
    if dev.mode() == Mode::Unauthorized {
        dev.wait(&[Mode::Android], 60, "Tekan 'Allow' pada skrin phone...").ok_or("USB debugging tak dibenarkan.")?;
    }
    let mut problems = 0;
    let code = dev.prop("ro.product.device");
    println!("   Model    : {} ({code})", dev.prop("ro.product.model"));
    println!("   ROM      : {}", match dev.prop("ro.cusrom.version") { v if v.is_empty() => dev.prop("ro.build.display.id"), v => format!("CusROM {v}") });
    println!("   Kernel   : {}", dev.shell("uname -r"));
    let baseband = dev.prop("gsm.version.baseband");
    if baseband.trim_matches(',').is_empty() {
        ui::err("Baseband KOSONG — modem/IMEI bermasalah (NV rosak?).");
        problems += 1;
        if backup::has_valid(dev).is_some() {
            ui::fix("Ada backup NV. Guna menu 'Restore IMEI/NV' untuk baiki.");
        } else {
            ui::warn("Tiada backup NV. Cuba dulu: flash semula ROM (update) — jika masih kosong, perlu pakar.");
        }
    } else {
        ui::ok(&format!("Baseband: {}", baseband.split(',').next().unwrap_or("")));
    }
    let sim = dev.prop("gsm.sim.state");
    println!("   SIM      : {sim}");
    let ims = dev.shell("dumpsys telephony.registry | grep -m1 -o 'mImsRegistered=[a-z]*'");
    if !ims.is_empty() { println!("   VoLTE/IMS: {ims}"); }
    if ims.contains("false") && sim.contains("READY") {
        ui::warn("VoLTE belum berdaftar. Malaysia tiada 3G — tanpa VoLTE tak boleh call.");
        ui::warn("Cuba: Settings > Network > SIM > hidupkan 'VoLTE/4G calling', restart phone.");
        problems += 1;
    }
    if let Some(b) = dev.battery() { println!("   Bateri   : {b}%"); }
    if !dev.prop("ro.cusrom.version").is_empty() {
        println!();
        ui::info("Semak CusRom Services (notifikasi cas, tetapan CusRom, carian, ID GSF)...");
        if !crate::services::check_and_repair(dev)? { problems += 1; }
    }
    if problems == 0 { ui::ok("Tiada masalah utama dikesan."); }
    Ok(())
}

fn pick_release(dev: &Dev, need_zip: bool) -> Result<release::Release, String> {
    if let Some(c) = release::cached(dev.env).into_iter().next() {
        let need: Vec<String> = release::needs(false).into_iter()
            .filter(|n| !c.manifest["files"][n.as_str()].is_null()).collect();
        if c.verify(&need).is_ok() && (!need_zip || c.zip().is_file()) {
            return Ok(c);
        }
    }
    release::choose(dev.env, need_zip)
}

fn repair_ladder(dev: &Dev, mode: Mode) -> Result<(), String> {
    println!("\n   Apa yang berlaku? (membantu pilih pembaikan)\n   1. Bootloop / tersangkut logo / 'The system has been destroyed'\n   2. Masuk recovery sendiri setiap kali hidup\n   3. Nak buang CusROM & balik ke MIUI\n");
    let what = ui::ask("Pilih [1]:");
    if what == "3" { return miui_restore(dev); }

    // Tahap 1 — automatik, data kekal
    if mode == Mode::Fastboot || what != "2" {
        ui::fix("TAHAP 1: flash semula boot/dtbo/vbmeta yang sah (data kekal).");
        let rel = pick_release(dev, false)?;
        flash::auto_fix_boot(dev, &rel)?;
        if wait_boot_ok(dev) { ui::ok("Berjaya! Phone boot semula."); return Ok(()); }
        if flash::fallback_stock_kernel(dev, &rel)? && wait_boot_ok(dev) {
            ui::ok("Berjaya dengan kernel ASAL. Kernel custom ditanda bermasalah — hantar LAPORAN log.");
            return Ok(());
        }
    }

    // Tahap 2 — pasang semula ROM, data kekal
    ui::fix("TAHAP 2: pasang semula ROM melalui recovery (data kekal).");
    if ui::yes("Teruskan tahap 2?", true) {
        let rel = pick_release(dev, true)?;
        reinstall(dev, &rel, false)?;
        if wait_boot_ok(dev) { flash::save_known_good(dev, &rel); ui::ok("Berjaya!"); return Ok(()); }
    }

    // Tahap 3 — format data
    ui::fix("TAHAP 3: format data + pasang semula (SEMUA DATA HILANG).");
    if ui::confirm_word("Teruskan tahap 3?", "PADAM") {
        let rel = pick_release(dev, true)?;
        reinstall(dev, &rel, true)?;
        if wait_boot_ok(dev) { flash::save_known_good(dev, &rel); ui::ok("Berjaya!"); return Ok(()); }
    }

    // Tahap 4 — MIUI
    ui::fix("TAHAP 4: pulih ke MIUI rasmi.");
    miui_restore(dev)
}

fn reinstall(dev: &Dev, rel: &release::Release, format: bool) -> Result<(), String> {
    if dev.mode() != Mode::Fastboot {
        dev.adb(&["reboot", "bootloader"]);
        dev.wait_patient(&[Mode::Fastboot], 120, "Menunggu fastboot...").ok_or("Masuk fastboot manual: Volume DOWN + Power.")?;
    }
    dev.flash("recovery", &rel.file("recovery.img"), Allow::Normal)?;
    dev.fb(&["reboot", "recovery"], Allow::Normal);
    println!("\n   Jika phone tak masuk recovery sendiri: tahan Volume UP + Power sampai logo 'Redmi'.");
    dev.wait_patient(&[Mode::Recovery, Mode::Sideload], 180, "Menunggu recovery...");
    if format {
        println!("\n   Dalam recovery: Factory reset > Format data / factory reset > sahkan, kemudian kembali.\n");
        ui::pause("Dah format?");
    }
    println!("\n   Pilih  Apply update  >  Apply from ADB");
    dev.wait_patient(&[Mode::Sideload], 600, "Menunggu sideload...").ok_or("Mod sideload tak dikesan.")?;
    let o = crate::cmd::run_live(&dev.env.adb, &["sideload", &rel.zip().to_string_lossy()]);
    if !(o.ok() || o.has("total xfer") || o.has("failed to read command")) {
        return Err("Sideload gagal.".into());
    }
    println!("\n   Pilih  Reboot system now");
    Ok(())
}

fn wait_boot_ok(dev: &Dev) -> bool {
    flash::monitor_boot(dev, 15, false)
}

// ------------------------------------------------------------------ pulih ke MIUI

/// Jalankan arahan dari skrip flash_all Xiaomi (Fastboot ROM rasmi), TANPA arahan lock,
/// tanpa sentuh partition IMEI. Sokong folder yang diekstrak atau fail .tgz.
pub fn miui_restore(dev: &Dev) -> Result<(), String> {
    ui::header("PULIH KE MIUI RASMI");
    println!("   Perlukan 'Fastboot ROM' MIUI 13 rasmi untuk Redmi 9 (fail .tgz ~4.8GB),\n   contoh Global V13.0.4.0.SJCMIXM. Cari 'lancelot fastboot ROM' di xmfirmwareupdater.com\n   atau miuirom.org. Pastikan nama fail ada 'lancelot' dan 'images'.\n");
    let p = PathBuf::from(ui::ask("Path ke fail .tgz ATAU folder yang dah diekstrak:").trim_matches('"').to_string());
    let folder = if p.is_file() { extract_tgz(dev, &p)? } else { p };
    let script = find_script(&folder).ok_or("flash_all.sh/.bat tak dijumpai dalam folder itu.")?;
    let root = script.parent().unwrap().to_path_buf();
    let cmds = parse_flash_script(&fs::read_to_string(&script).map_err(|e| e.to_string())?, &root);
    if cmds.is_empty() { return Err("Tiada arahan flash dalam skrip.".into()); }
    let missing: Vec<_> = cmds.iter().filter_map(|c| c.get(2)).filter(|f| !Path::new(f).is_file()).collect();
    if !missing.is_empty() { return Err(format!("Fail imej tiada: {:?}", missing)); }
    ui::info(&format!("{} arahan flash dijumpai (arahan LOCK dibuang secara automatik).", cmds.len()));
    ui::warn("SEMUA data akan dipadam. Bootloader KEKAL unlocked (selamat).");
    if !ui::confirm_word("Pulih ke MIUI?", "MIUI") { return Err("Dibatalkan.".into()); }
    if dev.mode() != Mode::Fastboot {
        dev.adb(&["reboot", "bootloader"]);
        dev.wait_patient(&[Mode::Fastboot], 120, "Menunggu fastboot...").ok_or("Masuk fastboot: Volume DOWN + Power.")?;
    }
    let p = dev.fb_var("product");
    if !p.is_empty() && !crate::device::CODENAMES.contains(&p.as_str()) {
        return Err(format!("Phone lapor '{p}', bukan lancelot. Berhenti."));
    }
    for (i, c) in cmds.iter().enumerate() {
        println!("  [{}/{}] fastboot {}", i + 1, cmds.len(), c.join(" ").replace(&root.to_string_lossy().to_string(), "."));
        let args: Vec<&str> = c.iter().map(|s| s.as_str()).collect();
        if c[0] == "flash" {
            dev.flash(&c[1], Path::new(&c[2]), Allow::MiuiRestore)?;
        } else {
            let o = dev.fb(&args, Allow::MiuiRestore);
            if o.code == -9 { continue; } // disekat oleh penapis keselamatan — langkau
            if !o.ok() { ui::warn(&format!("Amaran: {}", o.text.lines().last().unwrap_or(""))); }
        }
    }
    dev.fb(&["reboot"], Allow::Normal);
    ui::ok("MIUI dipulihkan. Boot pertama ~5-10 minit. Bootloader masih unlocked.");
    Ok(())
}

fn extract_tgz(dev: &Dev, tgz: &Path) -> Result<PathBuf, String> {
    let dest = dev.env.dir("downloads").join("miui");
    ui::info("Ekstrak Fastboot ROM (beberapa minit)...");
    let f = fs::File::open(tgz).map_err(|e| e.to_string())?;
    tar::Archive::new(flate2::read::GzDecoder::new(f)).unpack(&dest).map_err(|e| format!("ekstrak gagal: {e}"))?;
    Ok(dest)
}

fn find_script(dir: &Path) -> Option<PathBuf> {
    let mut stack = vec![dir.to_path_buf()];
    let mut depth = 0;
    while let Some(d) = stack.pop() {
        for name in ["flash_all.sh", "flash_all.bat"] {
            if d.join(name).is_file() { return Some(d.join(name)); }
        }
        depth += 1;
        if depth > 50 { break; }
        for e in fs::read_dir(&d).into_iter().flatten().flatten() {
            if e.path().is_dir() { stack.push(e.path()); }
        }
    }
    None
}

/// Tukar baris skrip flash_all kepada senarai arahan fastboot selamat.
pub fn parse_flash_script(text: &str, root: &Path) -> Vec<Vec<String>> {
    let mut out = vec![];
    for line in text.lines() {
        let l = line.trim();
        if l.starts_with('#') || l.starts_with("::") || l.to_lowercase().starts_with("rem ") { continue; }
        let Some(pos) = l.find("fastboot ") else { continue };
        // buang awalan laluan skrip ('`dirname $0`' ada ruang — mesti dibuang sebelum dipecah)
        let rest = l[pos + 9..].replace("`dirname $0`/", "").replace("$(dirname $0)/", "")
            .replace("\"$(dirname \"$0\")\"/", "").replace("%~dp0", "");
        let rest = rest.split(['|', '>']).next().unwrap_or("");
        let toks: Vec<String> = rest.split_whitespace()
            .filter(|t| !["$*", "%*", "$@"].contains(t))
            .map(|t| t.to_string()).collect();
        if toks.is_empty() { continue; }
        let sub = toks[0].as_str();
        if toks.iter().any(|t| t.to_lowercase().starts_with("lock")) { continue; } // jangan sekali-kali lock
        match sub {
            "flash" if toks.len() >= 3 => {
                let file = toks[2].replace("%~dp0", "").replace("`dirname $0`/", "").replace("$(dirname $0)/", "")
                    .replace('\\', "/").trim_matches('"').to_string();
                let file = file.trim_start_matches("./").to_string();
                // bina laluan ikut pemisah OS (Windows '\\', Linux '/')
                let mut full = root.to_path_buf();
                for seg in file.split('/').filter(|s| !s.is_empty()) { full.push(seg); }
                out.push(vec!["flash".into(), toks[1].clone(), full.to_string_lossy().to_string()]);
            }
            "erase" if toks.len() >= 2 => out.push(vec!["erase".into(), toks[1].clone()]),
            _ => {}
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn parse_xiaomi_scripts() {
        let sh = "fastboot $* getvar product 2>&1 | grep \"^product: *lancelot\"\n\
                  fastboot $* flash preloader `dirname $0`/images/preloader_lancelot.bin\n\
                  fastboot $* erase userdata\n\
                  fastboot $* flash super `dirname $0`/images/super.img\n\
                  fastboot $* oem lock\n\
                  fastboot $* reboot\n";
        let c = parse_flash_script(sh, Path::new("/r"));
        assert_eq!(c.len(), 3);
        let p = |f: &str| Path::new("/r").join("images").join(f).to_string_lossy().to_string();
        assert_eq!(c[0], vec!["flash".to_string(), "preloader".into(), p("preloader_lancelot.bin")]);
        assert_eq!(c[1], vec!["erase", "userdata"]);
        let bat = "fastboot %* flash lk %~dp0images\\lk.img || @echo \"Flash lk error\" && exit /B 1\r\n\
                   fastboot %* flashing lock\r\n";
        let c = parse_flash_script(bat, Path::new("/r"));
        assert_eq!(c, vec![vec!["flash".to_string(), "lk".into(), p("lk.img")]]);
    }
}
