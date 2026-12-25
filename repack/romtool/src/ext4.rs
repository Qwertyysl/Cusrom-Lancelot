//! Ubah imej ext4 Android tanpa root melalui `debugfs` (e2fsprogs): tambah pokok fail dengan
//! pemilik root:root dan label SELinux, atau buang laluan. `e2fsck -fn` mengesahkan hasilnya.
use crate::Res;
use std::collections::HashSet;
use std::path::Path;
use std::process::{Command, Output};

struct Image<'a> {
    path: &'a str,
    /// Laluan yang dibuang dalam panggilan ini: dianggap tiada (semakan dibuat atas imej asal).
    removed: HashSet<String>,
    cmds: Vec<String>,
}

fn quote(p: &str) -> String {
    format!("\"{}\"", p.replace('"', "\\\""))
}

fn out(cmd: &mut Command) -> Res<Output> {
    cmd.output().map_err(|e| format!("{:?}: {e}", cmd.get_program()).into())
}

fn free_mb(img: &str) -> Res<u64> {
    let o = out(Command::new("dumpe2fs").args(["-h", img]))?;
    let text = String::from_utf8_lossy(&o.stdout);
    let field = |k: &str| -> Res<u64> {
        let l = text.lines().find_map(|l| l.strip_prefix(k)).ok_or(format!("dumpe2fs: tiada {k}"))?;
        Ok(l.trim().parse()?)
    };
    Ok((field("Free blocks:")? * field("Block size:")?) >> 20)
}

impl Image<'_> {
    fn debugfs(&self, cmd: &str) -> Res<String> {
        let o = out(Command::new("debugfs").args(["-R", cmd, self.path]))?;
        Ok(String::from_utf8_lossy(&o.stdout).into_owned())
    }

    fn stat(&self, p: &str) -> Res<Option<String>> {
        let gone = Path::new(p).ancestors().any(|a| self.removed.contains(&*a.to_string_lossy()));
        if gone {
            return Ok(None);
        }
        Ok(Some(self.debugfs(&format!("stat {}", quote(p)))?).filter(|s| s.contains("Inode:")))
    }

    /// (nama, folder?) dari `ls -p`: /ino/mod/uid/gid/nama/saiz/.
    fn list(&self, p: &str) -> Res<Vec<(String, bool)>> {
        Ok(self
            .debugfs(&format!("ls -p {}", quote(p)))?
            .lines()
            .filter_map(|l| {
                let f: Vec<_> = l.trim().split('/').collect();
                // slot kosong (selepas fail dipadam) muncul dengan ino 0
                (f.len() >= 7 && f[1] != "0" && !["", ".", ".."].contains(&f[5]))
                    .then(|| (f[5].to_string(), f[2].starts_with("04")))
            })
            .collect())
    }

    fn remove_dir(&mut self, p: &str) -> Res {
        for (name, dir) in self.list(p)? {
            let child = format!("{p}/{name}");
            if dir {
                self.remove_dir(&child)?;
            } else {
                self.cmds.push(format!("rm {}", quote(&child)));
            }
        }
        self.cmds.push(format!("rmdir {}", quote(p)));
        Ok(())
    }

    fn remove(&mut self, p: &str) -> Res {
        let p = format!("/{}", p.trim_matches('/'));
        let Some(st) = self.stat(&p)? else {
            println!("[ext4] (tiada, langkau) {p}");
            return Ok(());
        };
        if st.contains("Type: directory") {
            self.remove_dir(&p)?;
        } else {
            self.cmds.push(format!("rm {}", quote(&p)));
        }
        println!("[ext4] buang {p}");
        self.removed.insert(p);
        Ok(())
    }

    /// Mod, pemilik root:root dan label untuk satu inod baharu.
    fn own(&mut self, q: &str, mode: &str, label: &str) {
        for (k, v) in [("mode", mode), ("uid", "0"), ("gid", "0")] {
            self.cmds.push(format!("sif {q} {k} {v}"));
        }
        self.cmds.push(format!("ea_set -f {label} {q} security.selinux"));
    }

    /// Salin isi `src` ke `dest` ("" = root imej), rekursif, nama tersusun.
    fn add(&mut self, src: &Path, dest: &str, label: &str) -> Res {
        let mut entries = std::fs::read_dir(src)?.collect::<Result<Vec<_>, _>>()?;
        entries.sort_by_key(|e| e.file_name());
        let (dirs, files): (Vec<_>, Vec<_>) = entries.into_iter().partition(|e| e.path().is_dir());
        let cd = format!("cd {}", quote(if dest.is_empty() { "/" } else { dest }));
        for f in files {
            let name = f.file_name().into_string().map_err(|n| format!("nama fail pelik: {n:?}"))?;
            let to = format!("{dest}/{name}");
            let q = quote(&to);
            if self.stat(&to)?.is_some() {
                self.cmds.push(format!("rm {q}"));
            }
            self.cmds.push(cd.clone());
            self.cmds.push(format!("write {} {}", quote(&f.path().to_string_lossy()), quote(&name)));
            let exec = name.ends_with(".sh") || !name.contains('.');
            self.own(&q, if exec { "0100755" } else { "0100644" }, label);
        }
        for d in dirs {
            let name = d.file_name().into_string().map_err(|n| format!("nama folder pelik: {n:?}"))?;
            let to = format!("{dest}/{name}");
            // folder BARU sahaja diberi pemilik/label; folder sedia ada tidak disentuh
            if self.stat(&to)?.is_none() {
                self.cmds.push(cd.clone());
                self.cmds.push(format!("mkdir {}", quote(&name)));
                self.own(&quote(&to), "040755", label);
            }
            self.add(&d.path(), &to, label)?;
        }
        Ok(())
    }
}

pub fn main(path: &str, args: &[&str]) -> Res {
    let (mut add, mut remove, mut label) = (None, Vec::new(), "u:object_r:system_file:s0");
    let mut it = args.iter().peekable();
    while let Some(&a) = it.next() {
        match a {
            "--add" => add = Some(*it.next().ok_or("--add perlukan folder")?),
            "--label" => label = it.next().ok_or("--label perlukan nilai")?,
            "--remove" => {
                while let Some(p) = it.next_if(|p| !p.starts_with("--")) {
                    remove.push(*p);
                }
            }
            _ => return Err(format!("hujah tidak dikenali: {a}").into()),
        }
    }
    let before = free_mb(path)?;
    let mut img = Image { path, removed: HashSet::new(), cmds: Vec::new() };
    for p in remove {
        img.remove(p)?;
    }
    let t = tempfile::tempdir()?;
    let (lf, script) = (t.path().join("label"), t.path().join("cmds"));
    std::fs::write(&lf, format!("{label}\0"))?; // Android simpan label dengan NUL di hujung
    if let Some(src) = add {
        if !Path::new(src).is_dir() {
            return Err(format!("--add: {src} bukan folder").into());
        }
        img.add(Path::new(src), "", &quote(&lf.to_string_lossy()))?;
    }
    std::fs::write(&script, img.cmds.join("\n") + "\n")?;
    let r = out(Command::new("debugfs").args(["-w", "-f"]).arg(&script).arg(path))?;
    let text = String::from_utf8_lossy(&r.stderr);
    let errs: Vec<_> = text
        .lines()
        .filter(|l| !l.trim().is_empty() && !l.starts_with("debugfs ") && !l.contains("Allocated inode"))
        .take(30)
        .collect();
    if !r.status.success() || !errs.is_empty() {
        return Err(format!("debugfs gagal\n{}", errs.join("\n")).into());
    }
    let f = out(Command::new("e2fsck").args(["-fn", path]))?;
    if !f.status.success() {
        let log = String::from_utf8_lossy(&f.stdout).into_owned();
        return Err(format!("{log}\ne2fsck jumpa ralat — imej TIDAK selamat").into());
    }
    let name = Path::new(path).file_name().unwrap_or_default().to_string_lossy();
    println!("[ext4] {name}: OK (ruang kosong {before} MB -> {} MB)", free_mb(path)?);
    Ok(())
}
