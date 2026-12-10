//! UJIAN KESERASIAN ROM <-> KERNEL <-> VENDOR (tanpa root).
//!
//! Semua yang boleh dibaca oleh adb shell biasa:
//!   - log penuh (`logcat -b all`, termasuk log boot jika pengguna pilih mula semula phone dahulu)
//!     dianalisa: penolakan SELinux (avc) dihimpun ikut domain/sasaran/kelas, property ditolak,
//!     HAL tiada dalam manifest VINTF, ralat linker, servis init mati/berulang, crash native,
//!     libprocessgroup, ART userfaultfd, bpf, lmkd, ralat proses vendor, amaran kernel
//!   - ciri kernel yang dilihat dari ruang pengguna: PSI, uclamp, bpf, sistem fail, zram, lru_gen
//!   - HAL yang berdaftar (AIDL `service list`, HIDL `lshal`), dropbox (tombstone/ANR/crash)
//!   - ujian asap baca sahaja: sensor, kamera, audio, Wi-Fi, Bluetooth, GNSS, radio, getar,
//!     cap jari, paparan, haba, wakelock. TIADA keadaan diubah (radio yang mati dibiarkan mati).
//!
//! Setiap probe ada tiga hasil: OK, DITOLAK (SELinux/kebenaran) atau TIADA, supaya "tiada
//! masalah" hanya dilapor bila sumber benar-benar dibaca.
//!
//! Privasi: probe hanya menyimpan fakta terbitan untuk Wi-Fi, lokasi dan radio (tiada SSID, koordinat,
//! nombor). Log yang disimpan tidak termasuk penimbal radio.

use crate::device::{Dev, Mode};
use crate::ui;
use std::collections::BTreeMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::thread::sleep;
use std::time::{Duration, Instant};

const LOG: &str = "/data/local/tmp/cusrom-kompat-log.txt";
/// Penimbal log (tanpa radio). Penimbal kernel hanya jika build membenarkannya.
const BUFS: &str = "B=main,system,crash,events; logcat -b kernel -d -t 1 >/dev/null 2>&1 && B=$B,kernel";

#[derive(Clone, Copy, PartialEq, Debug)]
enum St { Ok, Ditolak, Tiada }

impl St {
    fn name(self) -> &'static str {
        match self { St::Ok => "OK", St::Ditolak => "DENIED", St::Tiada => "MISSING" }
    }
}

/// Kelaskan output probe (stderr digabung): ditolak / tiada / ok.
fn classify(out: &str) -> St {
    let o = out.to_ascii_lowercase();
    if o.contains("permission denied") || o.contains("securityexception") || o.contains("not allowed")
        || o.contains("operation not permitted") || o.contains("requires permission") {
        St::Ditolak
    } else if o.trim().is_empty() || o.contains("no such file") || o.contains("not found")
        || o.contains("can't find service") || o.contains("inaccessible or not found") || o.contains("unknown command") {
        St::Tiada
    } else {
        St::Ok
    }
}

struct Probe<'a> { dev: &'a Dev<'a>, raw: String }

impl<'a> Probe<'a> {
    /// Jalankan arahan (stderr digabung, kod keluar diabaikan supaya ralat dapat dibaca).
    fn run(&self, cmd: &str) -> String {
        let o = self.dev.adb(&["shell", &format!("{cmd} 2>&1; echo __rc=$?")]);
        let t = o.text.replace('\r', "");
        t.lines().filter(|l| !l.starts_with("__rc=")).collect::<Vec<_>>().join("\n").trim().to_string()
    }
    /// Jalankan & simpan output mentah (hanya untuk sumber yang tiada data peribadi).
    fn keep(&mut self, cmd: &str) -> (St, String) {
        let out = self.run(cmd);
        let st = classify(&out);
        self.raw += &format!("\n$ {cmd}   [{}]\n{out}\n", st.name());
        (st, out)
    }
}

fn norm(s: &str) -> String {
    let mut out = String::new();
    let mut digit = false;
    for ch in s.chars() {
        if ch.is_ascii_digit() { if !digit { out.push('#'); } digit = true; } else { out.push(ch); digit = false; }
    }
    out.chars().take(150).collect()
}

/// "MM-DD HH:MM:SS.mmm  pid  tid L Tag: mesej" -> (pid, aras, tag, mesej)
fn parse(l: &str) -> Option<(&str, &str, &str, &str)> {
    let mut it = l.split_whitespace();
    let (_d, _t, pid, _tid, lvl) = (it.next()?, it.next()?, it.next()?, it.next()?, it.next()?);
    if lvl.len() != 1 || !pid.chars().all(|c| c.is_ascii_digit()) { return None; }
    let at = l.find(&format!(" {lvl} "))? + 3;
    let rest = &l[at..];
    let (tag, msg) = rest.split_once(": ").unwrap_or((rest, ""));
    Some((pid, lvl, tag.trim(), msg))
}

fn field<'b>(l: &'b str, key: &str) -> &'b str {
    l.split_whitespace().find_map(|w| w.strip_prefix(key)).unwrap_or("").trim_matches('"')
}

/// "u:r:untrusted_app_34:s0:c202,c256" -> "untrusted_app_34"
fn ctx_type(c: &str) -> &str { c.split(':').nth(2).unwrap_or(c) }

fn bump(m: &mut BTreeMap<String, (u32, String)>, k: String, eg: &str) {
    let e = m.entry(k).or_insert((0, String::new()));
    e.0 += 1;
    if e.1.is_empty() { e.1 = eg.chars().take(160).collect(); }
}

fn top(m: &BTreeMap<String, (u32, String)>, n: usize) -> Vec<(String, u32, String)> {
    let mut v: Vec<_> = m.iter().map(|(k, (c, e))| (k.clone(), *c, e.clone())).collect();
    v.sort_by(|a, b| b.1.cmp(&a.1).then(a.0.cmp(&b.0)));
    v.truncate(n);
    v
}

/// Analisa log penuh. `vendor_pids`: pid proses dari /vendor atau /odm.
fn analyse(log: &str, vendor_pids: &BTreeMap<String, String>) -> (Vec<String>, Vec<String>) {
    let mut avc: BTreeMap<String, (u32, String)> = BTreeMap::new();
    let mut seen_audit = std::collections::HashSet::new();
    let mut permissive = 0u32;
    let mut prop_set: BTreeMap<String, (u32, String)> = BTreeMap::new();
    let mut prop_find: BTreeMap<String, (u32, String)> = BTreeMap::new();
    let mut vintf: BTreeMap<String, (u32, String)> = BTreeMap::new();
    let mut linker: BTreeMap<String, (u32, String)> = BTreeMap::new();
    let mut init_svc: BTreeMap<String, (u32, String)> = BTreeMap::new();
    let mut native: BTreeMap<String, (u32, String)> = BTreeMap::new();
    let mut died: BTreeMap<String, (u32, String)> = BTreeMap::new();
    let mut procgrp: BTreeMap<String, (u32, String)> = BTreeMap::new();
    let mut vendor_err: BTreeMap<String, (u32, String)> = BTreeMap::new();
    let mut kernel: BTreeMap<String, (u32, String)> = BTreeMap::new();
    let mut bpf: BTreeMap<String, (u32, String)> = BTreeMap::new();
    let mut lmkd: BTreeMap<String, (u32, String)> = BTreeMap::new();
    let (mut uffd, mut boot_done) = (0u32, Vec::new());
    let has_kernel = log.lines().any(|l| l.starts_with("--------- beginning of kernel"));

    for l in log.lines() {
        if let Some(i) = l.find("avc:") {
            let tail = &l[i..];
            if tail.contains("denied") {
                // log kernel muncul dua kali (auditd + nama proses): satu nombor siri audit sahaja
                let serial = l.split("audit(").nth(1).and_then(|x| x.split(')').next()).unwrap_or("");
                if !serial.is_empty() && !seen_audit.insert(serial.to_string()) { continue; }
                let s = ctx_type(field(tail, "scontext="));
                if s == "shell" { continue; }   // probe tool sendiri
                let t = ctx_type(field(tail, "tcontext="));
                let cls = field(tail, "tclass=");
                let perm = tail.split('{').nth(1).and_then(|x| x.split('}').next()).unwrap_or("").trim();
                let what = [field(tail, "name="), field(tail, "property=")].into_iter().find(|x| !x.is_empty()).unwrap_or("");
                if field(tail, "permissive=") == "1" { permissive += 1; }
                bump(&mut avc, format!("{s} -> {t} {cls} {{{perm}}}{}", if what.is_empty() { String::new() } else { format!(" ({what})") }), "");
                continue;
            }
        }
        let Some((pid, lvl, tag, msg)) = parse(l) else { continue };
        if let Some(r) = msg.strip_prefix("Unable to set property \"") {
            let p = r.split('"').next().unwrap_or("");
            let why = msg.rsplit(": ").next().unwrap_or("");
            bump(&mut prop_set, format!("{p} ({})", why.split_whitespace().next().unwrap_or("")), msg);
        }
        // versi init (penimbal kernel): Unable to set property 'x' from uid:... SELinux permission check failed (source_context=...)
        if let Some(r) = msg.strip_prefix("Unable to set property '") {
            let p = r.split('\'').next().unwrap_or("");
            let src = ctx_type(msg.split("source_context=").nth(1).and_then(|x| x.split([',', ')']).next()).unwrap_or(""));
            bump(&mut prop_set, format!("{p} ({})", if src.is_empty() { "denied" } else { src }), msg);
        }
        if let Some(r) = msg.strip_prefix("Access denied finding property \"") {
            bump(&mut prop_find, r.trim_end_matches('"').to_string(), msg);
        }
        if msg.contains("VINTF") || msg.contains("getTransport: Cannot find entry") || msg.contains("Waited one second for") {
            // tanpa "Caller(pid=..)" supaya satu HAL = satu baris
            let m = msg.split(") ").skip(usize::from(msg.starts_with("Caller("))).collect::<Vec<_>>().join(") ");
            bump(&mut vintf, norm(&m), msg);
        }
        if msg.contains("CANNOT LINK") || msg.contains("dlopen failed") || msg.contains("cannot locate symbol") {
            bump(&mut linker, norm(msg), msg);
        }
        if tag == "init" {
            if let Some(r) = msg.strip_prefix("Service '") {
                let name = r.split('\'').next().unwrap_or("");
                if msg.contains("exited") || msg.contains("received signal") || msg.contains("killed") {
                    let ok = msg.contains("exited with status 0");
                    if !ok { bump(&mut init_svc, name.to_string(), msg); }
                }
            }
            if msg.contains("crashed") || msg.contains("exited 4 times") || msg.contains("Could not start") || msg.contains("cannot find") {
                bump(&mut init_svc, norm(msg), msg);
            }
        }
        if msg.starts_with("Fatal signal") {
            let who = msg.rsplit("pid ").next().and_then(|x| x.split('(').nth(1)).and_then(|x| x.split(')').next()).unwrap_or("?");
            let sig = msg.split('(').nth(1).and_then(|x| x.split(')').next()).unwrap_or("");
            bump(&mut native, format!("{who} {sig}"), msg);
        }
        if (tag.contains("servicemanager") || tag.contains("ServiceManager")) && msg.contains("died") {
            bump(&mut died, norm(msg), msg);
        }
        if tag == "libprocessgroup" && (lvl == "W" || lvl == "E") { bump(&mut procgrp, norm(msg), msg); }
        if msg.contains("uffd") || msg.contains("userfaultfd") { uffd += 1; }
        let tl = tag.to_ascii_lowercase();
        if (tl.contains("bpf") || tl == "netd") && (lvl == "E" || lvl == "W") { bump(&mut bpf, format!("{tag}: {}", norm(msg)), msg); }
        if tag == "lmkd" { bump(&mut lmkd, norm(msg), msg); }
        if (tag == "kernel" || tag.starts_with('['))
            && (msg.contains("Call trace") || msg.contains("WARNING:") || msg.contains("BUG:") || msg.contains("watchdog")
                || msg.contains("Unable to handle") || msg.contains("Kernel panic") || lvl == "E") {
            bump(&mut kernel, norm(msg), msg);
        }
        if lvl == "E" && vendor_pids.contains_key(pid) && !msg.contains("MALI DEBUG") {
            bump(&mut vendor_err, format!("{} / {tag}", vendor_pids[pid]), msg);
        }
        if tag == "boot_progress_enable_screen" || msg.starts_with("boot_progress_enable_screen") || l.contains(" boot_progress_enable_screen") {
            boot_done.push(l.split_whitespace().last().unwrap_or("").to_string());
        }
    }

    let mut issues = vec![];
    if log.lines().count() < 50 { issues.push("Log empty / could not be collected: the log analysis below is NOT valid".into()); }
    let mut out = vec![];
    let sect = |title: &str, m: &BTreeMap<String, (u32, String)>, n: usize, eg: bool, out: &mut Vec<String>| {
        if m.is_empty() { out.push(format!("{title}: none")); return; }
        out.push(format!("{title}: {} kinds", m.len()));
        for (k, c, e) in top(m, n) {
            out.push(format!("  {c:>5}x {k}"));
            if eg && !e.is_empty() && e != k { out.push(format!("         eg: {e}")); }
        }
    };
    sect("SELinux avc denied (except shell), domain -> target class {permission}", &avc, 30, false, &mut out);
    if permissive > 0 { out.push(format!("  ! {permissive} lines permissive=1 (permissive domain)")); }
    sect("Property: set failed", &prop_set, 15, false, &mut out);
    sect("Property: read access denied", &prop_find, 15, false, &mut out);
    sect("HAL/VINTF (missing from manifest / waiting for service)", &vintf, 15, true, &mut out);
    if vintf.keys().any(|k| k.contains("graphics.allocator.IAllocator")) {
        out.push("  (info) IAllocator AIDL missing: normal, the vendor uses HIDL gralloc".into());
    }
    sect("Linker (missing library/symbol)", &linker, 15, true, &mut out);
    // init & kernel menulis ke penimbal kernel: tanpanya "tiada" tidak bermakna apa-apa
    if has_kernel || !init_svc.is_empty() { sect("Init services died / failed", &init_svc, 20, true, &mut out); }
    else { out.push("Init services died / failed: NO SOURCE (kernel buffer not allowed on this build)".into()); }
    sect("Crash native (Fatal signal)", &native, 15, false, &mut out);
    sect("servicemanager: service died", &died, 10, true, &mut out);
    sect("libprocessgroup (task profile / cgroup)", &procgrp, 10, false, &mut out);
    sect("bpf / netd errors", &bpf, 10, true, &mut out);
    sect("lmkd", &lmkd, 8, false, &mut out);
    if has_kernel { sect("Kernel (warnings/errors in the kernel log)", &kernel, 15, false, &mut out); }
    else { out.push("Kernel (warnings/errors): NO SOURCE (kernel buffer not allowed, dmesg denied)".into()); }
    sect("Vendor process errors (E), process / tag", &vendor_err, 20, true, &mut out);
    out.push(format!("ART userfaultfd (uffd) messages: {uffd}"));
    if !boot_done.is_empty() { out.push(format!("boot_progress_enable_screen (ms since boot): {}", boot_done.join(", "))); }

    if !avc.is_empty() { issues.push(format!("SELinux: {} kinds of avc denial (not shell)", avc.len())); }
    if !prop_set.is_empty() { issues.push(format!("Property: {} properties failed to set", prop_set.len())); }
    // AIDL IAllocator tiada = normal pada vendor gralloc HIDL (rangka kerja jatuh balik ke HIDL)
    let real_vintf = vintf.keys().filter(|k| !k.contains("graphics.allocator.IAllocator")).count();
    if real_vintf > 0 { issues.push(format!("HAL/VINTF: {real_vintf} missing manifest/service messages")); }
    if !linker.is_empty() { issues.push(format!("Linker: {} library/symbol errors", linker.len())); }
    let loops: Vec<_> = init_svc.iter().filter(|(_, (c, _))| *c >= 3).map(|(k, (c, _))| format!("{k} {c}x")).collect();
    if !loops.is_empty() { issues.push(format!("Init services repeatedly dying: {}", loops.join(", "))); }
    else if !init_svc.is_empty() { issues.push(format!("Init services: {} kinds died/failed", init_svc.len())); }
    if !native.is_empty() { issues.push(format!("Crash native: {}", native.keys().cloned().collect::<Vec<_>>().join(", "))); }
    if !died.is_empty() { issues.push(format!("Services/HAL died: {} messages", died.len())); }
    if !kernel.is_empty() { issues.push(format!("Kernel: {} kinds of warnings/errors", kernel.len())); }
    (issues, out)
}

/// Ciri kernel yang dilihat dari ruang pengguna. Pulang (baris, isu).
fn kernel_features(p: &mut Probe) -> (Vec<String>, Vec<String>) {
    let mut out = vec![];
    let mut issues = vec![];
    let mut feat = |p: &mut Probe, name: &str, cmd: &str, want: &dyn Fn(&str) -> bool, need: bool| {
        let (st, o) = p.keep(cmd);
        let verdict = match st {
            St::Ok if want(&o) => "present".to_string(),
            St::Ok => "MISSING".to_string(),
            s => format!("unreadable ({})", s.name()),
        };
        if need && st == St::Ok && !want(&o) { issues.push(format!("Kernel: {name} missing")); }
        if need && st == St::Tiada { issues.push(format!("Kernel: {name} missing (file missing)")); }
        out.push(format!("  {name:<34} {verdict}"));
    };
    feat(p, "PSI (/proc/pressure)", "ls /proc/pressure", &|o| o.contains("memory"), true);
    // fail uclamp bertanda NOT_ON_ROOT: hanya wujud dalam kumpulan anak (top-app dll), bukan di akar
    feat(p, "uclamp (cpu.uclamp.min in top-app)", "ls /dev/cpuctl/top-app", &|o| o.contains("uclamp.min"), true);
    feat(p, "cgroup v2 / cgroup.controllers", "cat /sys/fs/cgroup/cgroup.controllers", &|o| !o.is_empty(), false);
    feat(p, "bpf fs (/sys/fs/bpf)", "ls /sys/fs/bpf", &|o| !o.is_empty(), true);
    feat(p, "binderfs", "ls /dev/binderfs", &|o| o.contains("binder"), false);
    feat(p, "fuse", "cat /proc/filesystems", &|o| o.contains("fuse"), true);
    feat(p, "incremental-fs", "cat /proc/filesystems", &|o| o.contains("incremental-fs"), false);
    feat(p, "erofs", "cat /proc/filesystems", &|o| o.contains("erofs"), false);
    feat(p, "f2fs", "cat /proc/filesystems", &|o| o.contains("f2fs"), false);
    feat(p, "zram active (/proc/swaps)", "cat /proc/swaps", &|o| o.contains("zram"), false);
    feat(p, "zram algorithm", "cat /sys/block/zram0/comp_algorithm", &|o| o.contains('['), false);
    feat(p, "MGLRU (lru_gen)", "cat /sys/kernel/mm/lru_gen/enabled", &|o| !o.is_empty(), false);
    feat(p, "tracefs (perfetto)", "ls /sys/kernel/tracing", &|o| o.contains("trace"), false);
    // config.gz: maklumat sahaja (senarai dari ingatan boleh salah untuk 4.19)
    let (st, cfg) = p.keep("zcat /proc/config.gz | grep -E '^(# )?CONFIG_(PSI|UCLAMP_TASK|UCLAMP_TASK_GROUP|BPF_SYSCALL|CGROUP_BPF|USERFAULTFD|LRU_GEN|ZRAM|FUSE_FS|INCREMENTAL_FS|ANDROID_BINDERFS|SCHED_DEBUG|PREEMPT)[ =]'");
    out.push(format!("  /proc/config.gz: {}", if st == St::Ok { format!("{} lines (see compat-raw.txt)", cfg.lines().count()) } else { st.name().to_string() }));
    (out, issues)
}

/// HAL utama: dicari dalam `service list` (AIDL) dan `lshal` (HIDL).
fn hals(p: &mut Probe) -> (Vec<String>, Vec<String>) {
    let (_, aidl) = p.keep("service list");
    let (lst, hidl) = p.keep("lshal --neat -i");
    let mut out = vec![format!("  binder services: {} | lshal: {}", aidl.lines().count(), lst.name())];
    let mut issues = vec![];
    for (name, need) in [("power", true), ("vibrator", true), ("light", true), ("health", true), ("graphics.allocator", true),
        ("graphics.composer", true), ("graphics.mapper", false), ("thermal", true), ("usb", false), ("gnss", true),
        ("sensors", true), ("camera.provider", true), ("audio", true), ("bluetooth", true), ("wifi", true),
        ("biometrics.fingerprint", true), ("keymaster", false), ("security.keymint", false), ("gatekeeper", true),
        ("radio", true), ("drm", false), ("memtrack", false), ("boot", false)] {
        let key = format!("android.hardware.{name}");
        let a = aidl.lines().filter(|l| l.contains(&key)).count();
        let h = hidl.lines().filter(|l| l.contains(&key)).count();
        let v = match (a, h) { (0, 0) => "MISSING".to_string(), _ => format!("AIDL {a} | HIDL {h}") };
        // HAL malas (lazy) mungkin tidak berdaftar semasa rehat: maklumat sahaja
        if a == 0 && h == 0 && need && lst == St::Ok { out.push(format!("  (info) {name}: not registered right now")); }
        out.push(format!("  {name:<24} {v}"));
    }
    if !(hidl.contains("keymaster") || aidl.contains("keymint") || aidl.contains("keymaster")) && lst == St::Ok {
        issues.push("Security HAL (keymaster/keymint) not registered".into());
    }
    (out, issues)
}

/// Ujian asap baca sahaja. Pulang (baris, isu).
fn smoke(p: &mut Probe) -> (Vec<String>, Vec<String>) {
    let mut out = vec![];
    let mut issues = vec![];
    // sensor
    let (st, s) = p.keep("dumpsys sensorservice | grep -E 'type: android.sensor' | head -40");
    let types: Vec<&str> = s.lines().filter_map(|l| l.split("type: android.sensor.").nth(1))
        .map(|x| x.split('(').next().unwrap_or("")).collect();
    out.push(format!("  sensor: {} [{}] {}", types.len(), types.join(", "), if st != St::Ok { st.name() } else { "" }));
    for need in ["accelerometer", "proximity", "light"] {
        if st == St::Ok && !types.contains(&need) { issues.push(format!("Sensor missing: {need}")); }
    }
    // kamera
    let (st, c) = p.keep("dumpsys media.camera | grep -E 'Number of camera devices|Number of normal camera devices|Device [0-9]+ is|Camera ID'");
    let n = c.lines().find_map(|l| l.split("devices:").nth(1)).map(|x| x.trim().to_string()).unwrap_or_else(|| "?".into());
    out.push(format!("  camera: {n} devices {}", if st != St::Ok { st.name() } else { "" }));
    if st == St::Ok && (n == "0" || n == "?") { issues.push("Camera: no camera devices registered".into()); }
    // audio
    let (st, a) = p.keep("dumpsys media.audio_flinger | grep -E '^(Output|Input) thread|Hardware status|^  HAL'");
    let outs = a.lines().filter(|l| l.starts_with("Output thread")).count();
    out.push(format!("  audio: {outs} output thread {}", if st != St::Ok { st.name() } else { "" }));
    if st == St::Ok && outs == 0 { issues.push("Audio: no output thread (audio HAL?)".into()); }
    // Wi-Fi: keadaan sahaja, tiada SSID disimpan
    let w = p.run("cmd wifi status");
    let won = w.contains("Wifi is enabled");
    let wconn = w.contains("is connected to");
    out.push(format!("  wifi: {} | {} {}", if won { "on" } else { "off/unknown" },
        if wconn { "connected" } else { "not connected" }, match classify(&w) { St::Ok => "", s => s.name() }));
    if won {
        p.run("cmd wifi start-scan");
        sleep(Duration::from_secs(4));
        let n = p.run("cmd wifi list-scan-results | tail -n +2 | wc -l");
        out.push(format!("  wifi scan: {} networks found", n.trim()));
    }
    // Bluetooth
    let b = p.run("dumpsys bluetooth_manager | grep -m3 -iE '^ *(enabled|state|address):' | grep -iv address");
    out.push(format!("  bluetooth: {}", b.lines().map(|l| l.trim()).collect::<Vec<_>>().join(" | ")));
    // GNSS: hanya baris perkakasan (tiada koordinat)
    let g = p.run("dumpsys location | grep -iE 'hardware model|year of hardware|gnss hal|GnssHAL' | head -5");
    out.push(format!("  gnss: {}", if g.is_empty() { "-".into() } else { g.lines().map(|l| l.trim()).collect::<Vec<_>>().join(" | ") }));
    // radio: keadaan pendaftaran sahaja
    let r = p.run("dumpsys telephony.registry | grep -oE 'm(Voice|Data)RegState=[0-9]+\\([A-Z_]+\\)' | sort | uniq -c");
    let ril = p.run("getprop gsm.version.ril-impl");
    let sim = p.run("getprop gsm.sim.state");
    let base = p.run("getprop gsm.version.baseband");
    out.push(format!("  radio: SIM [{}] | modem {} | {} | ril {}", sim.trim(), if base.trim().is_empty() { "MISSING" } else { "present" },
        r.lines().map(|l| l.split_whitespace().collect::<Vec<_>>().join(" ")).collect::<Vec<_>>().join(", "), ril.trim()));
    let has_sim = sim.split(',').any(|x| { let x = x.trim(); !x.is_empty() && x != "ABSENT" && x != "NOT_READY" && x != "UNKNOWN" });
    if base.trim().is_empty() { issues.push("Radio: modem version (baseband) empty: modem not loaded?".into()); }
    else if has_sim && !r.contains("IN_SERVICE") { issues.push("Radio: SIM present but no service (IMS/modem/network?)".into()); }
    else if !has_sim { out.push("  (info) no SIM detected in either slot: mobile network test skipped".into()); }
    p.keep("getprop | grep -iE 'volte|vilte|wfc|ims' | head -30");
    // lain-lain: simpan mentah (tiada data peribadi)
    let (st, v) = p.keep("cmd vibrator_manager list");
    out.push(format!("  vibrator: {} {}", v.lines().count(), st.name()));
    let (st, f) = p.keep("dumpsys fingerprint | head -15");
    out.push(format!("  fingerprint: {}", if st == St::Ok { if f.contains("prints") || f.contains("sensor") || f.contains("Sensor") { "registered" } else { "?" } } else { st.name() }));
    let (_, d) = p.keep("dumpsys display | grep -m3 -E 'mSupportedModes|mActiveModeId|renderFrameRate'");
    out.push(format!("  display: {}", d.lines().next().unwrap_or("-").trim().chars().take(120).collect::<String>()));
    p.keep("dumpsys SurfaceFlinger | grep -m12 -E 'GLES|Composer|HWC|refresh-rate|vsync'");
    let (st, t) = p.keep("dumpsys thermalservice | head -25");
    let ready = t.lines().find(|l| l.contains("HAL Ready")).map(|l| l.trim().to_string()).unwrap_or_else(|| st.name().into());
    out.push(format!("  thermal: {ready}"));
    if t.contains("HAL Ready: false") { issues.push("Thermal: thermal HAL not ready".into()); }
    p.keep("dumpsys power | sed -n '/Wake Locks:/,/^$/p' | head -30");
    p.keep("dumpsys power | grep -m8 -iE 'mHalAutoSuspend|mHalInteractive|mWakefulness|mIsPowered'");
    p.keep("dumpsys suspend_control_internal | head -30");
    p.keep("dumpsys media.drm | head -20");
    p.keep("dumpsys gpu | head -20");
    (out, issues)
}

/// Kumpul & analisa. `fresh`: log sudah ditangkap sejak boot (fail LOG di phone).
/// Pulang baris ringkasan; fail kompat-*.txt disimpan dalam `dir`.
pub fn collect(dev: &Dev, dir: &Path, fresh: bool) -> Vec<String> {
    ui::info("Kernel/vendor compatibility: collecting the full log...");
    if !fresh {
        dev.shell(&format!("{BUFS}; logcat -b $B -d -v threadtime > {LOG} 2>/dev/null"));
    }
    let local = dir.join("compat-log.txt");
    let _ = dev.adb(&["pull", LOG, &local.to_string_lossy()]);
    dev.shell(&format!("rm -f {LOG}"));
    let log = fs::read(&local).map(|b| String::from_utf8_lossy(&b).into_owned()).unwrap_or_default();

    let mut p = Probe { dev, raw: String::new() };
    ui::info("Compatibility: build info, kernel, HAL, smoke tests (read only)...");
    let mut lines = vec![];
    let mut issues = vec![];
    let prop = |k: &str| dev.prop(k);
    let (_, uname) = p.keep("uname -a");
    let (_, se) = p.keep("getenforce");
    lines.push(format!("Kernel: {}", uname.lines().next().unwrap_or("")));
    lines.push(format!("SELinux: {} | verifiedboot {} | treble {}", se.trim(), prop("ro.boot.verifiedbootstate"), prop("ro.treble.enabled")));
    lines.push(format!("Vendor: SDK {} (Android {}) | board api {} / first {} | first_api product {} | VNDK {}",
        prop("ro.vendor.build.version.sdk"), prop("ro.vendor.build.version.release"), prop("ro.board.api_level"),
        prop("ro.board.first_api_level"), prop("ro.product.first_api_level"), prop("ro.vndk.version")));
    lines.push(format!("Init boot time (ns): first_stage {} | selinux {} | init {}",
        prop("ro.boottime.init.first_stage"), prop("ro.boottime.init.selinux"), prop("ro.boottime.init")));
    lines.push(format!("ART uffd GC: {} | EGL {} | Vulkan {}", prop("ro.dalvik.vm.enable_uffd_gc"),
        prop("ro.hardware.egl"), prop("ro.hardware.vulkan")));
    p.keep("getprop | grep -E '^\\[(ro\\.(vendor|odm|board|product\\.first|vndk|boottime|lmk|treble|kernel|hardware)|persist\\.(vendor\\.)?(sys\\.)?lmk|init\\.svc\\.)'");
    p.keep("logcat -b events -d | grep -E 'boot_progress|sf_stop_bootanim|wm_boot_animation_done'");
    // libprocessgroup "Failed to find SCHED_QOS_* task profile": profil itu ada di mana (jika ada)?
    let (st, tp) = p.keep("for f in /system/etc/task_profiles.json /system/etc/task_profiles/*.json /vendor/etc/task_profiles.json; do [ -e $f ] && echo \"$f $(grep -c SCHED_QOS $f) $(grep -c '\"Name\"' $f)\"; done");
    lines.push(format!("task_profiles (file, SCHED_QOS lines, name count): {}", if st == St::Ok {
        tp.lines().collect::<Vec<_>>().join(" | ") } else { st.name().into() }));

    lines.push(String::new());
    lines.push("Kernel features (seen from user space):".into());
    let (o, i) = kernel_features(&mut p);
    lines.extend(o);
    issues.extend(i);
    lines.push(String::new());
    lines.push("Registered HALs:".into());
    let (o, i) = hals(&mut p);
    lines.extend(o);
    issues.extend(i);
    // servis init tidak berjalan
    let svc = p.run("getprop | grep -E '^\\[init\\.svc\\.' | grep -vE '\\[(running|stopped)\\]'");
    let bad: Vec<String> = svc.lines().filter(|l| !l.trim().is_empty())
        .map(|l| l.replace("[init.svc.", "").replace("]: [", "=").replace(']', "")).collect();
    lines.push(format!("Init services not running/stopped: {}", if bad.is_empty() { "none".into() } else { bad.join(", ") }));
    if bad.iter().any(|b| b.contains("restarting")) { issues.push(format!("Init services restarting: {}", bad.join(", "))); }
    lines.push(String::new());
    lines.push("Smoke tests (read only):".into());
    let (o, i) = smoke(&mut p);
    lines.extend(o);
    issues.extend(i);
    // dropbox: kiraan ikut tag + ringkasan tombstone
    let (st, db) = p.keep("dumpsys dropbox | grep -oE ' (SYSTEM_[A-Z_]+|system_[a-z_]+|data_app_[a-z_]+|system_server_[a-z_]+|SYSTEM_TOMBSTONE[A-Z_]*) ' | sort | uniq -c | sort -rn");
    lines.push(String::new());
    lines.push(format!("Dropbox (crash/ANR/tombstone since cleared): {}", if st == St::Ok {
        db.lines().map(|l| l.split_whitespace().collect::<Vec<_>>().join(" ")).collect::<Vec<_>>().join(", ") } else { st.name().into() }));
    let (_, tb) = p.keep("dumpsys dropbox --print SYSTEM_TOMBSTONE | grep -E '^(Cmdline|pid:|signal|Abort message)|^>>> ' | head -80");
    // SIGTERM dari init (pid 1) = servis dihentikan dengan sengaja, bukan crash
    let mut crashes: BTreeMap<String, u32> = BTreeMap::new();
    let mut cmd = String::new();
    for l in tb.lines() {
        if let Some(c) = l.strip_prefix("Cmdline: ") { cmd = c.trim().to_string(); }
        if l.starts_with("signal ") {
            let term = l.starts_with("signal 15 ");   // SIGTERM: dihentikan, bukan crash
            if !term { *crashes.entry(cmd.clone()).or_insert(0) += 1; }
        }
    }
    let tomb = tb.lines().filter(|l| l.starts_with("signal ")).count();
    if !crashes.is_empty() {
        issues.push(format!("Native crash (tombstone): {}", crashes.iter().map(|(k, c)| format!("{k} {c}x")).collect::<Vec<_>>().join(", ")));
    } else if tomb > 0 {
        lines.push(format!("  (info) {tomb} tombstones are only SIGTERM from init (service stopped, not a crash)"));
    }

    // crash/ANR Java dalam dropbox: siapa (proses), bila, dan punca (baris pertama pengecualian / subjek ANR)
    let mut who: Vec<String> = vec![];
    for tag in ["system_server_crash", "system_server_anr", "system_app_crash", "system_app_anr", "data_app_crash", "data_app_anr"] {
        if !db.contains(tag) { continue; }
        let (_, t) = p.keep(&format!("dumpsys dropbox --print {tag} | grep -E '^20[0-9-]+ [0-9:]+ {tag}|^Process: |^Subject: |^[a-zA-Z0-9_.$]+(Exception|Error)' | head -60"));
        let (mut when, mut proc_, mut why) = (String::new(), String::new(), String::new());
        let flush = |w: &mut String, pr: &mut String, wy: &mut String, out: &mut Vec<String>| {
            if !w.is_empty() { out.push(format!("{tag} {w} {} {}", pr, wy)); }
            w.clear(); pr.clear(); wy.clear();
        };
        for l in t.lines() {
            let l = l.trim();
            if l.starts_with("20") && l.contains(tag) {
                flush(&mut when, &mut proc_, &mut why, &mut who);
                when = l.split_whitespace().take(2).collect::<Vec<_>>().join(" ");
            } else if let Some(x) = l.strip_prefix("Process: ") { proc_ = x.to_string(); }
            else if let Some(x) = l.strip_prefix("Subject: ") { if why.is_empty() { why = x.chars().take(120).collect(); } }
            else if why.is_empty() { why = l.chars().take(120).collect(); }
        }
        flush(&mut when, &mut proc_, &mut why, &mut who);
    }
    if !who.is_empty() {
        lines.push("  Java crash/ANR entries (time, process, cause):".into());
        for w in who.iter().take(12) { lines.push(format!("    {w}")); }
        let ours: Vec<&String> = who.iter().filter(|w| w.contains("cusrom") || w.contains(" system_server")).collect();
        if !ours.is_empty() { issues.push(format!("Crash/ANR in CusRom app or system_server: {} entries (see Dropbox)", ours.len())); }
    }

    // power HAL (ADPF sesi, task profile): mentah sahaja, untuk diagnosis
    let _ = p.keep("dumpsys android.hardware.power.IPower/default 2>&1 | head -80");

    // pid vendor dari ps
    let ps = p.run("ps -A -o PID,ARGS");
    let vendor: BTreeMap<String, String> = ps.lines().skip(1).filter_map(|l| {
        let mut it = l.split_whitespace();
        let pid = it.next()?.to_string();
        let a = it.next()?;
        (a.starts_with("/vendor/") || a.starts_with("/odm/") || a.starts_with("vendor."))
            .then(|| (pid, a.rsplit('/').next().unwrap_or(a).to_string()))
    }).collect();
    lines.push(String::new());
    lines.push(format!("Log analysed: {} lines{} | vendor processes alive: {}", log.lines().count(),
        if fresh { " (since boot)" } else { "" }, vendor.len()));
    let (i, o) = analyse(&log, &vendor);
    issues.extend(i);
    lines.extend(o);

    let mut rep = vec![format!("=== ROM / KERNEL / VENDOR COMPATIBILITY ({} issues) ===", issues.len())];
    if issues.is_empty() { rep.push("No issues detected from the readable sources.".into()); }
    for i in &issues { rep.push(format!("! {i}")); }
    rep.push(String::new());
    rep.extend(lines);
    let _ = fs::write(dir.join("compat-raw.txt"), &p.raw);
    let _ = fs::write(dir.join("compat-summary.txt"), rep.join("\n"));
    rep
}

/// Menu: ujian keserasian sahaja, pilihan mula semula phone dahulu untuk tangkap log boot.
pub fn run(dev: &Dev) -> Result<(), String> {
    ui::header("ROM / KERNEL / VENDOR COMPATIBILITY TEST (no root, read only)");
    if dev.mode() != Mode::Android {
        dev.wait_patient(&[Mode::Android], 120, "Power on the phone, USB debugging ON, connect the cable...")
            .ok_or("The phone must be on with USB debugging ON.")?;
    }
    println!("\n   The most important errors happen during boot. Recommended: restart the phone first");
    println!("   so the tool records the log from early boot (~2-3 minutes). No settings are changed.\n");
    let reboot = ui::yes("Restart the phone first to record the boot log?", true);
    let stamp = crate::now_stamp();
    let dir: PathBuf = dev.env.dir("logs").join(format!("compat-{stamp}"));
    fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    if reboot {
        ui::info("Restarting the phone...");
        let _ = dev.adb(&["reboot"]);
        // tunggu phone benar-benar hilang dahulu, jika tidak boot_completed lama dibaca
        let t0 = Instant::now();
        while dev.mode() == Mode::Android && t0.elapsed() < Duration::from_secs(60) { sleep(Duration::from_secs(1)); }
        dev.wait_patient(&[Mode::Android], 240, "Waiting for the phone to come back...")
            .ok_or("The phone did not come back within 4 minutes.")?;
        // rakam serta-merta: penimbal log masih mengandungi awal boot
        let up: f64 = dev.shell("cat /proc/uptime").split_whitespace().next().and_then(|v| v.parse().ok()).unwrap_or(0.0);
        if up > 300.0 { return Err(format!("The phone did not restart (uptime {up:.0} s). Try again.")); }
        dev.shell(&format!("rm -f {LOG}; {BUFS}; nohup setsid logcat -b $B -v threadtime > {LOG} 2>/dev/null < /dev/null &"));
        let t0 = Instant::now();
        while dev.prop("sys.boot_completed") != "1" && t0.elapsed() < Duration::from_secs(240) { sleep(Duration::from_secs(3)); }
        ui::ok(&format!("Boot finished ~{} s after adb came back.", t0.elapsed().as_secs()));
        ui::pause("Unlock the phone (PIN/fingerprint)");
        ui::info("Waiting 30 s so post-unlock services can start...");
        sleep(Duration::from_secs(30));
        dev.shell("pkill -x logcat");
    }
    let rep = collect(dev, &dir, reboot);
    println!();
    for l in &rep { println!("   {l}"); }
    let z = crate::autotest::zip_dir(&dir);
    println!();
    ui::ok(&format!("DONE. Summary: {}", dir.join("compat-summary.txt").display()));
    match z {
        Ok(p) => ui::ok(&format!("All logs in one file: {}", p.display())),
        Err(e) => ui::warn(&format!("Zip failed ({e}); send the folder above.")),
    }
    ui::info("Send that ZIP file to Claude.");
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    // baris sebenar dari log ujian ROM -38/-39
    const REAL: &str = "\
--------- beginning of kernel
12-09 12:26:45.592 11626 11626 I auditd  : type=1400 audit(0.0:875): avc:  denied  { search } for  comm=\"cat\" name=\"thermal\" dev=\"sysfs\" ino=17575 scontext=u:r:shell:s0 tcontext=u:object_r:sysfs_therm:s0 tclass=dir permissive=0
12-09 14:13:37.080  1056  1794 W libc    : Unable to set property \"vendor.camera.operationmode\" to \"0\": PROP_ERROR_PERMISSION_DENIED (0x18)
12-09 14:13:37.915 11755 11755 I auditd  : type=1400 audit(0.0:25828): avc:  denied  { getattr } for  comm=\"cam-gl\" name=\"/\" dev=\"dmabuf\" ino=1 scontext=u:r:untrusted_app_34:s0:c202,c256,c512,c768 tcontext=u:object_r:unlabeled:s0 tclass=filesystem permissive=0
12-09 14:13:37.915 11755 11755 W cam-gl  : type=1400 audit(0.0:25828): avc:  denied  { getattr } for  name=\"/\" dev=\"dmabuf\" ino=1 scontext=u:r:untrusted_app_34:s0:c202,c256,c512,c768 tcontext=u:object_r:unlabeled:s0 tclass=filesystem permissive=0
12-09 14:12:54.218   500   500 I auditd  : avc:  denied  { find } for pid=10837 uid=90000 name=content_capture scontext=u:r:isolated_app:s0:c512,c768 tcontext=u:object_r:content_capture_service:s0 tclass=service_manager permissive=0
12-09 14:12:43.131 10497 10497 W libc    : Access denied finding property \"qemu.sf.lcd_density\"
12-09 14:11:27.088   594   594 W libprocessgroup: Failed to find SCHED_QOS_SENSITIVE_EXTREME task profile
12-09 14:12:42.698 10497 10497 I app_process: MMAP_TRYLOCK is not supported in uffd addr:0x7d21ca6000 page-size:4096
12-09 14:20:00.000     1     1 I init    : Service 'vendor.foo-hal' (pid 812) received signal 6
12-09 14:20:05.000     1     1 I init    : Service 'vendor.foo-hal' (pid 900) received signal 6
12-09 14:20:09.000     1     1 I init    : Service 'vendor.foo-hal' (pid 950) received signal 6
12-09 14:20:10.000     1     1 I init    : Service 'bootanim' (pid 700) exited with status 0
12-09 14:20:11.000   812   812 F libc    : Fatal signal 6 (SIGABRT), code -1 (SI_QUEUE) in tid 812 (foo-hal), pid 812 (foo-hal)
12-09 14:20:12.000   777   777 E mtkcam  : open failed
";

    #[test]
    fn real_lines() {
        let mut v = BTreeMap::new();
        v.insert("777".to_string(), "camerahalserver".to_string());
        let (issues, out) = analyse(REAL, &v);
        let o = out.join("\n");
        assert!(o.contains("1x untrusted_app_34 -> unlabeled filesystem {getattr} (/)"), "{o}");
        assert!(o.contains("isolated_app -> content_capture_service service_manager {find} (content_capture)"), "{o}");
        assert!(!o.contains("sysfs_therm"), "shell must be ignored: {o}");
        assert!(o.contains("vendor.camera.operationmode (PROP_ERROR_PERMISSION_DENIED)"), "{o}");
        assert!(o.contains("qemu.sf.lcd_density"), "{o}");
        assert!(o.contains("SCHED_QOS_SENSITIVE_EXTREME"), "{o}");
        assert!(o.contains("ART userfaultfd (uffd) messages: 1"), "{o}");
        assert!(o.contains("3x vendor.foo-hal"), "{o}");
        assert!(!o.contains("bootanim"), "{o}");
        assert!(o.contains("foo-hal SIGABRT"), "{o}");
        assert!(o.contains("camerahalserver / mtkcam"), "{o}");
        assert!(issues.iter().any(|i| i.contains("repeatedly dying: vendor.foo-hal 3x")), "{issues:?}");
    }

    #[test]
    fn classify_outcomes() {
        assert_eq!(classify("ls: /proc/pressure: Permission denied"), St::Ditolak);
        assert_eq!(classify("cat: /sys/x: No such file or directory"), St::Tiada);
        assert_eq!(classify(""), St::Tiada);
        assert_eq!(classify("cpu\nio\nmemory"), St::Ok);
        assert_eq!(norm("pid 1234 x 56"), "pid # x #");
        assert_eq!(ctx_type("u:r:untrusted_app_34:s0:c202,c256"), "untrusted_app_34");
    }
}

#[cfg(test)]
mod real_file {
    /// KOMPAT_LOG=<logcat.txt> cargo test real_file -- --ignored --nocapture
    #[test]
    #[ignore]
    fn real_file() {
        let p = std::env::var("KOMPAT_LOG").expect("KOMPAT_LOG");
        let log = String::from_utf8_lossy(&std::fs::read(p).unwrap()).into_owned();
        let (i, o) = super::analyse(&log, &Default::default());
        println!("{}\n{}", i.join("\n"), o.join("\n"));
    }
}
