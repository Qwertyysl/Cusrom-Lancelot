//! Status bar report: collects what is needed to fix missing notification icons, the count badge,
//! the network speed chip and the CusRom media island around the notch (Assistant MediaPill, NotifListener, SystemHelperService).
//! Output: logs/statusbar-<time>/ + statusbar-<time>.zip, plus a short summary on screen.
use crate::device::{Dev, Mode};
use crate::ui;
use std::fs;

const ASSIST: &str = "my.cusrom.assistant";
const SHOT: &str = "/data/local/tmp/cusrom-statusbar.png";

/// Pull "key: value" style facts out of the collected dumps for the on-screen summary.
fn summary(listeners: &str, a11y: &str, appops: &str, pill_log: &str, icons_hidden: bool) -> Vec<String> {
    let mut v = vec![];
    let has = |s: &str| s.contains(ASSIST);
    v.push(format!("Notification access for Assistant: {}", if has(listeners) { "yes" } else { "NO" }));
    v.push(format!("Assistant accessibility helper on: {}", if has(a11y) { "yes" } else { "NO" }));
    let overlay = appops.lines().find(|l| l.contains("SYSTEM_ALERT_WINDOW")).map(|l| l.trim().to_string());
    v.push(format!("Overlay permission: {}", overlay.unwrap_or_else(|| "unknown".into())));
    let lines: Vec<&str> = pill_log.lines().filter(|l| l.contains(" CusRomMediaPill:")).collect();
    v.push(format!("Media island log lines: {}", lines.len()));
    if let Some(l) = lines.last() { v.push(format!("  last: {}", l.trim().chars().take(160).collect::<String>())); }
    for (tag, name) in [(": pulau:", "island"), (": lencana:", "count badge"), (": laju:", "speed chip")] {
        if let Some(l) = lines.iter().rev().find(|l| l.contains(tag)) {
            v.push(format!("  last {name}: {}", l.trim().chars().take(160).collect::<String>()));
        }
    }
    // the island build never hides the system icons; "yes" means an older Assistant is still running
    v.push(format!("System notification icons currently hidden by Assistant: {}", if icons_hidden { "YES (unexpected)" } else { "no" }));
    v
}

/// A `dumpsys statusbar` disable record line whose what1 has DISABLE_NOTIFICATION_ICONS (0x00020000).
fn disables_icons(l: &str) -> bool {
    l.split_whitespace().find_map(|w| w.strip_prefix("what1=0x"))
        .and_then(|h| u32::from_str_radix(h, 16).ok())
        .is_some_and(|v| v & 0x0002_0000 != 0)
}

pub fn run(dev: &Dev) -> Result<(), String> {
    ui::header("STATUS BAR REPORT (notification icons + count badge + media island)");
    if dev.mode() != Mode::Android {
        dev.wait_patient(&[Mode::Android], 120, "Power on the phone, USB debugging ON, connect the cable...")
            .ok_or("The phone must be on with USB debugging ON.")?;
    }
    let dir = dev.env.dir("logs").join(format!("statusbar-{}", crate::now_stamp()));
    fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    let save = |name: &str, t: &str| { let _ = fs::write(dir.join(name), t); };

    println!("\n   Reproduce the problem now, then come back here:");
    println!("     1. Unlock the phone and stay on the home screen or an app (portrait).");
    println!("     2. Play music (YouTube Music, Spotify...), then press Home so the music app is");
    println!("        in the background (the island only shows media from apps that are not in front).");
    println!("     3. Make sure there is at least one notification (e.g. Telegram/WhatsApp message).");
    println!("     4. Look at the status bar: are the icons, the count badge or the island missing?\n");
    dev.shell("log -t CusRomTool 'statusbar report: start'");
    ui::pause("Done? Leave the phone as it is");
    dev.shell("log -t CusRomTool 'statusbar report: collect'");

    ui::info("Collecting status bar state...");
    let props = dev.shell("getprop | grep -E 'ro.cusrom|ro.build.display.id|ro.lineage.version|ro.product.model'");
    save("props.txt", &props);
    save("assistant-package.txt", &dev.shell(&format!("dumpsys package {ASSIST} | grep -E 'versionName|lastUpdateTime|permission|enabled='")));
    save("assistant-services.txt", &dev.shell(&format!("dumpsys activity services {ASSIST}")));
    let listeners = dev.shell("settings get secure enabled_notification_listeners");
    let a11y = dev.shell("settings get secure enabled_accessibility_services");
    let appops = dev.shell(&format!("appops get {ASSIST}"));
    save("settings.txt", &format!(
        "enabled_notification_listeners={listeners}\nenabled_accessibility_services={a11y}\n\
         status_bar_show_silent_icons(secure)={}\nheads_up={}\npolicy_control={}\n\n[appops]\n{appops}\n\n[cusrom settings]\n{}",
        dev.shell("settings get secure status_bar_show_silent_notification_icons"),
        dev.shell("settings get global heads_up_notifications_enabled"),
        dev.shell("settings get global policy_control"),
        dev.shell("settings list secure | grep -i cusrom; settings list system | grep -i cusrom; settings list global | grep -i cusrom")));
    let sb = dev.shell("dumpsys statusbar");
    save("dumpsys-statusbar.txt", &sb);
    save("dumpsys-notification.txt", &dev.shell("dumpsys notification --noredact 2>/dev/null || dumpsys notification"));
    save("dumpsys-media-session.txt", &dev.shell("dumpsys media_session"));
    save("dumpsys-accessibility.txt", &dev.shell("dumpsys accessibility"));
    save("windows.txt", &dev.shell("dumpsys window windows | grep -iE 'Window #|mOwnerUid|mAttrs|isVisible|mHasSurface|mFrame|frames:|surface:'"));
    save("window-insets.txt", &dev.shell("dumpsys window displays | grep -iE 'cutout|insets|statusBars|caption' | head -80"));
    save("top-activity.txt", &dev.shell("dumpsys activity activities | grep -E 'topResumedActivity|ResumedActivity' | head -5"));
    save("overlays.txt", &dev.shell("cmd overlay list | grep -iE 'cusrom|systemui|statusbar|icon'"));
    save("systemui-version.txt", &dev.shell("dumpsys package com.android.systemui | grep -E 'versionName|codePath'"));

    ui::info("Collecting logs...");
    let log = dev.adb(&["shell", "logcat -d -v threadtime -b main,system,crash -t 30000"]).text;
    save("logcat-all.txt", &log);
    let pill: String = log.lines()
        .filter(|l| l.contains("CusRom") || l.contains("StatusBar") || l.contains("NotificationIcon")
            || l.contains("AccessibilityManager") || l.contains("NotificationListener") || l.contains("FATAL")
            || l.contains("AndroidRuntime"))
        .collect::<Vec<_>>().join("\n");
    save("logcat-statusbar.txt", &pill);

    // Assistant hides the system icons with StatusBarManager.disable(DISABLE_NOTIFICATION_ICONS)
    let icons_hidden = sb.lines().any(|l| l.contains(ASSIST) && disables_icons(l));

    if ui::yes("Take a screenshot and a UI layout dump of the phone screen too? (they can show notification text)", true) {
        dev.shell(&format!("screencap -p {SHOT}"));
        let _ = dev.adb(&["pull", SHOT, &dir.join("screen.png").to_string_lossy()]);
        dev.shell(&format!("rm -f {SHOT}"));
        // which status bar views SystemUI really draws (notification icons, chips, clock)
        save("ui-layout.xml", &dev.shell("uiautomator dump /data/local/tmp/cusrom-ui.xml >/dev/null 2>&1; \
            cat /data/local/tmp/cusrom-ui.xml; rm -f /data/local/tmp/cusrom-ui.xml"));
    }

    let rep = summary(&listeners, &a11y, &appops, &pill, icons_hidden);
    println!();
    for l in &rep { println!("   {l}"); }
    save("SUMMARY.txt", &rep.join("\n"));
    println!();
    ui::ok(&format!("Saved: {}", dir.display()));
    match crate::autotest::zip_dir(&dir) {
        Ok(p) => ui::ok(&format!("All files in one zip: {}", p.display())),
        Err(e) => ui::warn(&format!("Zip failed ({e}); send the folder above.")),
    }
    ui::info("Send that ZIP file to Claude so the status bar can be fixed.");
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn summary_lines() {
        let v = summary("my.cusrom.assistant/my.cusrom.assistant.pc.shell.NotifListener", "null",
            "SYSTEM_ALERT_WINDOW: allow", "12-10 10:00:00.000 1 1 I CusRomMediaPill: pill: tiada media", false);
        assert!(v[0].ends_with("yes"));
        assert!(v[1].ends_with("NO"));
        assert!(v[2].contains("allow"));
        assert!(v[3].ends_with('1'));
        assert!(v[4].contains("tiada media"));
    }

    #[test]
    fn icons_record() {
        assert!(disables_icons("[1] userId=0 what1=0x00020000 what2=0x00000000 pkg=my.cusrom.assistant"));
        assert!(!disables_icons("[1] userId=0 what1=0x00000000 what2=0x00000001 pkg=my.cusrom.assistant"));
    }
}
