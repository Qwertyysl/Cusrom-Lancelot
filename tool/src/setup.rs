//! Semak persediaan PC + phone sebelum flash. Setiap item yang kurang boleh
//! dimuat turun / dipasang terus. Flash hanya dibenarkan bila semua item WAJIB siap.

use crate::backup;
use crate::cmd;
use crate::device::{Dev, Mode, CODENAMES};
use crate::env::{self, IS_WIN};
use crate::release;
use crate::ui;
#[allow(unused_imports)]
use std::fs;
use std::path::{Path, PathBuf};

#[derive(Clone, Copy, PartialEq)]
pub enum Purpose { Install, Backup, Any }

struct Item {
    name: &'static str,
    ok: bool,
    detail: String,
    required: bool,
    fix: Option<fn(&Dev) -> Result<(), String>>,
}

fn row(it: &Item) {
    let (mark, col) = if it.ok { ("SIAP ", "1;32") } else if it.required { ("PERLU", "1;31") } else { ("PILIHAN", "1;33") };
    println!("  \x1b[{col}m[{mark:^7}]\x1b[0m {:<28} {}", it.name, it.detail);
}

// ------------------------------------------------------------------ semakan individu

fn internet() -> (bool, String) {
    match ureq::get("https://api.github.com").set("User-Agent", "lancelot-tool").call() {
        Ok(_) => (true, "OK".into()),
        // ada balasan HTTP (contoh 403 had kadar) = sambungan internet wujud
        Err(ureq::Error::Status(code, _)) => (true, format!("OK (GitHub balas {code})")),
        Err(e) => (false, format!("tiada sambungan ({e})")),
    }
}

fn free_gb(path: &Path) -> Option<u64> {
    if IS_WIN {
        let drive = path.to_string_lossy().chars().next()?.to_string();
        let ps = PathBuf::from("powershell");
        let o = cmd::run(&ps, &["-NoProfile", "-Command", &format!("(Get-PSDrive {drive}).Free")], 30);
        o.text.trim().parse::<u64>().ok().map(|b| b >> 30)
    } else {
        let o = cmd::run(Path::new("df"), &["-Pk", &path.to_string_lossy()], 30);
        o.text.lines().nth(1)?.split_whitespace().nth(3)?.parse::<u64>().ok().map(|k| k >> 20)
    }
}

#[cfg(windows)]
fn usb_driver_ok() -> bool {
    let o = cmd::run(Path::new("pnputil"), &["/enum-drivers"], 60);
    o.has("android_winusb.inf") || o.has("Google, Inc.") || o.has("Xiaomi")
}

#[cfg(windows)]
fn usbdk_ok() -> bool {
    Path::new(r"C:\Windows\System32\drivers\UsbDk.sys").is_file()
}

fn mtkclient_ok(dev: &Dev) -> bool {
    let emb = dev.env.home.join("py").join("python.exe");
    let tries: Vec<(PathBuf, Vec<&str>)> = vec![
        (emb, vec![]), (PathBuf::from("py"), vec!["-3"]), (PathBuf::from("python"), vec![]), (PathBuf::from("python3"), vec![]),
    ];
    tries.into_iter().any(|(p, pre)| {
        let mut a = pre.clone();
        a.extend(["-c", "import mtkclient"]);
        cmd::run(&p, &a, 30).ok()
    })
}

// ------------------------------------------------------------------ pemasang (Windows perlu izin Admin / UAC)

/// Satu elemen `-ArgumentList` untuk `Start-Process` (dalam string PowerShell '...').
/// Start-Process menyambung elemen dengan ruang TANPA petik, jadi laluan berruang
/// (cth `C:\Users\Ahmad Ali\...`) mesti dibungkus "..." di dalam string itu.
#[cfg(any(windows, test))]
pub(crate) fn ps_arg(a: &str) -> String {
    let inner = if a.contains(' ') || a.contains('\t') {
        // '\' di hujung akan escape '"' penutup -> gandakan
        let trail = a.len() - a.trim_end_matches('\\').len();
        format!("\"{a}{}\"", "\\".repeat(trail))
    } else {
        a.to_string()
    };
    format!("'{}'", inner.replace('\'', "''"))
}

#[cfg(windows)]
fn elevated(prog: &str, args: &[String]) -> Result<(), String> {
    let list = args.iter().map(|a| ps_arg(a)).collect::<Vec<_>>().join(",");
    let ps = format!("$p = Start-Process -FilePath '{}' -ArgumentList {list} -Verb RunAs -Wait -PassThru; exit $p.ExitCode",
        prog.replace('\'', "''"));
    ui::warn("Windows akan tanya kebenaran Admin (UAC) — tekan 'Yes'.");
    let o = cmd::run(Path::new("powershell"), &["-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", &ps], 900);
    if o.ok() { Ok(()) } else { Err(format!("pemasangan gagal / dibatalkan: {}", o.text.trim())) }
}

/// Windows: cari phone yang Windows nampak tapi driver-nya bermasalah (biasanya fastboot Xiaomi 18D1:D00D).
/// Pulangkan senarai (nama, status, instance id).
#[cfg(windows)]
pub fn problem_usb_devices() -> Vec<(String, String, String)> {
    let ps = "Get-PnpDevice -PresentOnly | Where-Object { $_.InstanceId -match 'VID_(18D1|2717|0E8D|0BB4)' } | \
              ForEach-Object { \"$($_.Status)|$($_.FriendlyName)|$($_.InstanceId)\" }";
    let o = cmd::run(Path::new("powershell"), &["-NoProfile", "-Command", ps], 60);
    o.text.lines().filter_map(|l| {
        let f: Vec<&str> = l.trim().splitn(3, '|').collect();
        (f.len() == 3 && f[0] != "OK").then(|| (f[1].to_string(), f[0].to_string(), f[2].to_string()))
    }).collect()
}

/// Windows: phone dalam fastboot tapi tak dikesan -> kesan sebab & bimbing pasang driver.
#[cfg(windows)]
pub fn fix_fastboot_driver(dev: &Dev) {
    let wrong = crate::drivers::wrong_adb_drivers();
    if !wrong.is_empty() {
        for (n, inf, prov) in &wrong {
            ui::err(&format!("Windows nampak '{n}' tetapi guna driver {prov} ({inf}) — adb/fastboot tak dapat guna driver ini."));
        }
        if ui::yes("Baiki driver sekarang? (buang driver lama, guna driver Google/Windows)", true) {
            if let Err(e) = crate::drivers::run(dev) { ui::err(&e); }
        }
        return;
    }
    let bad = problem_usb_devices();
    if bad.is_empty() {
        ui::warn("Windows tak nampak phone langsung. Tukar kabel (kabel DATA asal) dan port USB 2.0 belakang PC.");
        return;
    }
    for (name, st, id) in &bad {
        ui::err(&format!("Windows nampak '{name}' ({id}) tapi driver BELUM dipasang [{st}]."));
    }
    let inf = dev.env.home.join("bin").join("usb_driver").join("android_winusb.inf");
    if !inf.is_file() {
        ui::fix("Muat turun & sediakan Google USB Driver dulu...");
        if let Err(e) = install_usb_driver(dev) { ui::err(&e); }
    }
    ui::fix("Driver fastboot Xiaomi perlu dipilih secara manual sekali sahaja (Windows tak padankan sendiri).");
    println!("
   Device Manager akan dibuka. Kemudian:
     1. Cari 'Android' (ada tanda kuning, bawah 'Other devices')
     2. Klik kanan > Update driver > Browse my computer for drivers
     3. Let me pick from a list > (pilih 'Android Device' jika ada, atau 'Show All Devices')
     4. Have Disk... > Browse > pilih fail ini:
          {}
     5. Pilih 'Android Bootloader Interface' > Next > Yes (abaikan amaran)
   Tool akan kesan phone sendiri sebaik sahaja driver dipasang.
", inf.display());
    let _ = std::process::Command::new("mmc").arg("devmgmt.msc").spawn();
}

#[cfg(windows)]
pub fn reinstall_usb_driver(dev: &Dev) -> Result<(), String> { install_usb_driver(dev) }

#[cfg(windows)]
fn install_usb_driver(dev: &Dev) -> Result<(), String> {
    let dir = dev.env.dir("bin");
    let z = dir.join("usb_driver.zip");
    env::download("https://dl.google.com/android/repository/usb_driver_r13-windows.zip", &z, "Google USB Driver")?;
    let f = fs::File::open(&z).map_err(|e| e.to_string())?;
    zip::ZipArchive::new(f).map_err(|e| e.to_string())?.extract(&dir).map_err(|e| e.to_string())?;
    let inf = dir.join("usb_driver").join("android_winusb.inf");
    elevated("pnputil", &["/add-driver".into(), inf.to_string_lossy().into(), "/install".into()])?;
    ui::ok("Google USB Driver dipasang. Cabut & pasang semula kabel phone.");
    Ok(())
}

#[cfg(windows)]
fn install_usbdk(dev: &Dev) -> Result<(), String> {
    let rel: serde_json::Value = ureq::get("https://api.github.com/repos/daynix/UsbDk/releases/latest")
        .set("User-Agent", "lancelot-tool").call().map_err(|e| e.to_string())?.into_json().map_err(|e| e.to_string())?;
    let asset = rel["assets"].as_array().and_then(|a| a.iter().find(|x|
        x["name"].as_str().map(|n| n.ends_with("x64.msi")).unwrap_or(false))).ok_or("fail UsbDk x64 tak dijumpai")?;
    let msi = dev.env.dir("bin").join(asset["name"].as_str().unwrap());
    env::download(asset["browser_download_url"].as_str().unwrap(), &msi, "UsbDk")?;
    elevated("msiexec", &["/i".into(), msi.to_string_lossy().into(), "/passive".into(), "/norestart".into()])?;
    ui::ok("UsbDk dipasang. RESTART PC sebelum backup mod BROM.");
    Ok(())
}

fn install_mtk(dev: &Dev) -> Result<(), String> { env::mtkclient(dev.env).map(|_| ()) }

fn download_rom(dev: &Dev) -> Result<(), String> { release::latest(dev.env, true).map(|_| ()) }

fn do_backup(dev: &Dev) -> Result<(), String> { backup::run(dev, false).map(|_| ()) }

// ------------------------------------------------------------------ senarai penuh

fn collect(dev: &Dev, purpose: Purpose) -> Vec<Item> {
    let mut v = vec![];
    let (net_ok, net) = internet();
    v.push(Item { name: "Internet", ok: net_ok, detail: net, required: purpose == Purpose::Install, fix: None });

    v.push(Item { name: "adb & fastboot (Google)", ok: dev.env.adb.is_file(),
        detail: dev.env.adb.parent().map(|p| p.display().to_string()).unwrap_or_default(), required: true, fix: None });

    if IS_WIN {
        #[cfg(windows)]
        v.push(Item { name: "Driver USB (adb/fastboot)", ok: usb_driver_ok(), detail: "Google USB Driver".into(),
            required: purpose == Purpose::Install, fix: Some(install_usb_driver) });
        #[cfg(windows)]
        v.push(Item { name: "Driver UsbDk (backup BROM)", ok: usbdk_ok(), detail: "perlu jika phone tiada root".into(),
            required: false, fix: Some(install_usbdk) });
    }
    v.push(Item { name: "mtkclient (backup BROM)", ok: mtkclient_ok(dev), detail: "Python mudah alih + mtkclient".into(),
        required: false, fix: Some(install_mtk) });

    let gb = free_gb(&dev.env.home);
    v.push(Item { name: "Ruang disk (>= 6 GB)", ok: gb.map(|g| g >= 6).unwrap_or(true),
        detail: gb.map(|g| format!("{g} GB kosong")).unwrap_or("tak dapat dibaca".into()), required: purpose == Purpose::Install, fix: None });

    if purpose == Purpose::Install {
        let cached = release::cached(dev.env).into_iter().find(|r| r.zip().is_file());
        v.push(Item { name: "ROM CusROM dimuat turun", ok: cached.is_some(),
            detail: cached.map(|r| format!("{} ({})", r.tag, r.version())).unwrap_or("belum (akan dimuat turun semasa pasang)".into()),
            required: false, fix: Some(download_rom) });
    }

    // phone
    let m = dev.mode();
    let connected = m != Mode::None && m != Mode::Offline;
    // (backup BROM perlukan phone MATI — jadi sambungan hanya wajib untuk pasang)
    let detail = if m == Mode::Unauthorized { "disambung (recovery, atau Android belum 'Allow')".into() } else { m.name().to_string() };
    v.push(Item { name: "Phone disambung", ok: connected, detail,
        required: purpose == Purpose::Install, fix: None });
    if m == Mode::Android {
        let code = dev.prop("ro.product.device");
        v.push(Item { name: "Model Redmi 9 (lancelot)", ok: CODENAMES.contains(&code.as_str()),
            detail: format!("{} / {code}", dev.prop("ro.product.model")), required: true, fix: None });
        // sama dengan flash::preflight: TERKUNCI hanya jika flash.locked == "1" (atau verifiedbootstate green);
        // prop kosong/tak dikenali = "tak pasti", tidak menyekat
        let locked = dev.prop("ro.boot.flash.locked");
        let green = dev.prop("ro.boot.verifiedbootstate") == "green";
        let (ok, detail) = match locked.as_str() {
            _ if locked == "1" || green => (false, "TERKUNCI — unlock dengan Mi Unlock".to_string()),
            "0" => (true, "unlocked".to_string()),
            _ => (true, "tak pasti — pastikan sudah unlock dengan Mi Unlock".to_string()),
        };
        v.push(Item { name: "Bootloader unlocked", ok, detail, required: purpose == Purpose::Install, fix: None });
        let (ok, detail) = match dev.battery() {
            Some(b) => (b >= 50, format!("{b}%")),
            // tak dapat dibaca: jangan sekat, tapi beri amaran
            None => (true, "tak dapat dibaca — pastikan sendiri > 50%".into()),
        };
        v.push(Item { name: "Bateri >= 50%", ok, detail, required: purpose == Purpose::Install, fix: None });
        let on_cus = !dev.prop("ro.cusrom.version").is_empty();
        let android = dev.prop("ro.build.version.release");
        let miui = dev.prop("ro.miui.ui.version.name");
        v.push(Item { name: "Firmware MIUI 13 / Android 12", ok: on_cus || (android == "12" && !miui.is_empty()),
            detail: if on_cus { "sudah CusROM".into() } else { format!("MIUI {miui} / Android {android}") },
            required: purpose == Purpose::Install, fix: None });
        let nfc = !dev.shell("pm list features | grep android.hardware.nfc").is_empty();
        v.push(Item { name: "NFC (varian galahad)", ok: nfc, detail: if nfc { "ada".into() } else { "tiada pada model ini".into() },
            required: false, fix: None });
    }
    if purpose == Purpose::Backup { return v; }
    let bk = backup::has_valid(dev); // sekali sahaja (semakan SHA256 ambil masa)
    v.push(Item { name: "Backup IMEI/NV", ok: bk.is_some(),
        detail: bk.map(|p| p.file_name().unwrap().to_string_lossy().to_string()).unwrap_or("belum".into()),
        required: purpose == Purpose::Install, fix: Some(do_backup) });
    v
}

/// Papar senarai semak, tawar pasang yang kurang. Ok(()) hanya jika semua WAJIB siap.
pub fn ensure_ready(dev: &Dev, purpose: Purpose) -> Result<(), String> {
    loop {
        ui::header("SEMAK PERSEDIAAN");
        ui::info("Menyemak PC dan phone...");
        let items = collect(dev, purpose);
        for it in &items { row(it); }
        let missing: Vec<&Item> = items.iter().filter(|i| !i.ok && i.required).collect();
        let fixable: Vec<&Item> = items.iter().filter(|i| !i.ok && i.fix.is_some()).collect();
        if missing.is_empty() && fixable.iter().all(|i| !i.required) {
            ui::ok("Semua keperluan WAJIB siap.");
            if fixable.is_empty() || !ui::yes("Pasang item PILIHAN yang belum ada juga?", false) {
                return Ok(());
            }
        }
        if fixable.is_empty() {
            for m in &missing {
                ui::err(&format!("{}: {} — perlu dibaiki secara manual (lihat README).", m.name, m.detail));
            }
            return Err("Persediaan belum lengkap. Flash TIDAK dibenarkan lagi.".into());
        }
        println!("\n  Boleh dipasang/dibuat terus:");
        for (i, it) in fixable.iter().enumerate() {
            println!("   {}. {}{}", i + 1, it.name, if it.required { " (WAJIB)" } else { "" });
        }
        println!("   A. Semua di atas     0. Batal");
        let ch = ui::ask("Pilih:").to_uppercase();
        if ch == "0" || ch.is_empty() {
            if missing.is_empty() { return Ok(()); }
            return Err("Persediaan belum lengkap. Flash TIDAK dibenarkan lagi.".into());
        }
        let picks: Vec<&&Item> = if ch == "A" { fixable.iter().collect() } else {
            ch.split([',', ' ']).filter_map(|s| s.trim().parse::<usize>().ok()).filter_map(|n| fixable.get(n.wrapping_sub(1))).collect()
        };
        for it in picks {
            ui::info(&format!("Memasang: {}", it.name));
            if let Err(e) = (it.fix.unwrap())(dev) { ui::err(&format!("{}: {e}", it.name)); }
        }
        // ulang semakan selepas pemasangan
    }
}

#[cfg(test)]
mod tests {
    #[test]
    fn ps_arg_quoting() {
        use super::ps_arg;
        assert_eq!(ps_arg("/install"), "'/install'");
        assert_eq!(ps_arg(r"C:\Users\Ahmad Ali\x.inf"), r#"'"C:\Users\Ahmad Ali\x.inf"'"#);
        assert_eq!(ps_arg(r"C:\Users\O'Neil Ali\x.inf"), r#"'"C:\Users\O''Neil Ali\x.inf"'"#);
        assert_eq!(ps_arg(r"C:\Users\O'Neil\x.inf"), r"'C:\Users\O''Neil\x.inf'");
        assert_eq!(ps_arg(r"C:\a b\"), r#"'"C:\a b\\"'"#);
    }
}
