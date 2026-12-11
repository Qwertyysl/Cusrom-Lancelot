//! Folder kerja tool, muat turun, dan penyediaan adb/fastboot/mtkclient secara automatik.

use crate::{cmd, ui};
use sha2::{Digest, Sha256};
use std::fs;
use std::io::{Read, Write};
use std::path::{Path, PathBuf};

pub const IS_WIN: bool = cfg!(windows);
const EXE: &str = if cfg!(windows) { ".exe" } else { "" };

pub struct Env {
    pub home: PathBuf,
    pub adb: PathBuf,
    pub fastboot: PathBuf,
}

impl Env {
    pub fn dir(&self, name: &str) -> PathBuf {
        let d = self.home.join(name);
        let _ = fs::create_dir_all(&d);
        d
    }
}

/// Folder rumah = folder di mana lancelot-tool.exe berada (atau LANCELOT_HOME).
pub fn home() -> PathBuf {
    if let Ok(h) = std::env::var("LANCELOT_HOME") {
        return PathBuf::from(h);
    }
    std::env::current_exe().ok()
        .and_then(|p| p.parent().map(|p| p.to_path_buf()))
        .unwrap_or_else(|| PathBuf::from("."))
}

pub fn setup() -> Env {
    let home = home();
    let _ = fs::create_dir_all(home.join("logs"));
    let stamp = crate::now_stamp();
    ui::init_log(&home.join("logs").join(format!("lancelot-{}.log", &stamp[..8])));
    ui::log(&format!("----- new session {stamp} -----"));
    let (adb, fastboot) = platform_tools(&home);
    Env { home, adb, fastboot }
}

fn which(name: &str) -> Option<PathBuf> {
    let path = std::env::var_os("PATH")?;
    std::env::split_paths(&path)
        .map(|d| d.join(format!("{name}{EXE}")))
        .find(|p| p.is_file())
}

// ------------------------------------------------------------------ muat turun

/// Klien HTTP: sijil akar dari OS (sama seperti native-certs dahulu: rangkaian/antivirus yang
/// memasang sijil sendiri pada Windows tetap berfungsi; jika tiada, guna senarai Mozilla).
/// `timeout`: had masa keseluruhan.
pub fn http(timeout: Option<std::time::Duration>) -> ureq::Agent { agent(timeout, false) }

/// `raw`: tiada lencongan automatik dan status 4xx/5xx dipulangkan sebagai respons (muat turun
/// cebisan mengendalikannya sendiri).
fn agent(timeout: Option<std::time::Duration>, raw: bool) -> ureq::Agent {
    use std::sync::{Arc, OnceLock};
    use ureq::tls::{Certificate, RootCerts, TlsConfig, TlsProvider};
    static ROOTS: OnceLock<RootCerts> = OnceLock::new();
    let roots = ROOTS.get_or_init(|| {
        let certs: Vec<Certificate<'static>> = rustls_native_certs::load_native_certs().certs.iter()
            .map(|c| Certificate::from_der(c.as_ref()).to_owned()).collect();
        if certs.is_empty() { RootCerts::WebPki } else { RootCerts::Specific(Arc::new(certs)) }
    }).clone();
    ureq::Agent::config_builder()
        .tls_config(TlsConfig::builder().provider(TlsProvider::Rustls)
            .unversioned_rustls_crypto_provider(Arc::new(ring_provider()))
            .root_certs(roots).build())
        .user_agent("lancelot-tool")
        .timeout_global(timeout)
        .max_redirects(if raw { 0 } else { 10 })
        .http_status_as_error(!raw)
        .build()
        .new_agent()
}

/// ring: Rust + asm tanpa CMake/NASM (aws-lc perlukan itu untuk Windows). Ditanda "deprecated"
/// hanya kerana tiada pertukaran kunci pasca-kuantum; TLS 1.3/1.2 biasa tetap selamat.
#[allow(deprecated)]
fn ring_provider() -> rustls::crypto::CryptoProvider { rustls::crypto::ring::default_provider() }

/// GET JSON (had saiz lalai ureq 10 MB memadai untuk API GitHub).
pub fn get_json(url: &str, timeout: Option<std::time::Duration>) -> Result<serde_json::Value, String> {
    http(timeout).get(url).header("Accept", "application/vnd.github+json").call()
        .map_err(|e| e.to_string())?
        .into_body().read_json().map_err(|e| e.to_string())
}

/// Muat turun ke `dest`. Fail besar dari pelayan yang menyokong Range dimuat turun dalam cebisan
/// (lihat `chunked`); selainnya satu aliran.
pub fn download(url: &str, dest: &Path, label: &str) -> Result<(), String> {
    ui::log(&format!("GET {url}"));
    match crate::dl::probe(url) {
        Ok(Some((signed, total))) if total >= 2 * crate::dl::CHUNK => {
            return crate::dl::chunked(url, signed, total, dest, label);
        }
        Ok(_) => {}
        Err(e) => ui::log(&format!("range probe failed, using one connection: {e}")),
    }
    single(url, dest, label)
}

pub(crate) fn raw_agent() -> ureq::Agent {
    agent(Some(std::time::Duration::from_secs(60)), true)
}

/// Satu cebisan (4 MB): ejen baharu = sambungan TCP baharu. Had 2 minit; cebisan yang terhenti
/// dicuba semula dari bait terakhir yang ditulis.
pub(crate) fn raw_agent_chunk() -> ureq::Agent {
    agent(Some(std::time::Duration::from_secs(120)), true)
}

fn single(url: &str, dest: &Path, label: &str) -> Result<(), String> {
    let resp = http(None).get(url)
        .call()
        .map_err(|e| format!("download failed ({url}): {e}"))?;
    let total: u64 = resp.headers().get("Content-Length").and_then(|v| v.to_str().ok())
        .and_then(|v| v.parse().ok()).unwrap_or(0);
    let tmp = dest.with_extension("part");
    let mut out = fs::File::create(&tmp).map_err(|e| e.to_string())?;
    // tanpa had saiz: had lalai ureq 3 ialah 10 MB, ROM ~1 GB
    let mut rd = resp.into_body().into_with_config().limit(u64::MAX).reader();
    let mut buf = vec![0u8; 1 << 16];
    let mut done = 0u64;
    let mut last = 0u64;
    loop {
        let n = rd.read(&mut buf).map_err(|e| format!("connection lost: {e}"))?;
        if n == 0 { break; }
        out.write_all(&buf[..n]).map_err(|e| e.to_string())?;
        done += n as u64;
        if done - last > (1 << 20) || done == total {
            ui::progress(label, done, total.max(done));
            last = done;
        }
    }
    ui::progress(label, done, done);
    drop(out);
    fs::rename(&tmp, dest).map_err(|e| e.to_string())
}

pub fn sha256_file(p: &Path) -> std::io::Result<String> {
    let mut f = fs::File::open(p)?;
    let mut h = Sha256::new();
    let mut buf = vec![0u8; 1 << 20];
    loop {
        let n = f.read(&mut buf)?;
        if n == 0 { break; }
        h.update(&buf[..n]);
    }
    Ok(h.finalize().iter().map(|b| format!("{b:02x}")).collect())
}

fn unzip(zipf: &Path, dest: &Path) -> Result<(), String> {
    let f = fs::File::open(zipf).map_err(|e| e.to_string())?;
    let mut z = zip::ZipArchive::new(f).map_err(|e| e.to_string())?;
    z.extract(dest).map_err(|e| e.to_string())
}

// ------------------------------------------------------------------ adb / fastboot

fn platform_tools(home: &Path) -> (PathBuf, PathBuf) {
    let local = home.join("bin").join("platform-tools");
    let (adb, fb) = (local.join(format!("adb{EXE}")), local.join(format!("fastboot{EXE}")));
    if adb.is_file() && fb.is_file() {
        return (adb, fb);
    }
    if let (Some(a), Some(f)) = (which("adb"), which("fastboot")) {
        return (a, f);
    }
    let os = if cfg!(windows) { "windows" } else if cfg!(target_os = "macos") { "darwin" } else { "linux" };
    ui::info("First run: downloading official adb & fastboot from Google...");
    let _ = fs::create_dir_all(home.join("bin"));
    let z = home.join("bin").join("platform-tools.zip");
    let url = format!("https://dl.google.com/android/repository/platform-tools-latest-{os}.zip");
    if let Err(e) = download(&url, &z, "platform-tools").and_then(|_| unzip(&z, &home.join("bin"))) {
        ui::err(&e);
        ui::err("Check your internet connection, then open this tool again.");
        crate::exit_wait(1);
    }
    let _ = fs::remove_file(&z);
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        for p in [&adb, &fb] {
            let _ = fs::set_permissions(p, fs::Permissions::from_mode(0o755));
        }
    }
    ui::ok("adb & fastboot ready.");
    (adb, fb)
}

// ------------------------------------------------------------------ mtkclient (Python)

// Dipin pada commit tertentu (bukan cawangan 'main' yang boleh berubah bila-bila masa).
// Kemas kini: git ls-remote https://github.com/bkerler/mtkclient refs/heads/main
const MTK_ZIP: &str = "https://github.com/bkerler/mtkclient/archive/f591dcffa90684ea6e6973c373dd06a8a0a5c640.zip";
const MTK_DEPS: [&str; 5] = ["pyusb", "pycryptodome", "pycryptodomex", "colorama", "pyserial"];
const PY_EMBED: &str = "https://www.python.org/ftp/python/3.12.8/python-3.12.8-embed-amd64.zip";
/// SHA256 rasmi python-3.12.8-embed-amd64.zip (python.org). Jika Some, muat turun disahkan.
/// TODO: isi nilai ini — python.org disekat semasa kemas kini 1.4.0, jadi hash belum dapat
/// disahkan dari sumber rasmi (JANGAN isi dari ingatan; ambil dari halaman release python.org).
const PY_EMBED_SHA256: Option<&str> = None;
// get-pip.py tiada versi tetap (fail berubah setiap keluaran pip) -> HTTPS sahaja, tiada SHA256.
const GET_PIP: &str = "https://bootstrap.pypa.io/get-pip.py";

/// Pulangkan (python, args awalan) untuk jalankan mtkclient. Pasang jika perlu.
pub fn mtkclient(env: &Env) -> Result<(PathBuf, Vec<String>), String> {
    let prefix = vec!["-m".to_string(), "mtkclient.mtk".to_string()];
    let embedded = env.home.join("py").join("python.exe");
    let mut candidates: Vec<(PathBuf, Vec<String>)> = vec![];
    if embedded.is_file() { candidates.push((embedded.clone(), vec![])); }
    if IS_WIN {
        if let Some(p) = which("py") { candidates.push((p, vec!["-3".into()])); }
        if let Some(p) = which("python") { candidates.push((p, vec![])); }
    } else if let Some(p) = which("python3") {
        candidates.push((p, vec![]));
    }

    // 1) Python yang sudah ada mtkclient
    for (py, pre) in &candidates {
        let mut a: Vec<&str> = pre.iter().map(|s| s.as_str()).collect();
        a.extend(["-c", "import mtkclient"]);
        if cmd::run(py, &a, 60).ok() {
            let mut args = pre.clone();
            args.extend(prefix.clone());
            return Ok((py.clone(), args));
        }
    }

    ui::warn("mtkclient (for backups without root, BROM mode) is not installed yet.");
    if !ui::yes("Install it automatically now? (~30MB)", true) {
        return Err("Cancelled.".into());
    }

    // 2) Tiada Python langsung di Windows -> pasang Python mudah alih dalam folder tool
    let (py, pre) = if let Some(c) = candidates.into_iter().find(|(p, _)| p != &embedded) {
        c
    } else if IS_WIN {
        install_embedded_python(env)?;
        (embedded, vec![])
    } else {
        return Err("python3 not found. Install it first: sudo apt install python3 python3-pip".into());
    };

    let mut base: Vec<&str> = pre.iter().map(|s| s.as_str()).collect();
    base.extend(["-m", "pip", "install", "--upgrade", "--disable-pip-version-check"]);
    let is_embedded = py.starts_with(&env.home);
    if !is_embedded { base.push("--user"); }                    // jangan sentuh Python sistem
    if !IS_WIN { base.push("--break-system-packages"); }        // Ubuntu 23.04+ (PEP 668)

    ui::info("Installing mtkclient requirements...");
    let mut a = base.clone();
    a.extend(MTK_DEPS);
    if !cmd::run_live(&py, &a).ok() { return Err("pip failed to install the requirements".into()); }
    let mut a = base.clone();
    a.extend(["--no-deps", MTK_ZIP]);
    if !cmd::run_live(&py, &a).ok() { return Err("pip failed to install mtkclient".into()); }
    if IS_WIN {
        ui::warn("Windows: BROM mode needs the UsbDk driver (one time only):");
        ui::warn("  https://github.com/daynix/UsbDk/releases  -> install the x64 .msi, then restart the PC.");
    } else {
        ui::warn("Linux: if USB says 'permission denied', run ./linux-usb-setup.sh once (then log out and in).");
    }
    let mut args = pre;
    args.extend(prefix);
    ui::ok("mtkclient ready.");
    Ok((py, args))
}

fn install_embedded_python(env: &Env) -> Result<(), String> {
    let dir = env.home.join("py");
    let _ = fs::create_dir_all(&dir);
    ui::info("Installing portable Python (inside the tool folder only, the system is not touched)...");
    let z = dir.join("python.zip");
    download(PY_EMBED, &z, "python")?;
    if let Some(want) = PY_EMBED_SHA256 {
        let got = sha256_file(&z).map_err(|e| e.to_string())?;
        if !got.eq_ignore_ascii_case(want) {
            let _ = fs::remove_file(&z);
            return Err("The downloaded Python is CORRUPT or modified (SHA256 mismatch). Try again.".into());
        }
    }
    unzip(&z, &dir)?;
    let _ = fs::remove_file(&z);
    // benarkan site-packages (perlu untuk pip)
    for e in fs::read_dir(&dir).map_err(|e| e.to_string())?.flatten() {
        let p = e.path();
        if p.extension().map(|x| x == "_pth").unwrap_or(false) {
            let s = fs::read_to_string(&p).unwrap_or_default().replace("#import site", "import site");
            let _ = fs::write(&p, s);
        }
    }
    let gp = dir.join("get-pip.py");
    download(GET_PIP, &gp, "pip")?;
    let py = dir.join("python.exe");
    if !cmd::run_live(&py, &[gp.to_str().unwrap(), "--no-warn-script-location"]).ok() {
        return Err("failed to install pip".into());
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    #[test]
    fn sha256_and_zip_roundtrip() {
        let d = std::env::temp_dir().join(format!("lt-test-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&d);
        std::fs::create_dir_all(d.join("in")).unwrap();
        std::fs::write(d.join("in/a.txt"), b"abc").unwrap();
        assert_eq!(super::sha256_file(&d.join("in/a.txt")).unwrap(),
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        let z = crate::autotest::zip_dir(&d.join("in")).unwrap();
        super::unzip(&z, &d.join("out")).unwrap();
        assert_eq!(std::fs::read(d.join("out/a.txt")).unwrap(), b"abc");
        let _ = std::fs::remove_dir_all(&d);
    }
}

#[cfg(test)]
mod net_tests {
    /// Rangkaian sebenar: cargo test net_smoke -- --ignored
    #[test]
    #[ignore]
    fn net_smoke() {
        let v = super::get_json("https://api.github.com/repos/Qwertyysl/Cusrom-Lancelot/releases/tags/rom-20261209-40", None).map(|r| serde_json::Value::Array(vec![r])).unwrap();
        assert!(v.as_array().map(|a| !a.is_empty()).unwrap_or(false));
        // fail > 10 MB: had saiz lalai ureq 3 mesti dibuang untuk muat turun
        let url = v.as_array().unwrap().iter().flat_map(|r| r["assets"].as_array().cloned().unwrap_or_default())
            .find(|a| a["size"].as_u64().unwrap_or(0) > 12 << 20).and_then(|a| a["browser_download_url"].as_str().map(String::from));
        let u = url.expect("tiada fail > 12 MB dalam release");
        {
            let resp = super::http(None).get(&u).call().unwrap();
            let mut rd = resp.into_body().into_with_config().limit(u64::MAX).reader();
            let mut buf = vec![0u8; 1 << 16];
            let mut n = 0u64;
            while n <= 11 << 20 { let k = std::io::Read::read(&mut rd, &mut buf).unwrap(); if k == 0 { break; } n += k as u64; }
            assert!(n > 10 << 20, "baca {n}");
        }
    }
}
