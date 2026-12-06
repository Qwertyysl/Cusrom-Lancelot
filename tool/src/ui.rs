//! Paparan & input ringkas untuk terminal (Windows cmd / PowerShell / Linux).

use std::fs::OpenOptions;
use std::io::{self, Write};
use std::sync::Mutex;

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

pub fn ask(q: &str) -> String {
    print!("\x1b[1;35m>>\x1b[0m {q} ");
    let _ = io::stdout().flush();
    let mut s = String::new();
    let _ = io::stdin().read_line(&mut s);
    log(&format!(">> {q} [{}]", s.trim()));
    s.trim().to_string()
}

pub fn pause(msg: &str) {
    ask(&format!("{msg} (tekan ENTER)"));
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
