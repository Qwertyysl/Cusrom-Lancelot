//! Semak & baiki "Assistant" (app sistem my.cusrom.assistant) yang membawa: notifikasi watt
//! semasa cas, tetapan CusRom dalam Settings (Bunyi, Game Space, DNS, fon...), carian Settings,
//! dan ID GSF untuk pendaftaran Play Store. Jika app ini tiada/mati, SEMUA ciri itu hilang serentak.

use crate::device::{Dev, Mode};
use crate::ui;
use std::fs;

pub const PKG: &str = "my.cusrom.assistant";

#[derive(Debug, Default, Clone, PartialEq)]
pub struct State {
    pub path: String,       // /product/priv-app/... atau kosong jika tiada
    pub version: String,    // versionName
    pub enabled: bool,
    pub pid: String,
    pub notif: bool,        // POST_NOTIFICATIONS diberi
    pub tiles: usize,       // aktiviti yang Settings nampak (EXTRA_SETTINGS)
}

impl State {
    pub fn installed(&self) -> bool { self.path.contains("Assistant") || self.path.contains(".apk") }
}

pub fn parse_path(out: &str) -> String {
    out.lines().find_map(|l| l.trim().strip_prefix("package:")).unwrap_or("").trim().to_string()
}

/// Kiraan baris 'my.cusrom.assistant/...' daripada `pm query-activities --brief`.
pub fn count_tiles(out: &str) -> usize {
    out.lines().filter(|l| l.trim().starts_with(&format!("{PKG}/"))).count()
}

pub fn read(dev: &Dev) -> State {
    let path = parse_path(&dev.shell(&format!("pm path {PKG}")));
    let dump = if path.is_empty() { String::new() } else { dev.shell(&format!("dumpsys package {PKG}")) };
    let version = dump.lines().find_map(|l| l.trim().strip_prefix("versionName=")).unwrap_or("").to_string();
    let enabled = !path.is_empty() && !dump.contains("enabled=2") && !dump.contains("enabled=3");
    let notif = dump.lines().any(|l| l.contains("android.permission.POST_NOTIFICATIONS: granted=true"));
    let pid = dev.shell(&format!("pidof {PKG}"));
    let tiles = count_tiles(&dev.shell("pm query-activities --brief -a com.android.settings.action.EXTRA_SETTINGS"));
    State { path, version, enabled, pid, notif, tiles }
}

/// Kumpul bukti ke logs/cusrom-services-*.txt untuk dianalisa (crash, sebab pakej ditolak, dll.).
pub fn collect(dev: &Dev) -> std::path::PathBuf {
    let f = dev.env.dir("logs").join(format!("cusrom-services-{}.txt", crate::now_stamp()));
    let mut t = String::new();
    let mut add = |title: &str, cmd: &str| {
        t += &format!("===== {title}\n$ {cmd}\n{}\n\n", dev.shell(cmd));
    };
    add("rom", "getprop ro.cusrom.release; getprop ro.cusrom.version; getprop ro.product.build.fingerprint");
    add("packages", &format!("pm path {PKG}; pm list packages -d | grep cusrom; pidof {PKG}"));
    add("apk files", "ls -la /product/priv-app/Assistant/ /product/etc/permissions/ | grep -i cusrom; ls -laZ /product/priv-app/Assistant/");
    add("dumpsys package", &format!("dumpsys package {PKG} | head -n 120"));
    add("settings entries", "pm query-activities --brief -a com.android.settings.action.EXTRA_SETTINGS");
    add("settings search", "pm query-content-providers 2>/dev/null | grep -i search; dumpsys package providers | grep -i -A2 cusrom | head -20");
    add("crash", "logcat -b crash -d -t 300");
    add("log cusrom & package manager", &format!(
        "logcat -d -b main,system -t 6000 | grep -iE 'cusrom|{PKG}|PackageManager.*(fail|skip|error|cusrom)|privapp|Signature' | tail -n 200"));
    let _ = fs::write(&f, &t);
    f
}

/// Laporan + pembaikan automatik. Pulang Ok(true) jika semuanya sihat selepas semakan.
pub fn check_and_repair(dev: &Dev) -> Result<bool, String> {
    if dev.mode() != Mode::Android {
        dev.wait_patient(&[Mode::Android], 120, "Power on the phone, USB debugging ON, connect the cable...")
            .ok_or("The phone must be on with USB debugging ON.")?;
    }
    let mut s = read(dev);
    if !s.installed() {
        let f = collect(dev);
        ui::err("Assistant is MISSING from the phone — that is why there is no watt notification, no CusRom/Sound/");
        ui::err("Game Space settings in Settings, and the GSF ID cannot be read.");
        ui::fix("Install the latest CusRom build (Update menu). If it is still missing, send this file for analysis:");
        println!("      {}", f.display());
        return Ok(false);
    }
    ui::ok(&format!("Assistant v{} installed ({})", s.version, s.path));
    let mut fixed = false;
    if !s.enabled {
        ui::warn("App is disabled -> enabling it again.");
        dev.shell(&format!("pm enable {PKG}"));
        fixed = true;
    }
    if !s.notif {
        ui::warn("Notification permission not granted -> the watt display while charging won't appear. Granting...");
        dev.shell(&format!("pm grant {PKG} android.permission.POST_NOTIFICATIONS"));
        fixed = true;
    }
    dev.shell(&format!("pm grant {PKG} android.permission.CAMERA"));
    if s.pid.is_empty() {
        ui::warn("Service not running -> starting it.");
        dev.shell(&format!("am broadcast -a android.intent.action.ACTION_POWER_CONNECTED -n {PKG}/.BootReceiver"));
        fixed = true;
    }
    if fixed {
        std::thread::sleep(std::time::Duration::from_secs(3));
        s = read(dev);
    }
    let crash = dev.shell(&format!("logcat -b crash -d -t 200 | grep -c 'Process: {PKG}'"));
    let crashes: u32 = crash.trim().parse().unwrap_or(0);
    println!("   Running        : {}", if s.pid.is_empty() { "NO".into() } else { format!("yes (pid {})", s.pid) });
    println!("   Notifications  : {}", if s.notif { "allowed" } else { "BLOCKED" });
    println!("   Entries in Settings: {} entries", s.tiles);
    let healthy = !s.pid.is_empty() && s.notif && s.tiles > 0 && crashes == 0;
    if crashes > 0 {
        ui::err(&format!("CusRom app crashed {crashes} times recently."));
    }
    if s.tiles == 0 {
        ui::err("Settings does not show the CusRom entries.");
    }
    if healthy {
        ui::ok("Assistant is healthy.");
    } else if s.tiles == 0 || crashes > 0 {
        // Punca biasa selepas update kotor: cache parse PackageManager (/data/system/package_cache)
        // masih dari build lama kerana cap jari ROM tak berubah -> manifest/sumber app tak sepadan.
        // (Build CusRom baharu menukar cap jari product setiap build supaya cache dibuang sendiri.)
        ui::warn("Most likely a stale package cache from a previous update.");
        if ui::yes("Clear the package cache & restart? (needs Developer options > 'Rooted debugging' ON; data is safe)", true) {
            let r = dev.adb(&["root"]);
            if r.text.contains("cannot run as root") {
                ui::err("adb root denied. Turn on 'Rooted debugging' in Developer options and try again.");
            } else {
                std::thread::sleep(std::time::Duration::from_secs(3));
                dev.wait(&[Mode::Android], 30, "Waiting for adb (root)...");
                dev.shell("rm -rf /data/system/package_cache/*");
                dev.adb(&["reboot"]);
                std::thread::sleep(std::time::Duration::from_secs(20));
                if crate::flash::monitor_boot(dev, 10, true) {
                    dev.adb(&["unroot"]);
                    std::thread::sleep(std::time::Duration::from_secs(3));
                    dev.wait(&[Mode::Android], 30, "Waiting for adb...");
                    let s2 = read(dev);
                    if s2.tiles > 0 && !s2.pid.is_empty() {
                        ui::ok(&format!("Recovered! Settings now shows {} CusRom entries.", s2.tiles));
                        if !s2.notif { dev.shell(&format!("pm grant {PKG} android.permission.POST_NOTIFICATIONS")); }
                        return Ok(true);
                    }
                }
            }
        }
        let f = collect(dev);
        ui::fix(&format!("Evidence saved: {} — send this file if the problem continues.", f.display()));
    } else {
        let f = collect(dev);
        ui::fix(&format!("Evidence saved: {} — send this file if the problem continues.", f.display()));
    }
    Ok(healthy)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn parse() {
        assert_eq!(parse_path("package:/product/priv-app/Assistant/Assistant.apk\n"),
                   "/product/priv-app/Assistant/Assistant.apk");
        assert_eq!(parse_path(""), "");
        let q = "my.cusrom.assistant/.HubActivity\nmy.cusrom.assistant/.sound.SoundActivity\ncom.google.android.gms/.X\n";
        assert_eq!(count_tiles(q), 2);
        assert!(State { path: parse_path("package:/product/priv-app/Assistant/Assistant.apk"), ..Default::default() }.installed());
    }
}
