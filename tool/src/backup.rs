//! Backup partition penting (IMEI/NV/persist) & restore.

use crate::cmd;
use crate::device::{Allow, Dev, Mode, NV_PARTS};
use crate::env;
use crate::ui;
use std::fs;
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};

const BIG: [&str; 4] = ["userdata", "super", "cache", "metadata"];

pub fn list(dev: &Dev) -> Vec<PathBuf> {
    let mut v: Vec<PathBuf> = fs::read_dir(dev.env.dir("backups")).into_iter().flatten().flatten()
        .map(|e| e.path()).filter(|p| p.is_dir()).collect();
    v.sort();
    v.reverse();
    v
}

/// Ada backup yang mengandungi SEMUA partition NV kritikal?
pub fn has_valid(dev: &Dev) -> Option<PathBuf> {
    list(dev).into_iter().find(|d| ["nvram", "nvdata", "nvcfg", "persist"].iter()
        .all(|p| d.join(format!("{p}.bin")).metadata().map(|m| m.len() > 0).unwrap_or(false)))
}

pub fn run(dev: &Dev, full: bool) -> Result<PathBuf, String> {
    let kind = if full { "penuh" } else { "kritikal" };
    let dest = dev.env.dir("backups").join(format!("{}-{kind}", crate::now_stamp()));
    fs::create_dir_all(&dest).map_err(|e| e.to_string())?;
    let skip: Vec<&str> = if full { vec!["userdata"] } else { BIG.to_vec() };
    ui::header(&format!("BACKUP {}", kind.to_uppercase()));
    ui::info(&format!("Simpan ke: {}", dest.display()));
    ui::warn("Gambar/WhatsApp/fail peribadi TIDAK termasuk — salin sendiri ke PC/Google Drive.");

    let method;
    if dev.has_root() {
        method = "root";
        ui::ok("Root dikesan — backup terus dari phone yang hidup.");
        let names = dev.shell("su -c 'ls /dev/block/by-name'");
        let parts: Vec<&str> = names.split_whitespace().filter(|p| !skip.contains(p)).collect();
        for (i, p) in parts.iter().enumerate() {
            let out = dest.join(format!("{p}.bin"));
            let f = fs::File::create(&out).map_err(|e| e.to_string())?;
            let st = Command::new(&dev.env.adb)
                .args(["exec-out", &format!("su -c 'dd if=/dev/block/by-name/{p} bs=4M 2>/dev/null'")])
                .stdout(Stdio::from(f)).stderr(Stdio::null()).status();
            let want: u64 = dev.shell(&format!("su -c 'blockdev --getsize64 /dev/block/by-name/{p}'")).parse().unwrap_or(0);
            let got = out.metadata().map(|m| m.len()).unwrap_or(0);
            let ok = st.map(|s| s.success()).unwrap_or(false) && (want == 0 || want == got);
            println!("  [{:>2}/{}] {p:<14} {:>8} KB {}", i + 1, parts.len(), got / 1024,
                if ok { "\x1b[32mOK\x1b[0m" } else { "\x1b[31mSAIZ SALAH\x1b[0m" });
        }
    } else {
        method = "mtkclient (BROM)";
        ui::info("Tiada root — guna mod BROM (phone MESTI mati).");
        let (py, pre) = env::mtkclient(dev.env)?;
        println!(
            "\n   1. Cabut kabel USB dari phone.\n   2. Matikan phone sepenuhnya.\n   3. Bila nampak 'Waiting for PreLoader VCOM', TAHAN Volume UP + Volume DOWN\n      serentak, kemudian PASANG kabel. Lepas butang bila tulisan bergerak.\n");
        ui::pause("Sedia?");
        let mut args: Vec<String> = pre;
        args.extend(["rl".into(), dest.to_string_lossy().into(), "--skip".into(), skip.join(",")]);
        let a: Vec<&str> = args.iter().map(|s| s.as_str()).collect();
        let o = cmd::run_live(&py, &a);
        if !o.ok() {
            if o.has("preloader vcom") || o.has("timeout") {
                return Err("Mod BROM tidak berjaya. Sesetengah firmware baru menyekat BROM.\n   \
                    Pelan B: root sementara (Magisk) di MIUI, kemudian jalankan backup ini semula\n   \
                    — tool akan guna kaedah root secara automatik. Lihat README > Backup pelan B.".into());
            }
            return Err("mtkclient gagal — lihat mesej di atas. Cuba port USB lain.".into());
        }
    }

    let missing: Vec<&str> = NV_PARTS.iter().copied()
        .filter(|p| !dest.join(format!("{p}.bin")).is_file()).collect();
    ui::info("Kira checksum...");
    let mut sums = String::new();
    let mut files: Vec<PathBuf> = fs::read_dir(&dest).map_err(|e| e.to_string())?.flatten().map(|e| e.path()).collect();
    files.sort();
    for f in &files {
        if let Ok(h) = env::sha256_file(f) {
            sums += &format!("{h}  {}\n", f.file_name().unwrap().to_string_lossy());
        }
    }
    let _ = fs::write(dest.join("SHA256SUMS.txt"), sums);
    let model = if dev.mode() == Mode::Android { dev.prop("ro.product.model") } else { "?".into() };
    let _ = fs::write(dest.join("INFO.txt"), format!(
        "Jenis: {kind}\nKaedah: {method}\nModel: {model}\nMasa: {}\nPartition: {}\nKritikal hilang: {}\n",
        crate::now_stamp(), files.len(), if missing.is_empty() { "tiada".into() } else { missing.join(", ") }));
    println!();
    if missing.iter().any(|p| ["nvram", "nvdata", "nvcfg", "persist"].contains(p)) {
        ui::err(&format!("Partition kritikal TIADA: {} — JANGAN flash dulu.", missing.join(", ")));
        return Err("Backup tidak lengkap".into());
    }
    ui::ok("Semua partition IMEI/NV/persist berjaya dibackup.");
    ui::ok(&format!("Folder: {}", dest.display()));
    ui::warn("SALIN folder ini ke Google Drive / pendrive juga!");
    Ok(dest)
}

pub fn restore(dev: &Dev) -> Result<(), String> {
    let all = list(dev);
    if all.is_empty() { return Err("Tiada backup dalam folder backups/".into()); }
    ui::header("RESTORE IMEI / NV");
    for (i, d) in all.iter().enumerate() {
        println!("  {}. {}", i + 1, d.file_name().unwrap().to_string_lossy());
    }
    let n: usize = ui::ask("Pilih nombor backup:").parse().map_err(|_| "pilihan tak sah")?;
    let src: &Path = all.get(n.wrapping_sub(1)).ok_or("pilihan tak sah")?;
    // sahkan checksum backup dulu — jangan tulis fail rosak
    if let Ok(s) = fs::read_to_string(src.join("SHA256SUMS.txt")) {
        for l in s.lines() {
            if let Some((h, f)) = l.split_once("  ") {
                if NV_PARTS.iter().any(|p| f == format!("{p}.bin")) && env::sha256_file(&src.join(f)).ok().as_deref() != Some(h) {
                    return Err(format!("{f} dalam backup ROSAK (checksum). Restore dibatalkan."));
                }
            }
        }
    }
    let parts: Vec<&str> = NV_PARTS.iter().copied().filter(|p| *p != "seccfg" && src.join(format!("{p}.bin")).is_file()).collect();
    ui::warn(&format!("Akan tulis semula: {}", parts.join(", ")));
    ui::warn("Guna HANYA bila IMEI null / tiada signal / WiFi-Bluetooth hilang selepas flash.");
    if !ui::confirm_word("Teruskan restore?", "RESTORE") { return Err("Dibatalkan.".into()); }
    let (py, pre) = env::mtkclient(dev.env)?;
    println!("\n   Matikan phone. Bila diminta, tahan Volume UP + Volume DOWN dan pasang kabel.\n");
    ui::pause("Sedia?");
    let files: Vec<String> = parts.iter().map(|p| src.join(format!("{p}.bin")).to_string_lossy().to_string()).collect();
    let mut args = pre;
    args.extend(["w".into(), parts.join(","), files.join(",")]);
    let a: Vec<&str> = args.iter().map(|s| s.as_str()).collect();
    let _ = Allow::NvRestore; // ditulis melalui mtkclient (BROM), bukan fastboot
    if cmd::run_live(&py, &a).ok() {
        ui::ok("Restore siap. Cabut kabel dan hidupkan phone.");
        Ok(())
    } else {
        Err("Restore gagal — lihat mesej di atas.".into())
    }
}
