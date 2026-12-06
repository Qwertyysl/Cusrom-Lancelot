//! Jalankan program luar (adb, fastboot, python) dengan timeout & log.

use crate::ui;
use std::io::{Read, Write};
use std::path::Path;
use std::process::{Command, Stdio};
use std::sync::mpsc;
use std::thread;
use std::time::{Duration, Instant};

pub struct Out {
    pub code: i32,
    pub text: String,
}

impl Out {
    pub fn ok(&self) -> bool { self.code == 0 }
    pub fn has(&self, needle: &str) -> bool {
        self.text.to_lowercase().contains(&needle.to_lowercase())
    }
}

fn spawn(prog: &Path, args: &[&str]) -> std::io::Result<std::process::Child> {
    ui::log(&format!("$ {} {}", prog.display(), args.join(" ")));
    let mut c = Command::new(prog);
    c.args(args).stdin(Stdio::null()).stdout(Stdio::piped()).stderr(Stdio::piped());
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        c.creation_flags(0x0800_0000); // CREATE_NO_WINDOW
    }
    c.spawn()
}

/// Jalankan & kumpul output (stdout+stderr). `echo` = papar ke skrin secara langsung.
pub fn run_opts(prog: &Path, args: &[&str], timeout: Option<Duration>, echo: bool) -> Out {
    let mut child = match spawn(prog, args) {
        Ok(c) => c,
        Err(e) => return Out { code: -1, text: format!("gagal jalankan {}: {e}", prog.display()) },
    };
    let (tx, rx) = mpsc::channel::<Vec<u8>>();
    for pipe in [child.stdout.take().map(|p| Box::new(p) as Box<dyn Read + Send>),
                 child.stderr.take().map(|p| Box::new(p) as Box<dyn Read + Send>)].into_iter().flatten() {
        let tx = tx.clone();
        thread::spawn(move || {
            let mut pipe = pipe;
            let mut buf = [0u8; 4096];
            while let Ok(n) = pipe.read(&mut buf) {
                if n == 0 { break; }
                let _ = tx.send(buf[..n].to_vec());
            }
        });
    }
    drop(tx);
    let start = Instant::now();
    let mut text = Vec::new();
    let code = loop {
        while let Ok(chunk) = rx.recv_timeout(Duration::from_millis(100)) {
            if echo {
                let _ = std::io::stdout().write_all(&chunk);
                let _ = std::io::stdout().flush();
            }
            text.extend_from_slice(&chunk);
        }
        if let Ok(Some(st)) = child.try_wait() {
            // habiskan baki output
            while let Ok(chunk) = rx.recv_timeout(Duration::from_millis(200)) {
                if echo { let _ = std::io::stdout().write_all(&chunk); }
                text.extend_from_slice(&chunk);
            }
            break st.code().unwrap_or(-1);
        }
        if let Some(t) = timeout {
            if start.elapsed() > t {
                let _ = child.kill();
                let _ = child.wait();
                text.extend_from_slice(b"\n[TIMEOUT]");
                break -2;
            }
        }
    };
    let text = String::from_utf8_lossy(&text).replace('\r', "\n");
    ui::log(&format!("  -> kod {code}: {}", text.trim().chars().take(2000).collect::<String>()));
    Out { code, text }
}

pub fn run(prog: &Path, args: &[&str], timeout_s: u64) -> Out {
    run_opts(prog, args, Some(Duration::from_secs(timeout_s)), false)
}

pub fn run_live(prog: &Path, args: &[&str]) -> Out {
    run_opts(prog, args, None, true)
}
