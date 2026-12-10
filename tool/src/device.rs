//! Kesan keadaan phone, arahan adb/fastboot, dan PENAPIS KESELAMATAN.
//!
//! Semua arahan fastboot melalui `fb()` yang menolak:
//!  - kunci semula bootloader (oem lock / flashing lock)  -> punca brick paling biasa
//!  - flash/erase/format partition yang simpan IMEI & kalibrasi (nvram, nvdata, ...)
//!  - preloader / efuse / otp, kecuali mod pulih MIUI rasmi

use crate::cmd::{self, Out};
use crate::env::Env;
use crate::ui;
use std::thread::sleep;
use std::time::{Duration, Instant};

pub const CODENAMES: [&str; 2] = ["lancelot", "galahad"];
pub const NV_PARTS: [&str; 8] = ["nvram", "nvdata", "nvcfg", "persist", "protect1", "protect2", "proinfo", "seccfg"];
const NEVER_TOUCH: [&str; 3] = ["efuse", "otp", "flashinfo"];

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Mode { None, Android, Unauthorized, Recovery, Sideload, Fastboot, Offline }

impl Mode {
    pub fn name(&self) -> &'static str {
        match self {
            Mode::None => "no phone detected",
            Mode::Android => "Android (running)",
            Mode::Unauthorized => "Android (USB debugging not allowed yet)",
            Mode::Recovery => "Recovery",
            Mode::Sideload => "Recovery - waiting for sideload",
            Mode::Fastboot => "Fastboot",
            Mode::Offline => "offline",
        }
    }
}

#[derive(Clone, Copy, PartialEq)]
pub enum Allow { Normal, MiuiRestore, NvRestore }

/// Jenis masalah yang dikenal pasti dari output fastboot.
#[derive(PartialEq, Debug)]
pub enum FbIssue { None, Locked, Usb, NoPartition, TooLarge, Unknown }

/// Baris FAILED yang sebenar. Abaikan percubaan 'fetch super' oleh fastboot >= 37:
/// bootloader MTK tak sokong 'fetch', fastboot abaikan & teruskan flash seperti biasa.
fn real_failures(o: &Out) -> Vec<String> {
    o.text.lines().filter(|l| l.contains("FAILED"))
        .filter(|l| { let x = l.to_lowercase(); !x.contains("fetch") && !x.contains("fetching super") })
        .map(|l| l.trim().to_string()).collect()
}

/// Mesej ralat fastboot yang paling berguna untuk dipapar kepada pengguna.
pub fn error_line(o: &Out) -> String {
    real_failures(o).last().cloned()
        .or_else(|| o.text.lines().rev().find(|l| !l.trim().is_empty()).map(|l| l.trim().to_string()))
        .unwrap_or_default()
}

pub fn classify(o: &Out) -> FbIssue {
    if o.ok() && real_failures(o).is_empty() { return FbIssue::None; }
    let t = real_failures(o).join("\n").to_lowercase() + "\n" + &if o.ok() { String::new() } else { o.text.to_lowercase() };
    if t.contains("locked state") || t.contains("flashing is not allowed") || t.contains("device is locked") {
        FbIssue::Locked
    } else if ["status read failed", "no such device", "write to device failed", "failed to write",
               "[timeout]", "protocol error", "remote: 'unknown", "couldn't", "transport", "usb"]
        .iter().any(|k| t.contains(k)) {
        FbIssue::Usb
    } else if t.contains("partition does not exist") || t.contains("unknown partition") || t.contains("partition table") {
        FbIssue::NoPartition
    } else if t.contains("too large") || t.contains("exceeds") {
        FbIssue::TooLarge
    } else {
        FbIssue::Unknown
    }
}

pub struct Dev<'a> {
    pub env: &'a Env,
}

impl<'a> Dev<'a> {
    pub fn new(env: &'a Env) -> Self {
        let d = Dev { env };
        d.adb(&["start-server"]);
        d
    }

    pub fn adb(&self, args: &[&str]) -> Out { cmd::run(&self.env.adb, args, 60) }
    /// Output arahan shell; KOSONG jika adb gagal (tiada peranti/unauthorized) — mesej ralat adb
    /// tidak pernah dianggap sebagai nilai (cth "no devices" disangka prop MIUI).
    pub fn shell(&self, c: &str) -> String {
        let o = self.adb(&["shell", c]);
        if !o.ok() || o.text.starts_with("adb") || o.text.contains("no devices/emulators")
            || o.text.contains("device unauthorized") || o.text.contains("device offline") {
            return String::new();
        }
        o.text.trim().to_string()
    }
    pub fn prop(&self, k: &str) -> String { self.shell(&format!("getprop {k}")) }

    /// Satu-satunya pintu untuk arahan fastboot. Tolak arahan berbahaya.
    pub fn fb(&self, args: &[&str], allow: Allow) -> Out {
        if let Some(why) = forbidden(args, allow) {
            ui::err(&format!("BLOCKED for safety: fastboot {}", args.join(" ")));
            ui::err(why);
            return Out { code: -9, text: format!("BLOCKED: {why}") };
        }
        let long = args.first().map(|a| *a == "flash").unwrap_or(false);
        cmd::run(&self.env.fastboot, args, if long { 600 } else { 60 })
    }

    pub fn fb_var(&self, k: &str) -> String {
        let o = self.fb(&["getvar", k], Allow::Normal);
        o.text.lines()
            .find_map(|l| l.trim().strip_prefix(&format!("{k}:")).map(|v| v.trim().to_lowercase()))
            .unwrap_or_default()
    }

    pub fn mode(&self) -> Mode {
        let o = self.adb(&["devices"]);
        if let Some(m) = parse_adb_devices(&o.text) { return m; }
        let f = cmd::run(&self.env.fastboot, &["devices"], 15);
        if f.text.lines().any(|l| l.contains("fastboot")) {
            return Mode::Fastboot;
        }
        Mode::None
    }

    /// Tunggu sehingga phone masuk salah satu mod `want`. Pulangkan mod tersebut, atau None jika tamat masa.
    pub fn wait(&self, want: &[Mode], secs: u64, msg: &str) -> Option<Mode> {
        ui::info(msg);
        let t0 = Instant::now();
        let mut warned = false;
        #[allow(unused_mut)]
        let mut usb_checked = false;
        while t0.elapsed() < Duration::from_secs(secs) {
            let m = self.mode();
            if want.contains(&m) { return Some(m); }
            // Windows: menunggu fastboot >15s tanpa hasil -> semak driver
            #[cfg(windows)]
            if !usb_checked && want.contains(&Mode::Fastboot) && m == Mode::None && t0.elapsed() > Duration::from_secs(15) {
                usb_checked = true;
                crate::setup::fix_fastboot_driver(self);
            }
            // amaran 'Allow' hanya bila kita memang tunggu Android (dalam recovery ia mengelirukan)
            if m == Mode::Unauthorized && !warned && want.contains(&Mode::Android) {
                ui::warn("Allow 'USB debugging' on the phone screen (tick 'Always allow').");
                warned = true;
            }
            sleep(Duration::from_secs(2));
        }
        let _ = usb_checked;
        None
    }

    /// Macam `wait`, tapi bila masa tamat TANYA pengguna sama ada nak terus tunggu
    /// (tool tak keluar sendiri ketika pengguna masih membetulkan kabel/driver).
    pub fn wait_patient(&self, want: &[Mode], secs: u64, msg: &str) -> Option<Mode> {
        loop {
            if let Some(m) = self.wait(want, secs, msg) { return Some(m); }
            ui::warn(&format!("Still not detected (current mode: {}).", self.mode().name()));
            if !ui::yes("Keep waiting?", true) { return None; }
        }
    }

    /// 'unauthorized' boleh jadi Android biasa ATAU recovery LineageOS (adb recovery juga
    /// lapor unauthorized). Tak boleh dibezakan melalui USB -> tanya pengguna.
    pub fn ask_if_recovery(&self) -> bool {
        ui::warn("The phone has not authorised this computer yet (common on a new PC/laptop).");
        println!("   If the phone is on the normal Android screen: unlock it, tick 'Always allow from this computer',");
        println!("   then press ALLOW. If there is no pop-up: unplug & replug the cable.");
        ui::yes("Is the phone in the RECOVERY menu right now (Factory reset / Apply update)? [usually NO]", false)
    }

    pub fn has_root(&self) -> bool {
        self.mode() == Mode::Android && self.shell("su -c id").contains("uid=0")
    }

    /// Peratus bateri. Utama: `dumpsys battery` (dibenarkan untuk adb pada semua ROM, termasuk MIUI).
    /// Sandaran: sysfs (sering disekat SELinux tanpa root).
    pub fn battery(&self) -> Option<u32> {
        let d = self.shell("dumpsys battery");
        if let Some(v) = parse_dumpsys_level(&d) { return Some(v); }
        self.shell("cat /sys/class/power_supply/battery/capacity").trim().parse().ok()
            .filter(|v: &u32| *v <= 100)
    }

    /// Flash dengan pengesanan masalah & cuba semula automatik.
    pub fn flash(&self, part: &str, img: &std::path::Path, allow: Allow) -> Result<(), String> {
        let path = img.to_string_lossy().to_string();
        for attempt in 1..=3 {
            ui::info(&format!("Flash {part} ({})...", img.file_name().unwrap().to_string_lossy()));
            let o = self.fb(&["flash", part, &path], allow);
            match classify(&o) {
                FbIssue::None => { ui::ok(&format!("{part} OK")); return Ok(()); }
                FbIssue::Locked => return Err(
                    "Bootloader is LOCKED. Unlock it first with Mi Unlock (README > Unlock). Nothing was written.".into()),
                FbIssue::NoPartition => return Err(format!(
                    "Partition '{part}' missing — this may NOT be a Redmi 9 (lancelot). Stopping for safety.")),
                FbIssue::TooLarge => return Err(format!("Image too large for '{part}' — wrong file. Stopping.")),
                FbIssue::Usb | FbIssue::Unknown => {
                    if o.code == -9 { return Err(o.text); }
                    ui::fix(&format!("Flash {part} failed (attempt {attempt}/3): {}", error_line(&o)));
                    if attempt == 3 { break; }
                    ui::fix("Waiting for the phone to reappear in fastboot, then retrying...");
                    if self.wait(&[Mode::Fastboot], 90, "Waiting for fastboot...").is_none() {
                        ui::warn("Unplug & replug the cable. Use a USB 2.0 port at the back of the PC (not a hub/front port).");
                        self.wait(&[Mode::Fastboot], 120, "Waiting for fastboot...");
                    }
                }
            }
        }
        Err(format!("Failed to flash {part} after 3 attempts. Change the USB cable/port and try again."))
    }
}

/// Mod phone dari output `adb devices`. Abaikan baris daemon ('* daemon started successfully'),
/// tajuk 'List of devices attached' dan mesej 'adb server ...' / 'adb: ...'.
pub fn parse_adb_devices(text: &str) -> Option<Mode> {
    for l in text.lines() {
        let t = l.trim();
        if t.is_empty() || t.starts_with('*') || t.starts_with("List of devices")
            || t.starts_with("adb server") || t.starts_with("adb:") {
            continue;
        }
        let f: Vec<&str> = t.split_whitespace().collect();
        if f.len() >= 2 {
            return Some(match f[1] {
                "device" => Mode::Android,
                "unauthorized" => Mode::Unauthorized,
                "recovery" => Mode::Recovery,
                "sideload" => Mode::Sideload,
                "offline" => Mode::Offline,
                // baris lain (mesej ralat adb, 'gagal jalankan ...') -> bukan peranti, teruskan
                _ => continue,
            });
        }
    }
    None
}

/// Baca 'level:' (dan 'scale:' jika ada) dari output `dumpsys battery`.
pub fn parse_dumpsys_level(text: &str) -> Option<u32> {
    let get = |k: &str| text.lines().find_map(|l| l.trim().strip_prefix(k).and_then(|v| v.trim().parse::<u32>().ok()));
    let level = get("level:")?;
    let scale = get("scale:").filter(|s| *s > 0).unwrap_or(100);
    Some((level * 100 / scale).min(100))
}

/// Penapis keselamatan: Some(sebab) jika arahan fastboot ini DISEKAT.
/// Dikongsi oleh `fb()` dan semakan awal (contoh pulih MIUI) supaya peraturan sama di semua tempat.
pub fn forbidden(args: &[&str], allow: Allow) -> Option<&'static str> {
    let a: Vec<String> = args.iter().map(|s| s.to_lowercase()).collect();
    let has = |w: &str| a.iter().any(|x| x == w);
    if (has("oem") || has("flashing")) && a.iter().any(|x| x.starts_with("lock")) {
        return Some("Relocking the bootloader on a custom ROM will BRICK the phone. This tool will never do that.");
    }
    if has("flash") || has("erase") || has("format") {
        let part = a.iter().skip_while(|x| !["flash", "erase", "format"].contains(&x.as_str()))
            .nth(1).cloned().unwrap_or_default();
        let part = part.split(':').next_back().unwrap_or("").to_string();
        if NEVER_TOUCH.contains(&part.as_str()) {
            return Some("This partition must never be modified.");
        }
        if NV_PARTS.contains(&part.as_str()) && allow != Allow::NvRestore {
            return Some("This partition stores IMEI/calibration. Only the Restore menu may write it.");
        }
        if part.starts_with("preloader") && allow != Allow::MiuiRestore {
            return Some("Preloader is only written when restoring official MIUI.");
        }
        if (has("erase") || has("format")) && part == "userdata" && allow == Allow::Normal {
            return Some("Data is only wiped with your confirmation in recovery.");
        }
    }
    None
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn safety_filter() {
        assert!(forbidden(&["oem", "lock"], Allow::MiuiRestore).is_some());
        assert!(forbidden(&["flashing", "lock_critical"], Allow::MiuiRestore).is_some());
        assert!(forbidden(&["flash", "nvdata", "x.img"], Allow::Normal).is_some());
        assert!(forbidden(&["erase", "nvram"], Allow::MiuiRestore).is_some());
        assert!(forbidden(&["flash", "preloader", "p.bin"], Allow::Normal).is_some());
        assert!(forbidden(&["flash", "preloader", "p.bin"], Allow::MiuiRestore).is_none());
        assert!(forbidden(&["erase", "userdata"], Allow::Normal).is_some());
        assert!(forbidden(&["flash", "boot", "boot.img"], Allow::Normal).is_none());
        assert!(forbidden(&["flash", "nvdata", "x"], Allow::NvRestore).is_none());
        assert!(forbidden(&["oem", "unlock"], Allow::Normal).is_none());
        assert!(forbidden(&["flash", "efuse", "x"], Allow::MiuiRestore).is_some());
    }
    #[test]
    fn adb_devices_parse() {
        let daemon = "* daemon not running; starting now at tcp:5037\n* daemon started successfully\nList of devices attached\nabc123\tdevice\n";
        assert_eq!(parse_adb_devices(daemon), Some(Mode::Android));
        assert_eq!(parse_adb_devices("* daemon started successfully\nList of devices attached\n\n"), None);
        assert_eq!(parse_adb_devices("adb server version (41) doesn't match this client (39); killing...\n* daemon started successfully\nList of devices attached\nx\tsideload\n"), Some(Mode::Sideload));
        assert_eq!(parse_adb_devices("adb: failed to check server version\n"), None);
        assert_eq!(parse_adb_devices("List of devices attached\nx\tunauthorized\n"), Some(Mode::Unauthorized));
        assert_eq!(parse_adb_devices("error: cannot connect to daemon\n"), None);
        assert_eq!(parse_adb_devices("failed to run adb: No such file or directory\n"), None);
    }
    #[test]
    fn battery_parse() {
        let miui = "Current Battery Service state:\n  AC powered: false\n  USB powered: true\n  status: 2\n  health: 2\n  present: true\n  level: 96\n  scale: 100\n  voltage: 4312\n";
        assert_eq!(parse_dumpsys_level(miui), Some(96));
        assert_eq!(parse_dumpsys_level("level: 48\nscale: 50"), Some(96));
        assert_eq!(parse_dumpsys_level("cat: /sys/...: Permission denied"), None);
    }
    #[test]
    fn classify_outputs() {
        let o = |c: i32, t: &str| Out { code: c, text: t.into() };
        assert_eq!(classify(&o(0, "Sending 'boot' OKAY\nWriting 'boot' OKAY\nFinished")), FbIssue::None);
        assert_eq!(classify(&o(1, "FAILED (remote: 'Flashing is not allowed in Lock State')")), FbIssue::Locked);
        assert_eq!(classify(&o(1, "FAILED (Status read failed (No such device))")), FbIssue::Usb);
        assert_eq!(classify(&o(1, "FAILED (remote: 'partition does not exist')")), FbIssue::NoPartition);
        // output SEBENAR dari Redmi 9 pengguna (fastboot 37.0.3): flash BERJAYA walaupun ada 'Fetching super FAILED'
        let real = "Fetching super (offset=0, size=100000)             FAILED (fetch:super:0x00000000:0x00100000 request failed: remote: 'unknown command')\n\nFailed to fetch first 1048576 bytes of super partition\n\nSending 'recovery' (65536 KB)                      OKAY [  1.498s]\n\nWriting 'recovery'                                 OKAY [  0.856s]\n\nFinished. Total time: 2.363s";
        assert_eq!(classify(&o(0, real)), FbIssue::None);
        // tapi jika Writing sendiri gagal, mesti dikesan
        let bad = "Fetching super (offset=0, size=100000) FAILED (fetch:super request failed: remote: 'unknown command')\nSending 'recovery' OKAY\nWriting 'recovery' FAILED (remote: 'Write to device failed')";
        assert_ne!(classify(&o(1, bad)), FbIssue::None);
        assert!(error_line(&o(1, bad)).contains("Writing 'recovery' FAILED"));
    }
}
