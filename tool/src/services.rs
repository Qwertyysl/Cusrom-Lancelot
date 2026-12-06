//! Semak & baiki "CusRom Services" (app sistem my.cusrom.battery) yang membawa: notifikasi watt
//! semasa cas, tetapan CusRom dalam Settings (Bunyi, Game Space, DNS, fon...), carian Settings,
//! dan ID GSF untuk pendaftaran Play Store. Jika app ini tiada/mati, SEMUA ciri itu hilang serentak.

use crate::device::{Dev, Mode};
use crate::ui;
use std::fs;

pub const PKG: &str = "my.cusrom.battery";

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
    pub fn installed(&self) -> bool { self.path.contains("CusRomBattery") || self.path.contains(".apk") }
}

pub fn parse_path(out: &str) -> String {
    out.lines().find_map(|l| l.trim().strip_prefix("package:")).unwrap_or("").trim().to_string()
}

/// Kiraan baris 'my.cusrom.battery/...' daripada `pm query-activities --brief`.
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

/// Kumpul bukti ke logs/cusrom-servis-*.txt untuk dianalisa (crash, sebab pakej ditolak, dll.).
pub fn collect(dev: &Dev) -> std::path::PathBuf {
    let f = dev.env.dir("logs").join(format!("cusrom-servis-{}.txt", crate::now_stamp()));
    let mut t = String::new();
    let mut add = |title: &str, cmd: &str| {
        t += &format!("===== {title}\n$ {cmd}\n{}\n\n", dev.shell(cmd));
    };
    add("rom", "getprop ro.cusrom.release; getprop ro.cusrom.version; getprop ro.product.build.fingerprint");
    add("pakej", &format!("pm path {PKG}; pm list packages -d | grep cusrom; pidof {PKG}"));
    add("fail apk", "ls -la /product/priv-app/CusRomBattery/ /product/etc/permissions/ | grep -i cusrom; ls -laZ /product/priv-app/CusRomBattery/");
    add("dumpsys package", &format!("dumpsys package {PKG} | head -n 120"));
    add("tetapan settings", "pm query-activities --brief -a com.android.settings.action.EXTRA_SETTINGS");
    add("carian settings", "pm query-content-providers 2>/dev/null | grep -i search; dumpsys package providers | grep -i -A2 cusrom | head -20");
    add("crash", "logcat -b crash -d -t 300");
    add("log cusrom & package manager", &format!(
        "logcat -d -b main,system -t 6000 | grep -iE 'cusrom|{PKG}|PackageManager.*(fail|skip|error|cusrom)|privapp|Signature' | tail -n 200"));
    let _ = fs::write(&f, &t);
    f
}

/// Laporan + pembaikan automatik. Pulang Ok(true) jika semuanya sihat selepas semakan.
pub fn check_and_repair(dev: &Dev) -> Result<bool, String> {
    if dev.mode() != Mode::Android {
        dev.wait_patient(&[Mode::Android], 120, "Hidupkan phone, USB debugging ON, sambung kabel...")
            .ok_or("Phone mesti hidup dengan USB debugging ON.")?;
    }
    let mut s = read(dev);
    if !s.installed() {
        let f = collect(dev);
        ui::err("CusRom Services TIADA dalam phone — sebab itu tiada notifikasi watt, tiada tetapan");
        ui::err("CusRom/Bunyi/Game Space dalam Settings, dan ID GSF tak dapat dibaca.");
        ui::fix("Pasang build CusRom terbaru (menu Update). Jika masih tiada, hantar fail ini untuk dianalisa:");
        println!("      {}", f.display());
        return Ok(false);
    }
    ui::ok(&format!("CusRom Services v{} dipasang ({})", s.version, s.path));
    let mut fixed = false;
    if !s.enabled {
        ui::warn("App dimatikan (disabled) -> hidupkan semula.");
        dev.shell(&format!("pm enable {PKG}"));
        fixed = true;
    }
    if !s.notif {
        ui::warn("Kebenaran notifikasi belum diberi -> paparan watt semasa cas tak muncul. Memberi...");
        dev.shell(&format!("pm grant {PKG} android.permission.POST_NOTIFICATIONS"));
        fixed = true;
    }
    dev.shell(&format!("pm grant {PKG} android.permission.CAMERA"));
    if s.pid.is_empty() {
        ui::warn("Servis tidak berjalan -> mulakan.");
        dev.shell(&format!("am broadcast -a android.intent.action.ACTION_POWER_CONNECTED -n {PKG}/.BootReceiver"));
        fixed = true;
    }
    if fixed {
        std::thread::sleep(std::time::Duration::from_secs(3));
        s = read(dev);
    }
    let crash = dev.shell(&format!("logcat -b crash -d -t 200 | grep -c 'Process: {PKG}'"));
    let crashes: u32 = crash.trim().parse().unwrap_or(0);
    println!("   Berjalan       : {}", if s.pid.is_empty() { "TIDAK".into() } else { format!("ya (pid {})", s.pid) });
    println!("   Notifikasi     : {}", if s.notif { "dibenarkan" } else { "DISEKAT" });
    println!("   Tetapan dalam Settings: {} entri", s.tiles);
    let healthy = !s.pid.is_empty() && s.notif && s.tiles > 0 && crashes == 0;
    if crashes > 0 {
        ui::err(&format!("App CusRom crash {crashes} kali baru-baru ini."));
    }
    if s.tiles == 0 {
        ui::err("Settings tak nampak entri CusRom.");
    }
    if healthy {
        ui::ok("CusRom Services sihat.");
    } else if s.tiles == 0 || crashes > 0 {
        // Punca biasa selepas update kotor: cache parse PackageManager (/data/system/package_cache)
        // masih dari build lama kerana cap jari ROM tak berubah -> manifest/sumber app tak sepadan.
        // (Build CusRom baharu menukar cap jari product setiap build supaya cache dibuang sendiri.)
        ui::warn("Kemungkinan besar cache pakej lama dari update sebelum ini.");
        if ui::yes("Kosongkan cache pakej & restart? (perlu Developer options > 'Rooted debugging' ON; data selamat)", true) {
            let r = dev.adb(&["root"]);
            if r.text.contains("cannot run as root") {
                ui::err("adb root ditolak. Hidupkan 'Rooted debugging' di Developer options dan cuba lagi.");
            } else {
                std::thread::sleep(std::time::Duration::from_secs(3));
                dev.wait(&[Mode::Android], 30, "Menunggu adb (root)...");
                dev.shell("rm -rf /data/system/package_cache/*");
                dev.adb(&["reboot"]);
                std::thread::sleep(std::time::Duration::from_secs(20));
                if crate::flash::monitor_boot(dev, 10, true) {
                    dev.adb(&["unroot"]);
                    std::thread::sleep(std::time::Duration::from_secs(3));
                    dev.wait(&[Mode::Android], 30, "Menunggu adb...");
                    let s2 = read(dev);
                    if s2.tiles > 0 && !s2.pid.is_empty() {
                        ui::ok(&format!("Pulih! Settings kini nampak {} entri CusRom.", s2.tiles));
                        if !s2.notif { dev.shell(&format!("pm grant {PKG} android.permission.POST_NOTIFICATIONS")); }
                        return Ok(true);
                    }
                }
            }
        }
        let f = collect(dev);
        ui::fix(&format!("Bukti disimpan: {} — hantar fail ini jika masalah berterusan.", f.display()));
    } else {
        let f = collect(dev);
        ui::fix(&format!("Bukti disimpan: {} — hantar fail ini jika masalah berterusan.", f.display()));
    }
    Ok(healthy)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn parse() {
        assert_eq!(parse_path("package:/product/priv-app/CusRomBattery/CusRomBattery.apk\n"),
                   "/product/priv-app/CusRomBattery/CusRomBattery.apk");
        assert_eq!(parse_path(""), "");
        let q = "my.cusrom.battery/.HubActivity\nmy.cusrom.battery/.sound.SoundActivity\ncom.google.android.gms/.X\n";
        assert_eq!(count_tiles(q), 2);
        assert!(State { path: parse_path("package:/product/priv-app/CusRomBattery/CusRomBattery.apk"), ..Default::default() }.installed());
    }
}
