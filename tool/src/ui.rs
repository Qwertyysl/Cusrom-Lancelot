//! Paparan & input ringkas untuk terminal (Windows cmd / PowerShell / Linux).

use std::fs::OpenOptions;
use std::io::{self, BufRead, Write};
use std::sync::mpsc::{self, Receiver, RecvTimeoutError};
use std::sync::{Mutex, OnceLock};
use std::time::Duration;

static LOG: Mutex<Option<std::fs::File>> = Mutex::new(None);

pub fn init_log(path: &std::path::Path) {
    if let Ok(f) = OpenOptions::new().create(true).append(true).open(path) {
        *LOG.lock().unwrap() = Some(f);
    }
}

/// Tulis ke fail log sahaja (untuk diagnosis kemudian).
pub fn log(line: &str) {
    if let Some(f) = LOG.lock().unwrap().as_mut() {
        let _ = writeln!(f, "{}", line);
    }
}

fn paint(code: &str, tag: &str, msg: &str) {
    println!("\x1b[{code}m{tag}\x1b[0m {msg}");
    log(&format!("{tag} {msg}"));
}

pub fn info(m: &str) { paint("1;36", "[..]", m) }
pub fn ok(m: &str) { paint("1;32", "[OK]", m) }
pub fn warn(m: &str) { paint("1;33", "[!!]", m) }
pub fn err(m: &str) { paint("1;31", "[XX]", m) }
pub fn fix(m: &str) { paint("1;35", "[BAIKI]", m) }

pub fn step(n: usize, total: usize, title: &str) {
    println!("\n\x1b[1;37;44m LANGKAH {n}/{total} \x1b[0m \x1b[1m{title}\x1b[0m");
    log(&format!("=== LANGKAH {n}/{total}: {title}"));
}

pub fn header(title: &str) {
    let line = "=".repeat(52);
    println!("\n\x1b[1;36m{line}\n  {title}\n{line}\x1b[0m");
}

// ------------------------------------------------------------------ pembaca stdin tunggal
// SATU thread sahaja membaca stdin dan menghantar setiap baris melalui channel.
// `None` = EOF (stdin ditutup). Dengan ini tiada input pengguna "ditelan" oleh thread lain.

static STDIN: OnceLock<Mutex<Receiver<Option<String>>>> = OnceLock::new();

fn stdin_rx() -> &'static Mutex<Receiver<Option<String>>> {
    STDIN.get_or_init(|| {
        let (tx, rx) = mpsc::channel();
        std::thread::spawn(move || {
            let stdin = io::stdin();
            loop {
                let mut s = String::new();
                match stdin.lock().read_line(&mut s) {
                    Ok(n) if n > 0 => { if tx.send(Some(s)).is_err() { break; } }
                    _ => { let _ = tx.send(None); break; }
                }
            }
        });
        Mutex::new(rx)
    })
}

/// Baris seterusnya dari stdin (menunggu). `None` = EOF.
fn read_line() -> Option<String> {
    let rx = stdin_rx().lock().unwrap_or_else(|e| e.into_inner());
    rx.recv().unwrap_or(None)
}

/// Baris dari stdin jika ada dalam masa `t`. Ok(None) = EOF, Err(()) = tiada input lagi.
pub fn try_line(t: Duration) -> Result<Option<String>, ()> {
    let rx = stdin_rx().lock().unwrap_or_else(|e| e.into_inner());
    match rx.recv_timeout(t) {
        Ok(v) => Ok(v),
        Err(RecvTimeoutError::Timeout) => Err(()),
        Err(RecvTimeoutError::Disconnected) => Ok(None),
    }
}

/// Buang baris yang sudah ditaip lebih awal (contoh ENTER tersesat) supaya tidak dikira
/// sebagai jawapan soalan seterusnya. Pulang `true` jika stdin sudah EOF.
pub fn drain_input() -> bool {
    let rx = stdin_rx().lock().unwrap_or_else(|e| e.into_inner());
    loop {
        match rx.try_recv() {
            Ok(Some(_)) => continue,
            Ok(None) | Err(mpsc::TryRecvError::Disconnected) => return true,
            Err(mpsc::TryRecvError::Empty) => return false,
        }
    }
}

/// Tanya & tunggu jawapan. `None` = stdin ditutup (EOF).
pub fn ask_opt(q: &str) -> Option<String> {
    print!("\x1b[1;35m>>\x1b[0m {q} ");
    let _ = io::stdout().flush();
    let s = read_line();
    log(&format!(">> {q} [{}]", s.as_deref().map(|x| x.trim()).unwrap_or("<EOF>")));
    s.map(|x| x.trim().to_string())
}

pub fn ask(q: &str) -> String {
    match ask_opt(q) {
        Some(s) => s,
        None => {
            // stdin ditutup: jangan ulang menu tanpa henti (log membesar)
            println!();
            err("Input ditutup (tiada papan kekunci / stdin EOF). Tool berhenti.");
            std::process::exit(1)
        }
    }
}

pub fn pause(msg: &str) {
    ask(&format!("{msg} (tekan ENTER)"));
}

/// Macam `pause`, tetapi EOF tidak menukar kod keluar (untuk skrin "tekan ENTER untuk keluar").
pub fn pause_soft(msg: &str) {
    let _ = ask_opt(&format!("{msg} (tekan ENTER)"));
}

/// Pengesahan kuat untuk tindakan berisiko: pengguna mesti taip perkataan tertentu.
pub fn confirm_word(q: &str, word: &str) -> bool {
    let a = ask(&format!("{q}\n   Taip \x1b[1;33m{word}\x1b[0m untuk setuju (lain = batal):"));
    a.eq_ignore_ascii_case(word)
}

/// Soalan ya/tidak biasa.
pub fn yes(q: &str, default_yes: bool) -> bool {
    let hint = if default_yes { "[Y/n]" } else { "[y/N]" };
    let a = ask(&format!("{q} {hint}")).to_lowercase();
    if a.is_empty() { default_yes } else { a.starts_with('y') }
}

pub fn progress(label: &str, done: u64, total: u64) {
    let pct = if total > 0 { done * 100 / total } else { 0 };
    let bar = (pct / 4) as usize;
    print!("\r  {label} [{}{}] {pct:>3}% ({} / {} MB)   ",
        "#".repeat(bar), "-".repeat(25 - bar), done >> 20, total >> 20);
    let _ = io::stdout().flush();
    if done >= total && total > 0 { println!(); }
}
