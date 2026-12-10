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
            ui::ok("ID copied to the clipboard (Ctrl+V to paste).");
        }
    }
    #[cfg(not(windows))]
    let _ = text;
}

/// ID GSF sah = nombor (16-19 digit perpuluhan).
pub fn valid_id(s: &str) -> bool { !s.is_empty() && s.len() >= 10 && s.chars().all(|c| c.is_ascii_digit()) }

/// Sandaran tanpa app CusRom: adb root (LineageOS userdebug, perlu 'Rooted debugging' ON)
/// -> tarik gservices.db -> baca dengan sqlite3 dari platform-tools.
fn gsf_via_root(dev: &Dev) -> Option<String> {
    let r = dev.adb(&["root"]);
    if r.text.contains("cannot run as root") { return None; }
    if !r.text.contains("already running as root") {
        std::thread::sleep(std::time::Duration::from_secs(3));
        dev.wait(&[Mode::Android], 30, "Waiting for adb (root)...")?;
    }
    let tmp = dev.env.dir("logs").join("gsf-tmp");
    let _ = std::fs::create_dir_all(&tmp);
    let db = "/data/data/com.google.android.gsf/databases/gservices.db";
    let ok = dev.adb(&["pull", db, &tmp.join("gservices.db").to_string_lossy()]).ok();
    for ext in ["-wal", "-shm"] {
        let _ = dev.adb(&["pull", &format!("{db}{ext}"), &tmp.join(format!("gservices.db{ext}")).to_string_lossy()]);
    }
    dev.adb(&["unroot"]);
    if !ok { return None; }
    let sqlite = dev.env.adb.with_file_name(if cfg!(windows) { "sqlite3.exe" } else { "sqlite3" });
    let o = crate::cmd::run(&sqlite, &[&tmp.join("gservices.db").to_string_lossy(),
        "select value from main where name='android_id';"], 30);
    let _ = std::fs::remove_dir_all(&tmp);
    let v = o.text.trim().to_string();
    valid_id(&v).then_some(v)
}

pub fn run(dev: &Dev) -> Result<(), String> {
    ui::header("REGISTER PLAY PROTECT (Play Store 'uncertified')");
    if dev.mode() != Mode::Android {
        dev.wait_patient(&[Mode::Android], 120, "Power on the phone, USB debugging ON, connect the cable...")
            .ok_or("The phone must be on with USB debugging ON.")?;
    }
    if dev.shell("pm path com.google.android.gsf").is_empty() {
        return Err("Google Services Framework is not in this ROM (GApps not installed).".into());
    }
    let st = crate::services::read(dev);
    let mut id = None;
    if st.installed() {
        let o = dev.adb(&["shell", "am broadcast -a my.cusrom.assistant.GSF_ID -n my.cusrom.assistant/.BootReceiver"]);
        match parse_broadcast_data(&o.text) {
            Some(v) if valid_id(&v) => id = Some(v),
            Some(_) => return Err("Google has not generated a GSF ID for this phone yet.\n   \
                Open the Play Store once, sign in to a Google account, wait 1-2 minutes, then try again.".into()),
            None => ui::warn("Assistant did not answer — trying the second method."),
        }
    } else {
        ui::warn("Assistant is not on the phone (see Doctor) — trying the second method.");
    }
    if id.is_none() {
        ui::info("Second method: read the ID directly (needs Developer options > 'Rooted debugging' ON).");
        id = gsf_via_root(dev);
        if id.is_none() && ui::yes("Turn on 'Rooted debugging' in Developer options now, then try again?", true) {
            ui::pause("Turned it on? Press ENTER");
            id = gsf_via_root(dev);
        }
    }
    let id = id.ok_or("Cannot read the GSF ID. Run the Doctor menu (checks Assistant) and send the\n   \
        logs/cusrom-services-*.txt file for analysis.")?;
    println!("\n   This device's GSF ID:  \x1b[1;33m{id}\x1b[0m\n");
    copy_clipboard(&id);
    println!("   Steps:");
    println!("   1. A Google page will open. Sign in with the SAME GOOGLE ACCOUNT as on the phone.");
    println!("   2. Paste the ID above, tick 'I'm not a robot', press Register.");
    println!("   3. Wait 5-30 minutes (sometimes up to a few hours).");
    println!("   4. On the phone: Settings > Apps > Google Play Store > Storage > Clear storage, then restart.");
    println!("      DO NOT 'clear storage' on Google Services Framework — the GSF ID would change.");
    open_url(REG_URL);
    ui::warn("Note: registering lets GApps work. The Play Integrity test (banking apps etc.) still");
    ui::warn("fails on an unlocked bootloader — that is a Google hardware restriction, not the ROM.");
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn broadcast() {
        let out = "Broadcasting: Intent { act=my.cusrom.assistant.GSF_ID flg=0x400000 }\nBroadcast completed: result=0, data=\"3812345678901234567\"";
        assert_eq!(parse_broadcast_data(out).as_deref(), Some("3812345678901234567"));
        assert_eq!(parse_broadcast_data("Broadcast completed: result=0"), None);
        assert!(valid_id("3812345678901234567"));
        assert!(!valid_id("NONE (open Play Store)"));
    }
}
