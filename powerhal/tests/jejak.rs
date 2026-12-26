//! Banding dengan HAL C++ asal: `jejak.txt` ialah operasi rawak dan hasil yang dirakam daripada
//! PowerHintSession.cpp + PowerSessionManager.cpp sebenar (dibina di hos dengan jam palsu).
//! JEJAK=<fail> dan KONFIG=<powerhint.json> untuk jejak dan konfigurasi lain.
//!
//!     <ns> <op> <arg...> | <status> <hint> <tid>=<uclamp.min>,<uclamp.max> ...
use powerhal::{config::Config, sessions::*};
use std::collections::{BTreeMap, BTreeSet};
use std::sync::Mutex;

static DEAD: Mutex<BTreeSet<i32>> = Mutex::new(BTreeSet::new());
static SET: Mutex<BTreeMap<i32, (i32, i32)>> = Mutex::new(BTreeMap::new());

fn set(tid: i32, min: i32, max: i32) -> i32 {
    if DEAD.lock().unwrap().contains(&tid) {
        return libc::ESRCH;
    }
    SET.lock().unwrap().insert(tid, (min, max));
    0
}

fn code(r: Result<(), Fail>) -> i32 {
    match r {
        Ok(()) => 0,
        Err(Fail::Argument) => -3,
        Err(Fail::State) => -5,
    }
}

#[test]
fn sama_dengan_cpp() {
    let text = match std::env::var("JEJAK") {
        Ok(p) => std::fs::read_to_string(p).unwrap(),
        _ => include_str!("jejak.txt").into(),
    };
    let cfg = match std::env::var("KONFIG") {
        Ok(p) => std::fs::read_to_string(p).unwrap(),
        _ => include_str!("../powerhint-lancelot.json").into(),
    };
    let s = Sessions::new(Config::parse(&cfg).unwrap().adpf.unwrap(), set);
    let mut n = 0;
    for (i, line) in text.lines().enumerate() {
        let (op, want) = line.split_once(" | ").unwrap();
        let w: Vec<&str> = op.split(' ').collect();
        let a: Vec<i64> = w[2..].iter().map(|x| x.parse().unwrap()).collect();
        let ints = |k: usize| a[k..].iter().map(|x| *x as i32).collect::<Vec<_>>();
        let now: i64 = w[0].parse().unwrap();
        let mut hint = "-";
        let r = match w[1] {
            "create" => s.create(a[0] as i32, a[1] as i32, ints(4), a[2], a[3] as i32, now).map(|_| ()),
            "close" => s.close(a[0], now),
            "pause" => s.pause(a[0], now),
            "resume" => s.resume(a[0], now),
            "target" => s.target(a[0], a[1]),
            "threads" => s.threads(a[0], ints(1), now),
            "report" => s.report(a[0], &a[1..], false, now),
            "mode" => s.mode(a[0], a[1] as i32, a[2] != 0, now),
            "hint" => s.hint(a[0], a[1] as i32, now).map(|g| if g { hint = "EXPENSIVE_RENDERING175" }),
            "dead" => {
                DEAD.lock().unwrap().insert(a[0] as i32);
                Ok(())
            }
            "wait" => {
                s.expire(now);
                Ok(())
            }
            o => panic!("{o}"),
        };
        let mut got = format!("{} {hint}", code(r));
        for (t, (lo, hi)) in std::mem::take(&mut *SET.lock().unwrap()) {
            got += &format!(" {t}={lo},{hi}");
        }
        assert_eq!(got, want, "baris {}: {op}", i + 1);
        n += 1;
    }
    assert!(n > 1000);
    println!("{n} operasi sama");
}
