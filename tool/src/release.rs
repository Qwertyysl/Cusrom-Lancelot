//! Dapatkan CusROM dari GitHub Releases (atau folder tempatan), semak SHA256.

use crate::env::{self, Env};
use crate::ui;
use serde_json::Value;
use std::fs;
use std::path::{Path, PathBuf};

pub const REPO: &str = "Qwertyysl/Cusrom-Lancelot";

pub struct Release {
    pub tag: String,
    pub dir: PathBuf,
    pub manifest: Value,
}

impl Release {
    pub fn file(&self, name: &str) -> PathBuf { self.dir.join(name) }
    pub fn zip(&self) -> PathBuf { self.file(self.manifest["zip"].as_str().unwrap_or("")) }
    pub fn version(&self) -> String { self.manifest["version"].as_str().unwrap_or("?").to_string() }
    pub fn base(&self) -> String { self.manifest["base"]["file"].as_str().unwrap_or("?").to_string() }

    /// Semak SHA256 fail yang diperlukan (berbanding manifest.json).
    pub fn verify(&self, names: &[String]) -> Result<(), String> {
        check_device(&self.manifest)?;
        for n in names {
            let want = self.manifest["files"][n]["sha256"].as_str()
                .ok_or(format!("{n} tiada dalam manifest"))?;
            let p = self.file(n);
            ui::info(&format!("Semak checksum {n}..."));
            let got = env::sha256_file(&p).map_err(|e| format!("{n}: {e}"))?;
            if got != want {
                return Err(format!("{n} ROSAK (checksum tak sepadan). Padam folder {} dan muat turun semula.",
                    self.dir.display()));
            }
        }
        ui::ok("Semua fail sah (SHA256 sepadan).");
        Ok(())
    }

    pub fn summary(&self) {
        let m = &self.manifest;
        println!("  ROM     : {} {}", m["name"].as_str().unwrap_or("CusROM"), self.version());
        println!("  Android : {} | kernel: {}", m["android"], m["kernel"].as_str().unwrap_or("?"));
        println!("  Asas    : {}", self.base());
        println!("  GApps   : {}", m["gapps"].as_array().map(|a| a.iter()
            .filter_map(|x| x.as_str()).collect::<Vec<_>>().join(", ")).unwrap_or_default());
    }
}

/// Manifest untuk peranti lain -> tolak (medan "device" lama mungkin tiada: dibenarkan).
fn check_device(m: &Value) -> Result<(), String> {
    match &m["device"] {
        Value::Null => Ok(()),
        Value::String(d) if d == "lancelot" => Ok(()),
        d => Err(format!("Release ini untuk peranti {d}, BUKAN lancelot. Berhenti.")),
    }
}

/// Nama fail yang perlu untuk sesuatu operasi.
pub fn needs(rel_zip: bool) -> Vec<String> {
    let mut v: Vec<String> = ["recovery.img", "boot.img", "dtbo.img", "vbmeta.img", "boot-stock.img", "vbmeta-stock.img"]
        .iter().map(|s| s.to_string()).collect();
    if rel_zip { v.push("__zip__".into()); }
    v
}

fn get_json(url: &str) -> Result<Value, String> {
    ureq::get(url).set("User-Agent", "lancelot-tool").set("Accept", "application/vnd.github+json")
        .call().map_err(|e| format!("tak dapat hubungi GitHub: {e}"))?
        .into_json().map_err(|e| e.to_string())
}

/// Release CusROM terkini dari GitHub. Muat turun fail yang `need` sahaja (yang belum ada / rosak).
pub fn latest(env: &Env, need_zip: bool) -> Result<Release, String> {
    ui::info(&format!("Semak release terkini di github.com/{REPO} ..."));
    let rels = get_json(&format!("https://api.github.com/repos/{REPO}/releases?per_page=100"))?;
    // Senarai API GitHub TIDAK tersusun ikut masa (release tool bercampur) -> pilih tag ROM terbesar
    let rel = rels.as_array().and_then(|a| a.iter().filter(|r|
        r["tag_name"].as_str().unwrap_or("").starts_with("rom-") && !r["draft"].as_bool().unwrap_or(true))
        .max_by_key(|r| tag_key(r["tag_name"].as_str().unwrap_or(""))))
        .ok_or("Belum ada release CusROM. Jalankan workflow 'Build CusROM' di tab Actions GitHub dulu.")?;
    let tag = rel["tag_name"].as_str().unwrap().to_string();
    let dir = env.dir("downloads").join(&tag);
    fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    let assets = rel["assets"].as_array().cloned().unwrap_or_default();
    let url_of = |n: &str| assets.iter().find(|a| a["name"] == n)
        .and_then(|a| a["browser_download_url"].as_str()).map(|s| s.to_string());

    let mp = dir.join("manifest.json");
    env::download(&url_of("manifest.json").ok_or("manifest.json tiada dalam release")?, &mp, "manifest")?;
    let manifest: Value = serde_json::from_str(&fs::read_to_string(&mp).map_err(|e| e.to_string())?)
        .map_err(|e| e.to_string())?;
    let r = Release { tag, dir, manifest };
    check_device(&r.manifest)?;
    // fail wajib yang tiada dalam manifest -> berhenti SEBELUM muat turun besar
    if let Some(n) = resolve(&r, need_zip).into_iter().find(|n| r.manifest["files"][n.as_str()]["sha256"].as_str().is_none()) {
        return Err(format!("{n} tiada dalam manifest release {} — release tak lengkap.", r.tag));
    }
    for n in resolve(&r, need_zip) {
        let p = r.file(&n);
        let want = r.manifest["files"][&n]["sha256"].as_str().unwrap_or("");
        if p.is_file() && env::sha256_file(&p).map(|h| h == want).unwrap_or(false) {
            ui::ok(&format!("{n} sudah ada (sah)"));
            continue;
        }
        env::download(&url_of(&n).ok_or(format!("{n} tiada dalam release"))?, &p, &n)?;
    }
    r.verify(&resolve(&r, need_zip))?;
    Ok(r)
}

/// Release dari folder tempatan (contoh: disalin dari PC lain / pendrive).
pub fn local(dir: &Path, need_zip: bool) -> Result<Release, String> {
    let manifest: Value = serde_json::from_str(&fs::read_to_string(dir.join("manifest.json"))
        .map_err(|_| format!("manifest.json tiada dalam {}", dir.display()))?).map_err(|e| e.to_string())?;
    let tag = dir.file_name().map(|s| s.to_string_lossy().to_string()).unwrap_or_default();
    let r = Release { tag, dir: dir.to_path_buf(), manifest };
    r.verify(&resolve(&r, need_zip))?;
    Ok(r)
}

/// Release yang sudah dimuat turun sebelum ini (terbaru dahulu) — untuk kerja tanpa internet / rollback.
pub fn cached(env: &Env) -> Vec<Release> {
    let mut v: Vec<Release> = fs::read_dir(env.dir("downloads")).into_iter().flatten().flatten()
        .filter_map(|e| {
            let d = e.path();
            let m: Value = serde_json::from_str(&fs::read_to_string(d.join("manifest.json")).ok()?).ok()?;
            Some(Release { tag: e.file_name().to_string_lossy().to_string(), dir: d, manifest: m })
        }).collect();
    v.sort_by(|a, b| b.version().cmp(&a.version()).then(b.tag.cmp(&a.tag)));
    v
}

/// Senarai fail sebenar untuk `verify()`. Hanya imej `*-stock.img` boleh tiada dalam manifest
/// (release lama); fail lain kekal dalam senarai supaya `verify()` GAGAL jika manifest tak lengkap.
pub fn resolve(r: &Release, need_zip: bool) -> Vec<String> {
    needs(need_zip).into_iter().map(|n| if n == "__zip__" {
        r.manifest["zip"].as_str().unwrap_or("").to_string()
    } else { n })
    .filter(|n| !(n.ends_with("-stock.img") && r.manifest["files"][n.as_str()].is_null()))
    .collect()
}

/// Pilih sumber ROM secara interaktif.
pub fn choose(env: &Env, need_zip: bool) -> Result<Release, String> {
    let cache = cached(env);
    println!("\n  Sumber ROM:");
    println!("   1. Muat turun release terkini dari GitHub (disyorkan)");
    if let Some(c) = cache.first() { println!("   2. Guna yang sudah dimuat turun: {} ({})", c.tag, c.version()); }
    println!("   3. Folder tempatan (ada manifest.json)");
    match ui::ask("Pilih [1]:").as_str() {
        "2" if !cache.is_empty() => {
            let c = cache.into_iter().next().unwrap();
            c.verify(&resolve(&c, need_zip))?;
            Ok(c)
        }
        "3" => local(Path::new(ui::ask("Path folder:").trim_matches('"')), need_zip),
        _ => latest(env, need_zip),
    }
}

/// Kunci susunan tag "rom-YYYYMMDD-N" -> (tarikh, N).
pub fn tag_key(tag: &str) -> (u64, u64) {
    let mut it = tag.trim_start_matches("rom-").split('-').map(|x| x.parse::<u64>().unwrap_or(0));
    (it.next().unwrap_or(0), it.next().unwrap_or(0))
}

/// Bandingkan versi "1.2.3" (true jika `a` lebih baharu daripada `b`).
pub fn newer(a: &str, b: &str) -> bool {
    let p = |s: &str| s.trim_start_matches('v').split('.').map(|x| x.parse::<u32>().unwrap_or(0)).collect::<Vec<_>>();
    p(a) > p(b)
}

/// Semak jika ada versi tool yang lebih baharu (senyap jika tiada internet).
pub fn check_tool_update() {
    let cur = env!("CARGO_PKG_VERSION");
    let Ok(rels) = ureq::get(&format!("https://api.github.com/repos/{REPO}/releases?per_page=100"))
        .set("User-Agent", "lancelot-tool").timeout(std::time::Duration::from_secs(6)).call()
        .map_err(|_| ()).and_then(|r| r.into_json::<Value>().map_err(|_| ())) else { return };
    let best = rels.as_array().into_iter().flatten()
        .filter_map(|r| r["tag_name"].as_str()?.strip_prefix("tool-v").map(|s| s.to_string()))
        .fold(cur.to_string(), |acc, v| if newer(&v, &acc) { v } else { acc });
    if best != cur {
        ui::warn(&format!("Versi tool baharu tersedia: v{best} (anda guna v{cur})."));
        ui::info(&format!("Muat turun: https://github.com/{REPO}/releases/tag/tool-v{best}"));
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn rel(m: Value) -> Release { Release { tag: "t".into(), dir: PathBuf::from("/tiada"), manifest: m } }

    #[test]
    fn resolve_partial_manifest() {
        // release lama tanpa imej stok -> stok dilangkau, yang lain kekal
        let old = rel(serde_json::json!({"zip": "rom.zip", "files": {
            "recovery.img": {"sha256": "a"}, "boot.img": {"sha256": "b"},
            "dtbo.img": {"sha256": "c"}, "vbmeta.img": {"sha256": "d"}, "rom.zip": {"sha256": "e"}}}));
        assert_eq!(resolve(&old, true), vec!["recovery.img", "boot.img", "dtbo.img", "vbmeta.img", "rom.zip"]);
        // manifest separa (files kosong) -> semua fail wajib kekal dalam senarai & verify GAGAL
        let empty = rel(serde_json::json!({"zip": "rom.zip", "files": {}}));
        let r = resolve(&empty, true);
        assert!(r.contains(&"boot.img".to_string()) && r.contains(&"rom.zip".to_string()));
        assert!(!r.contains(&"boot-stock.img".to_string()));
        assert!(empty.verify(&r).is_err());
        assert!(empty.verify(&resolve(&empty, false)).unwrap_err().contains("tiada dalam manifest"));
    }

    #[test]
    fn manifest_device() {
        assert!(check_device(&serde_json::json!({"device": "lancelot"})).is_ok());
        assert!(check_device(&serde_json::json!({})).is_ok());
        assert!(check_device(&serde_json::json!({"device": "dandelion"})).is_err());
        assert!(rel(serde_json::json!({"device": "dandelion", "files": {}})).verify(&[]).is_err());
    }

    #[test]
    fn tags() {
        assert!(super::tag_key("rom-20261206-11") > super::tag_key("rom-20261206-9"));
        assert!(super::tag_key("rom-20261207-1") > super::tag_key("rom-20261206-11"));
    }

    #[test]
    fn version_compare() {
        assert!(super::newer("1.1.0", "1.0.0"));
        assert!(super::newer("1.10.0", "1.9.9"));
        assert!(!super::newer("1.0.0", "1.0.0"));
        assert!(!super::newer("0.9", "1.0.0"));
    }
}
