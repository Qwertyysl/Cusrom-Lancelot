//! Daftar peranti di Google (laluan rasmi untuk ROM custom) supaya Play Store/GApps
//! tidak disekat sebagai "uncertified": baca ID GSF melalui app CusROM Bateri,
//! salin ke clipboard, buka halaman pendaftaran Google.

use crate::device::{Dev, Mode};
use crate::ui;

pub const REG_URL: &str = "https://www.google.com/android/uncertified";

/// Ambil 'data="..."' dari output `am broadcast`.
pub fn parse_broadcast_data(out: &str) -> Option<String> {
    let i = out.find("data=\"")? + 6;
    let rest = &out[i..];
    Some(rest[..rest.find('"')?].to_string())
}

fn open_url(url: &str) {
    #[cfg(windows)]
    { let _ = std::process::Command::new("cmd").args(["/c", "start", "", url]).spawn(); }
    #[cfg(not(windows))]
    { let _ = std::process::Command::new("xdg-open").arg(url).spawn(); }
}

fn copy_clipboard(text: &str) {
    #[cfg(windows)]
    {
        use std::io::Write;
        if let Ok(mut c) = std::process::Command::new("clip").stdin(std::process::Stdio::piped()).spawn() {
            if let Some(mut i) = c.stdin.take() { let _ = i.write_all(text.as_bytes()); }
            let _ = c.wait();
            ui::ok("ID disalin ke clipboard (Ctrl+V untuk tampal).");
        }
    }
    #[cfg(not(windows))]
    let _ = text;
}

pub fn run(dev: &Dev) -> Result<(), String> {
    ui::header("DAFTAR PLAY PROTECT (Play Store 'uncertified')");
    if dev.mode() != Mode::Android {
        dev.wait_patient(&[Mode::Android], 120, "Hidupkan phone, USB debugging ON, sambung kabel...")
            .ok_or("Phone mesti hidup dengan USB debugging ON.")?;
    }
    let o = dev.adb(&["shell", "am broadcast -a my.cusrom.battery.GSF_ID -n my.cusrom.battery/.BootReceiver"]);
    let id = parse_broadcast_data(&o.text).filter(|s| s.chars().all(|c| c.is_ascii_digit()) && !s.is_empty())
        .ok_or("ID GSF tak dapat dibaca. Pastikan ROM CusROM terkini (app CusROM Bateri versi baru),\n   \
                buka Play Store sekali dan log masuk akaun Google, kemudian cuba lagi.")?;
    println!("\n   ID GSF peranti ini:  \x1b[1;33m{id}\x1b[0m\n");
    copy_clipboard(&id);
    println!("   Langkah:");
    println!("   1. Halaman Google akan dibuka. Log masuk dengan AKAUN GOOGLE YANG SAMA seperti di phone.");
    println!("   2. Tampal ID di atas, tick 'I'm not a robot', tekan Register.");
    println!("   3. Tunggu 5-30 minit (kadang-kadang sehingga beberapa jam).");
    println!("   4. Di phone: Settings > Apps > Google Play Store > Storage > Clear storage, kemudian restart.");
    println!("      JANGAN 'clear storage' Google Services Framework — ID GSF akan bertukar.");
    open_url(REG_URL);
    ui::warn("Nota: pendaftaran membenarkan GApps berfungsi. Ujian Play Integrity (app bank dll.) tetap");
    ui::warn("gagal pada bootloader yang unlocked — itu sekatan Google pada perkakasan, bukan ROM.");
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn broadcast() {
        let out = "Broadcasting: Intent { act=my.cusrom.battery.GSF_ID flg=0x400000 }\nBroadcast completed: result=0, data=\"3812345678901234567\"";
        assert_eq!(parse_broadcast_data(out).as_deref(), Some("3812345678901234567"));
        assert_eq!(parse_broadcast_data("Broadcast completed: result=0"), None);
    }
}
