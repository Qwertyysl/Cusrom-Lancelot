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
    ui::header("SEMAK & BAIKI DRIVER USB");
    ui::info("Mengimbas peranti USB phone dalam Windows...");
    let devs = devices();
    let present: Vec<_> = devs.iter().filter(|d| d.3).collect();
    let ghosts: Vec<_> = devs.iter().filter(|d| !d.3).collect();
    println!("\n  Bersambung sekarang ({}):", present.len());
    for (st, n, id, _) in &present {
        let tag = if st == "OK" { "\x1b[32mOK\x1b[0m" } else { "\x1b[31mDRIVER BERMASALAH\x1b[0m" };
        println!("    [{tag}] {n}  ({id})");
    }
    println!("\n  Peranti \"hantu\" (pernah disambung, kini tiada): {}", ghosts.len());
    for (_, n, _, _) in ghosts.iter().take(12) { println!("    - {n}"); }
    if ghosts.len() > 12 { println!("    ... dan {} lagi", ghosts.len() - 12); }

    let pk = packages();
    println!("\n  Pakej driver ADB/fastboot dalam Windows: {}", pk.len());
    for (inf, name, prov, ver) in &pk { println!("    {inf}  {prov}  v{ver}  ({name})"); }

    let wrong = wrong_adb_drivers();
    for (n, inf, prov) in &wrong {
        ui::err(&format!("'{n}' guna driver {prov} ({inf}) — driver lama ini menyebabkan adb TIDAK nampak phone."));
    }
    let bad = present.iter().filter(|d| d.0 != "OK").count();
    if ghosts.is_empty() && bad == 0 && wrong.is_empty() && !pk.is_empty() {
        ui::ok("Driver nampak bersih. Jika phone masih tak dikesan: tukar kabel DATA & port USB 2.0.");
        return Ok(());
    }
    println!();
    ui::warn("Pembersihan akan:");
    println!("   1. Buang {} peranti hantu (peranti tak bersambung — selamat, Windows cipta semula bila disambung)", ghosts.len());
    println!("   2. Buang pakej driver ADB Google LAMA (yang terbaru dikekalkan)");
    if !wrong.is_empty() {
        println!("   2b. Buang driver ADB bukan-Google yang mengganggu: {} (Windows guna driver ADB terbina dalam)",
            wrong.iter().map(|w| w.1.as_str()).collect::<Vec<_>>().join(", "));
    }
    println!("   3. Pasang semula Google USB Driver r13 yang bersih");
    println!("   Driver lain (tetikus, papan kekunci, storan, dll) TIDAK disentuh. Cabut kabel phone dulu.");
    if !ui::yes("Teruskan pembersihan? (perlu izin Admin)", true) { return Err("Dibatalkan.".into()); }

    let dir = dev.env.dir("logs");
    let report = dir.join("driver-clean.txt");
    let script = dir.join("driver-clean.ps1");
    let body = format!(r#"
$ErrorActionPreference = 'Continue'
$out = @()
Get-PnpDevice | Where-Object {{ -not $_.Present -and ($_.InstanceId -match '{VIDS}' -or $_.Class -eq 'AndroidUsbDeviceClass') }} | ForEach-Object {{
  $r = pnputil /remove-device "$($_.InstanceId)" 2>&1 | Out-String
  $out += "HANTU $($_.FriendlyName): $($r.Trim())"
}}
$pk = Get-WindowsDriver -Online | Where-Object {{ $_.OriginalFileName -match 'android_winusb\.inf$' }} | Sort-Object {{ [version]$_.Version }} -Descending
if ($pk.Count -gt 1) {{
  $pk | Select-Object -Skip 1 | ForEach-Object {{
    $r = pnputil /delete-driver $_.Driver /uninstall /force 2>&1 | Out-String
    $out += "PAKEJ LAMA $($_.Driver) v$($_.Version): $($r.Trim())"
  }}
}}
foreach ($inf in @({wrong_list})) {{
  $r = pnputil /delete-driver $inf /uninstall /force 2>&1 | Out-String
  $out += "DRIVER GANGGU $inf : $($r.Trim())"
}}
$out += "SIMPAN: $(($pk | Select-Object -First 1).Driver) v$(($pk | Select-Object -First 1).Version)"
$out | Set-Content -Encoding UTF8 '{report}'
"#, report = report.display().to_string().replace('\'', "''"),
        wrong_list = wrong.iter().map(|w| format!("'{}'", w.1.replace('\'', "''"))).collect::<Vec<_>>().join(","));
    fs::write(&script, body).map_err(|e| e.to_string())?;
    // laporan lama tak boleh disangka hasil larian ini (cth UAC ditolak)
    let _ = fs::remove_file(&report);
    let launch = format!("$p = Start-Process powershell -ArgumentList '-NoProfile','-ExecutionPolicy','Bypass','-File',{} -Verb RunAs -Wait -PassThru; exit $p.ExitCode",
        crate::setup::ps_arg(&script.to_string_lossy()));
    ui::warn("Windows akan tanya kebenaran Admin (UAC) — tekan 'Yes'.");
    ps(&launch, 600);
    match fs::read_to_string(&report) {
        Ok(t) => { for l in t.lines() { println!("   {l}"); } ui::ok("Pembersihan selesai."); }
        Err(_) => return Err("Pembersihan tidak berjalan (UAC ditolak?).".into()),
    }
    crate::setup::reinstall_usb_driver(dev)?;
    ui::ok("Siap. Sambung semula phone. Untuk fastboot Xiaomi, tool akan bimbing pilih driver sekali lagi jika perlu.");
    Ok(())
}

#[cfg(not(windows))]
pub fn run(_dev: &Dev) -> Result<(), String> {
    ui::header("SEMAK DRIVER USB");
    let o = cmd::run(Path::new("lsusb"), &[], 20);
    let hits: Vec<&str> = o.text.lines().filter(|l| ["18d1", "2717", "0e8d"].iter().any(|v| l.contains(v))).collect();
    if hits.is_empty() { ui::warn("Phone tak kelihatan dalam lsusb. Tukar kabel/port."); }
    for h in hits { println!("   {h}"); }
    ui::info("Linux tak perlu driver. Jika 'no permissions': pasang android-udev-rules atau jalankan dengan sudo.");
    Ok(())
}
