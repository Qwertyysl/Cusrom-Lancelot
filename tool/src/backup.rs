//! Backup partition penting (IMEI/NV/persist) & restore.

use crate::cmd;
use crate::device::{Allow, Dev, Mode, NV_PARTS};
use crate::env;
use crate::ui;
use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};

const BIG: [&str; 4] = ["userdata", "super", "cache", "metadata"];
/// Partition yang WAJIB lengkap untuk backup dikira sah.
const CRITICAL: [&str; 4] = ["nvram", "nvdata", "nvcfg", "persist"];

/// "hash  nama" (format sha256sum) -> nama => hash
fn read_sums(dir: &Path) -> Option<HashMap<String, String>> {
    let s = fs::read_to_string(dir.join("SHA256SUMS.txt")).ok()?;
    Some(s.lines().filter_map(|l| l.split_once("  "))
        .map(|(h, f)| (f.trim().to_string(), h.trim().to_lowercase())).collect())
}

/// "nama saiz" (dari blockdev, kaedah root sahaja) -> nama => saiz
fn read_sizes(dir: &Path) -> Option<HashMap<String, u64>> {
    let s = fs::read_to_string(dir.join("SIZES.txt")).ok()?;
    Some(s.lines().filter_map(|l| {
        let (n, v) = l.trim().split_once(' ')?;
        Some((n.to_string(), v.trim().parse().ok()?))
    }).collect())
}

/// Fail `{p}.bin` sah: ada, tak kosong, saiz sama dengan SIZES.txt (jika ada) & SHA256 sepadan.
fn part_ok(dir: &Path, p: &str, sums: &HashMap<String, String>, sizes: Option<&HashMap<String, u64>>) -> bool {
    let f = format!("{p}.bin");
    let len = dir.join(&f).metadata().map(|m| m.len()).unwrap_or(0);
    if len == 0 { return false; }
    if let Some(sz) = sizes {
        if sz.get(p) != Some(&len) { return false; }
    }
    match sums.get(&f) {
        Some(h) => env::sha256_file(&dir.join(&f)).map(|g| &g == h).unwrap_or(false),
        None => false,
    }
}

/// Backup lengkap & tidak rosak untuk SEMUA partition NV kritikal?
fn backup_ok(dir: &Path) -> bool {
    let Some(sums) = read_sums(dir) else { return false };
    let sizes = read_sizes(dir);
    CRITICAL.iter().all(|p| part_ok(dir, p, &sums, sizes.as_ref()))
}

pub fn list(dev: &Dev) -> Vec<PathBuf> {
    let mut v: Vec<PathBuf> = fs::read_dir(dev.env.dir("backups")).into_iter().flatten().flatten()
        .map(|e| e.path()).filter(|p| p.is_dir()).collect();
    v.sort();
    v.reverse();
    v
}

/// Ada backup yang mengandungi SEMUA partition NV kritikal, lengkap (saiz) & sah (SHA256)?
pub fn has_valid(dev: &Dev) -> Option<PathBuf> {
    list(dev).into_iter().find(|d| backup_ok(d))
}

pub fn run(dev: &Dev, full: bool) -> Result<PathBuf, String> {
    let kind = if full { "full" } else { "critical" };
    let dest = dev.env.dir("backups").join(format!("{}-{kind}", crate::now_stamp()));
    fs::create_dir_all(&dest).map_err(|e| e.to_string())?;
    let skip: Vec<&str> = if full { vec!["userdata"] } else { BIG.to_vec() };
    ui::header(&format!("BACKUP {}", kind.to_uppercase()));
    ui::info(&format!("Saving to: {}", dest.display()));
    ui::warn("Photos/WhatsApp/personal files are NOT included — copy them to a PC/Google Drive yourself.");
    // baca maklumat phone SEKARANG (kaedah BROM: phone akan dimatikan sebentar lagi)
    let android = dev.mode() == Mode::Android;
    let model = if android { dev.prop("ro.product.model") } else { "?".into() };
    let serial = if android { dev.prop("ro.serialno") } else { String::new() };

    let method;
    if dev.has_root() {
        method = "root";
        ui::ok("Root detected — backing up directly from the running phone.");
        let names = dev.shell("su -c 'ls /dev/block/by-name'");
        let parts: Vec<&str> = names.split_whitespace().filter(|p| !skip.contains(p)).collect();
        let mut bad: Vec<String> = vec![];
        let mut sizes = String::new();
        for (i, p) in parts.iter().enumerate() {
            let out = dest.join(format!("{p}.bin"));
            let f = fs::File::create(&out).map_err(|e| e.to_string())?;
            let st = Command::new(&dev.env.adb)
                .args(["exec-out", &format!("su -c 'dd if=/dev/block/by-name/{p} bs=4M 2>/dev/null'")])
                .stdin(Stdio::null()).stdout(Stdio::from(f)).stderr(Stdio::null()).status();
            let dd_ok = st.map(|s| s.success()).unwrap_or(false);
            let want: u64 = dev.shell(&format!("su -c 'blockdev --getsize64 /dev/block/by-name/{p}'")).parse().unwrap_or(0);
            let got = out.metadata().map(|m| m.len()).unwrap_or(0);
            // saiz sebenar tak dapat dibaca (want 0) = tak dapat disahkan -> dikira rosak
            let ok = dd_ok && want > 0 && want == got;
            if want > 0 { sizes += &format!("{p} {want}\n"); }
            if !ok { bad.push(p.to_string()); }
            println!("  [{:>2}/{}] {p:<14} {:>8} KB {}", i + 1, parts.len(), got / 1024,
                if ok { "\x1b[32mOK\x1b[0m" } else if !dd_ok { "\x1b[31mREAD FAILED\x1b[0m" } else { "\x1b[31mWRONG SIZE\x1b[0m" });
        }
        let _ = fs::write(dest.join("SIZES.txt"), sizes);
        let bad_crit: Vec<&String> = bad.iter().filter(|p| CRITICAL.contains(&p.as_str())).collect();
        if !bad_crit.is_empty() {
            // SHA256SUMS.txt sengaja TIDAK ditulis -> folder ini tidak akan dikira backup sah
            ui::err(&format!("Critical partition incomplete/corrupt: {} — DO NOT flash yet.",
                bad_crit.iter().map(|s| s.as_str()).collect::<Vec<_>>().join(", ")));
            return Err(format!("Backup incomplete ({}). Try again (another USB port/cable), or use the BROM method.",
                bad_crit.iter().map(|s| s.as_str()).collect::<Vec<_>>().join(", ")));
        }
        if !bad.is_empty() {
            // buang fail tak lengkap supaya tidak disangka sah (restore akan melangkaunya)
            for p in &bad { let _ = fs::remove_file(dest.join(format!("{p}.bin"))); }
            ui::warn(&format!("Non-critical partition incomplete (removed from the backup): {}", bad.join(", ")));
        }
    } else {
        method = "mtkclient (BROM)";
        ui::info("No root — using BROM mode (the phone MUST be off).");
        let (py, pre) = env::mtkclient(dev.env)?;
        println!(
            "\n   1. Unplug the USB cable from the phone.\n   2. Power the phone off completely.\n   3. When you see 'Waiting for PreLoader VCOM', HOLD Volume UP + Volume DOWN\n      together, then PLUG IN the cable. Release the buttons when the text starts moving.\n");
        ui::pause("Ready?");
        let mut args: Vec<String> = pre;
        args.extend(["rl".into(), dest.to_string_lossy().into(), "--skip".into(), skip.join(",")]);
        let a: Vec<&str> = args.iter().map(|s| s.as_str()).collect();
        let o = cmd::run_live(&py, &a);
        if !o.ok() {
            if o.has("preloader vcom") || o.has("timeout") {
                return Err("BROM mode failed. Some newer firmware blocks BROM.\n   \
                    Plan B: temporary root (Magisk) on MIUI, then run this backup again\n   \
                    — the tool will use the root method automatically. See README > Backup plan B.".into());
            }
            return Err("mtkclient failed — see the message above. Try another USB port.".into());
        }
    }

    let missing: Vec<&str> = NV_PARTS.iter().copied()
        .filter(|p| dest.join(format!("{p}.bin")).metadata().map(|m| m.len() == 0).unwrap_or(true)).collect();
    ui::info("Computing checksums...");
    let mut sums = String::new();
    let mut files: Vec<PathBuf> = fs::read_dir(&dest).map_err(|e| e.to_string())?.flatten().map(|e| e.path()).collect();
    files.sort();
    for f in &files {
        if let Ok(h) = env::sha256_file(f) {
            sums += &format!("{h}  {}\n", f.file_name().unwrap().to_string_lossy());
        }
    }
    let _ = fs::write(dest.join("SHA256SUMS.txt"), sums);
    let _ = fs::write(dest.join("INFO.txt"), format!(
        "Type: {kind}\nMethod: {method}\nModel: {model}\nSerial: {}\nTime: {}\nPartitions: {}\nCritical missing: {}\n",
        if serial.is_empty() { "?" } else { serial.as_str() },
        crate::now_stamp(), files.len(), if missing.is_empty() { "none".into() } else { missing.join(", ") }));
    println!();
    if missing.iter().any(|p| CRITICAL.contains(p)) {
        ui::err(&format!("Critical partition MISSING: {} — DO NOT flash yet.", missing.join(", ")));
        return Err("Backup incomplete".into());
    }
    ui::ok("All IMEI/NV/persist partitions were backed up successfully.");
    ui::ok(&format!("Folder: {}", dest.display()));
    ui::warn("COPY this folder to Google Drive / a USB drive as well!");
    Ok(dest)
}

pub fn restore(dev: &Dev) -> Result<(), String> {
    let all = list(dev);
    if all.is_empty() { return Err("No backup in the backups/ folder".into()); }
    ui::header("RESTORE IMEI / NV");
    for (i, d) in all.iter().enumerate() {
        println!("  {}. {}", i + 1, d.file_name().unwrap().to_string_lossy());
    }
    let n: usize = ui::ask("Choose backup number:").parse().map_err(|_| "invalid choice")?;
    let src: &Path = all.get(n.wrapping_sub(1)).ok_or("invalid choice")?;
    // sahkan checksum backup dulu — WAJIB; jangan tulis fail rosak / tak disahkan
    let sums = read_sums(src).ok_or("This backup has no SHA256SUMS.txt — cannot verify the files are intact. Restore cancelled.")?;
    let sizes = read_sizes(src);
    let parts: Vec<&str> = NV_PARTS.iter().copied().filter(|p| *p != "seccfg" && src.join(format!("{p}.bin")).is_file()).collect();
    if parts.is_empty() { return Err("No NV files in this backup.".into()); }
    ui::info("Verifying backup checksums...");
    for p in &parts {
        if !part_ok(src, p, &sums, sizes.as_ref()) {
            return Err(format!("{p}.bin in the backup is CORRUPT / incomplete / has no checksum. Restore cancelled."));
        }
    }
    ui::ok("All backup files are valid (SHA256 matches).");
    // backup dari phone LAIN = IMEI/kalibrasi phone lain -> amaran keras
    let info = fs::read_to_string(src.join("INFO.txt")).unwrap_or_default();
    let saved = info.lines().find_map(|l| l.strip_prefix("Serial:")).map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty() && s != "?");
    if let Some(saved) = saved {
        let now = match dev.mode() {
            Mode::Android => dev.prop("ro.serialno"),
            Mode::Fastboot => dev.fb_var("serialno"),
            _ => String::new(),
        };
        if now.is_empty() {
            ui::warn("Cannot read the phone's serial number now — make sure yourself this backup is from the SAME phone.");
        } else if !now.eq_ignore_ascii_case(&saved) {
            ui::err(&format!("This backup is from ANOTHER phone (backup serial: {saved}, current phone: {now})."));
            ui::err("Restoring another phone's NV = wrong IMEI/calibration, network may be lost & it may be illegal.");
            if !ui::confirm_word("Continue ANYWAY with another phone's backup?", "OTHER PHONE") {
                return Err("Cancelled — choose a backup from this phone.".into());
            }
        } else {
            ui::ok("Serial number matches — backup is from the same phone.");
        }
    }
    ui::warn(&format!("Will overwrite: {}", parts.join(", ")));
    ui::warn("Use ONLY when IMEI is null / no signal / WiFi-Bluetooth missing after flashing.");
    if !ui::confirm_word("Continue with restore?", "RESTORE") { return Err("Cancelled.".into()); }
    let (py, pre) = env::mtkclient(dev.env)?;
    println!("\n   Power the phone off. When asked, hold Volume UP + Volume DOWN and plug in the cable.\n");
    ui::pause("Ready?");
    let files: Vec<String> = parts.iter().map(|p| src.join(format!("{p}.bin")).to_string_lossy().to_string()).collect();
    let mut args = pre;
    args.extend(["w".into(), parts.join(","), files.join(",")]);
    let a: Vec<&str> = args.iter().map(|s| s.as_str()).collect();
    let _ = Allow::NvRestore; // ditulis melalui mtkclient (BROM), bukan fastboot
    if cmd::run_live(&py, &a).ok() {
        ui::ok("Restore done. Unplug the cable and power on the phone.");
        Ok(())
    } else {
        Err("Restore failed — see the message above.".into())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn backup_validity() {
        let d = std::env::temp_dir().join(format!("lancelot-bk-test-{}", std::process::id()));
        let _ = fs::remove_dir_all(&d);
        fs::create_dir_all(&d).unwrap();
        let mut sums = String::new();
        let mut sizes = String::new();
        for p in CRITICAL {
            fs::write(d.join(format!("{p}.bin")), p.repeat(10)).unwrap();
            sums += &format!("{}  {p}.bin\n", env::sha256_file(&d.join(format!("{p}.bin"))).unwrap());
            sizes += &format!("{p} {}\n", p.len() * 10);
        }
        // tiada SHA256SUMS.txt -> tak sah
        assert!(!backup_ok(&d));
        fs::write(d.join("SHA256SUMS.txt"), &sums).unwrap();
        assert!(backup_ok(&d)); // kaedah mtkclient: tiada SIZES.txt
        fs::write(d.join("SIZES.txt"), &sizes).unwrap();
        assert!(backup_ok(&d));
        // saiz partition sebenar lebih besar (dd terpotong) -> tak sah
        fs::write(d.join("SIZES.txt"), sizes.replace("nvdata 60", "nvdata 4096")).unwrap();
        assert!(!backup_ok(&d));
        fs::write(d.join("SIZES.txt"), &sizes).unwrap();
        // fail rosak selepas backup -> checksum tak sepadan
        fs::write(d.join("nvram.bin"), "x".repeat(50)).unwrap();
        assert!(!backup_ok(&d));
        let _ = fs::remove_dir_all(&d);
    }
}
