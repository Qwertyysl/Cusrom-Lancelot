//! Semak & bersihkan driver USB phone (Windows).
//!  - Senarai peranti Android/ADB/Fastboot/MediaTek (yang bersambung & "hantu" yang pernah bersambung)
//!  - Senarai pakej driver ADB dalam Driver Store
//!  - Bersihkan: buang peranti hantu (tak bersambung) + pakej android_winusb LAMA (yang terbaru dikekalkan)
//!    + pasang semula Google USB Driver r13. Tiada driver sistem Windows atau peranti lain disentuh.

use crate::cmd;
use crate::device::Dev;
use crate::ui;
#[cfg(windows)]
use std::fs;
use std::path::Path;

#[cfg(windows)]
const VIDS: &str = "VID_(18D1|2717|0E8D|0BB4|22B8|04E8)";

#[cfg(windows)]
fn ps(script: &str, secs: u64) -> String {
    cmd::run(Path::new("powershell"), &["-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", script], secs).text
}

/// Peranti berkaitan phone: (status, nama, instance id, bersambung?)
#[cfg(windows)]
fn devices() -> Vec<(String, String, String, bool)> {
    let s = format!("Get-PnpDevice | Where-Object {{ $_.InstanceId -match '{VIDS}' -or $_.Class -eq 'AndroidUsbDeviceClass' }} | \
        ForEach-Object {{ \"$($_.Status)|$($_.FriendlyName)|$($_.InstanceId)|$($_.Present)\" }}");
    ps(&s, 90).lines().filter_map(|l| {
        let f: Vec<&str> = l.trim().splitn(4, '|').collect();
        (f.len() == 4).then(|| (f[0].into(), f[1].into(), f[2].into(), f[3].eq_ignore_ascii_case("True")))
    }).collect()
}

/// Pakej driver pihak ketiga berkaitan ADB: (oemNN.inf, fail asal, pembekal, versi)
#[cfg(windows)]
fn packages() -> Vec<(String, String, String, String)> {
    // Win32_PnPSignedDriver tidak perlu Admin; dedup ikut InfName
    let s = "Get-CimInstance Win32_PnPSignedDriver | Where-Object { $_.InfName -like 'oem*.inf' -and \
        ($_.DeviceClass -eq 'AndroidUsbDeviceClass' -or $_.DeviceName -match 'ADB|Android|Bootloader|MediaTek|PreLoader|Fastboot') } | \
        Sort-Object InfName -Unique | ForEach-Object { \"$($_.InfName)|$($_.DriverProviderName)|$($_.DriverVersion)|$($_.DeviceName)\" }";
    ps(s, 120).lines().filter_map(|l| {
        let f: Vec<&str> = l.trim().splitn(4, '|').collect();
        (f.len() == 4).then(|| (f[0].into(), f[3].into(), f[1].into(), f[2].into()))
    }).collect()
}

/// Peranti phone yang SEDANG bersambung tetapi diikat pada driver ADB/fastboot bukan-Google
/// (cth "Android ADB Interface" MediaTek lama). Driver ini menyebabkan `adb devices` kosong walaupun
/// Device Manager tunjuk OK. Pulang (nama peranti, oemNN.inf, pembekal).
#[cfg(windows)]
pub fn wrong_adb_drivers() -> Vec<(String, String, String)> {
    let s = format!("$p = Get-PnpDevice -PresentOnly | Where-Object {{ $_.InstanceId -match '{VIDS}' }} | ForEach-Object {{ $_.InstanceId }}; \
        Get-CimInstance Win32_PnPSignedDriver | Where-Object {{ $p -contains $_.DeviceID -and $_.InfName -like 'oem*.inf' -and \
        $_.DeviceName -match 'ADB|Bootloader|Fastboot' -and $_.DriverProviderName -notmatch 'Google' }} | \
        ForEach-Object {{ \"$($_.DeviceName)|$($_.InfName)|$($_.DriverProviderName)\" }}");
    ps(&s, 90).lines().filter_map(|l| {
        let f: Vec<&str> = l.trim().splitn(3, '|').collect();
        (f.len() == 3).then(|| (f[0].into(), f[1].into(), f[2].into()))
    }).collect()
}

#[cfg(windows)]
pub fn run(dev: &Dev) -> Result<(), String> {
    ui::header("CHECK & FIX USB DRIVERS");
    ui::info("Scanning the phone's USB devices in Windows...");
    let devs = devices();
    let present: Vec<_> = devs.iter().filter(|d| d.3).collect();
    let ghosts: Vec<_> = devs.iter().filter(|d| !d.3).collect();
    println!("\n  Connected now ({}):", present.len());
    for (st, n, id, _) in &present {
        let tag = if st == "OK" { "\x1b[32mOK\x1b[0m" } else { "\x1b[31mDRIVER PROBLEM\x1b[0m" };
        println!("    [{tag}] {n}  ({id})");
    }
    println!("\n  \"Ghost\" devices (connected before, gone now): {}", ghosts.len());
    for (_, n, _, _) in ghosts.iter().take(12) { println!("    - {n}"); }
    if ghosts.len() > 12 { println!("    ... and {} more", ghosts.len() - 12); }

    let pk = packages();
    println!("\n  ADB/fastboot driver packages in Windows: {}", pk.len());
    for (inf, name, prov, ver) in &pk { println!("    {inf}  {prov}  v{ver}  ({name})"); }

    let wrong = wrong_adb_drivers();
    for (n, inf, prov) in &wrong {
        ui::err(&format!("'{n}' uses the {prov} driver ({inf}) — this old driver makes adb NOT see the phone."));
    }
    let bad = present.iter().filter(|d| d.0 != "OK").count();
    if ghosts.is_empty() && bad == 0 && wrong.is_empty() && !pk.is_empty() {
        ui::ok("Drivers look clean. If the phone is still not detected: change the DATA cable & use a USB 2.0 port.");
        return Ok(());
    }
    println!();
    ui::warn("The cleanup will:");
    println!("   1. Remove {} ghost devices (unplugged devices — safe, Windows recreates them when plugged in)", ghosts.len());
    println!("   2. Remove OLD Google ADB driver packages (the newest one is kept)");
    if !wrong.is_empty() {
        println!("   2b. Remove interfering non-Google ADB drivers: {} (Windows uses its built-in ADB driver)",
            wrong.iter().map(|w| w.1.as_str()).collect::<Vec<_>>().join(", "));
    }
    println!("   3. Reinstall a clean Google USB Driver r13");
    println!("   Other drivers (mouse, keyboard, storage, etc.) are NOT touched. Unplug the phone cable first.");
    if !ui::yes("Continue with the cleanup? (needs Admin permission)", true) { return Err("Cancelled.".into()); }

    let dir = dev.env.dir("logs");
    let report = dir.join("driver-clean.txt");
    let script = dir.join("driver-clean.ps1");
    let body = format!(r#"
$ErrorActionPreference = 'Continue'
$out = @()
Get-PnpDevice | Where-Object {{ -not $_.Present -and ($_.InstanceId -match '{VIDS}' -or $_.Class -eq 'AndroidUsbDeviceClass') }} | ForEach-Object {{
  $r = pnputil /remove-device "$($_.InstanceId)" 2>&1 | Out-String
  $out += "GHOST $($_.FriendlyName): $($r.Trim())"
}}
$pk = Get-WindowsDriver -Online | Where-Object {{ $_.OriginalFileName -match 'android_winusb\.inf$' }} | Sort-Object {{ [version]$_.Version }} -Descending
if ($pk.Count -gt 1) {{
  $pk | Select-Object -Skip 1 | ForEach-Object {{
    $r = pnputil /delete-driver $_.Driver /uninstall /force 2>&1 | Out-String
    $out += "OLD PACKAGE $($_.Driver) v$($_.Version): $($r.Trim())"
  }}
}}
foreach ($inf in @({wrong_list})) {{
  $r = pnputil /delete-driver $inf /uninstall /force 2>&1 | Out-String
  $out += "INTERFERING DRIVER $inf : $($r.Trim())"
}}
$out += "KEPT: $(($pk | Select-Object -First 1).Driver) v$(($pk | Select-Object -First 1).Version)"
$out | Set-Content -Encoding UTF8 '{report}'
"#, report = report.display().to_string().replace('\'', "''"),
        wrong_list = wrong.iter().map(|w| format!("'{}'", w.1.replace('\'', "''"))).collect::<Vec<_>>().join(","));
    fs::write(&script, body).map_err(|e| e.to_string())?;
    // laporan lama tak boleh disangka hasil larian ini (cth UAC ditolak)
    let _ = fs::remove_file(&report);
    let launch = format!("$p = Start-Process powershell -ArgumentList '-NoProfile','-ExecutionPolicy','Bypass','-File',{} -Verb RunAs -Wait -PassThru; exit $p.ExitCode",
        crate::setup::ps_arg(&script.to_string_lossy()));
    ui::warn("Windows will ask for Admin permission (UAC) — press 'Yes'.");
    ps(&launch, 600);
    match fs::read_to_string(&report) {
        Ok(t) => { for l in t.lines() { println!("   {l}"); } ui::ok("Cleanup finished."); }
        Err(_) => return Err("The cleanup did not run (UAC denied?).".into()),
    }
    crate::setup::reinstall_usb_driver(dev)?;
    ui::ok("Done. Reconnect the phone. For Xiaomi fastboot, the tool will guide you to pick the driver again if needed.");
    Ok(())
}

#[cfg(not(windows))]
pub fn run(_dev: &Dev) -> Result<(), String> {
    ui::header("CHECK USB DRIVERS");
    let o = cmd::run(Path::new("lsusb"), &[], 20);
    let hits: Vec<&str> = o.text.lines().filter(|l| ["18d1", "2717", "0e8d"].iter().any(|v| l.contains(v))).collect();
    if hits.is_empty() { ui::warn("Phone not visible in lsusb. Change the cable/port."); }
    for h in hits { println!("   {h}"); }
    ui::info("Linux needs no drivers. If you get 'no permissions': install android-udev-rules or add a udev rule (see README > Linux).");
    Ok(())
}
