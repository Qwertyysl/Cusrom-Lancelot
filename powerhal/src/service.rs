//! IPower, IPowerHintSession dan IPowerExt atas logik `powerhal`.
use crate::binder::*;
use crate::{fatal, log};
use powerhal::config::Config;
use powerhal::fmq::{offsets, Channels, QUANTUM, RING};
use powerhal::hints::Hints;
use powerhal::interaction::{idle_node, Interaction, Limits};
use powerhal::now;
use powerhal::sessions::{Fail, Sessions};
use std::ffi::{CStr, CString};
use std::sync::atomic::{AtomicBool, Ordering::*};
use std::sync::{Arc, OnceLock};

const MODES: [&str; 19] = [
    "DOUBLE_TAP_TO_WAKE", "LOW_POWER", "SUSTAINED_PERFORMANCE", "FIXED_PERFORMANCE", "VR", "LAUNCH", "EXPENSIVE_RENDERING",
    "INTERACTIVE", "DEVICE_IDLE", "DISPLAY_INACTIVE", "AUDIO_STREAMING_LOW_LATENCY", "CAMERA_STREAMING_SECURE",
    "CAMERA_STREAMING_LOW", "CAMERA_STREAMING_MID", "CAMERA_STREAMING_HIGH", "GAME", "GAME_LOADING", "DISPLAY_CHANGE",
    "AUTOMOTIVE_PROJECTION",
];
const BOOSTS: [&str; 6] = ["INTERACTION", "DISPLAY_UPDATE_IMMINENT", "ML_ACC", "AUDIO_LAUNCH", "CAMERA_LAUNCH", "CAMERA_SHOT"];
const SESSION_HINTS: [&str; 10] = [
    "CPU_LOAD_UP", "CPU_LOAD_DOWN", "CPU_LOAD_RESET", "CPU_LOAD_RESUME", "POWER_EFFICIENCY", "GPU_LOAD_UP", "GPU_LOAD_DOWN",
    "GPU_LOAD_RESET", "CPU_LOAD_SPIKE", "GPU_LOAD_SPIKE",
];
const SUSTAINED: usize = 2;
const LAUNCH: usize = 5;

struct Hal {
    hints: Arc<Hints>,
    /// None: tiada AdpfConfig, sesi tidak disokong
    adpf: Option<(Arc<Sessions>, Channels)>,
    touch: Arc<Interaction>,
    sustained: AtomicBool,
    session_class: Class,
}

static HAL: OnceLock<Hal> = OnceLock::new();
fn hal() -> &'static Hal {
    HAL.get().expect("HAL belum sedia")
}

fn sessions() -> Res<&'static (Arc<Sessions>, Channels)> {
    hal().adpf.as_ref().ok_or(UNSUPPORTED)
}

fn state<T>(r: Result<T, Fail>) -> Res<T> {
    r.map_err(|e| Error::Exception(if e == Fail::State { -5 } else { -3 }))
}

/// Kesan sampingan sendHint pada hint peranti (tryToSendPowerHint).
fn session_hint(hint: i32, gpu: bool) {
    let h = &hal().hints;
    if let Some(n) = SESSION_HINTS.get(hint as usize) {
        h.start(n, None);
    }
    if gpu {
        h.start("EXPENSIVE_RENDERING", Some(175));
    }
}

fn boost(name: &str, ms: i32) {
    let h = &hal().hints;
    match ms {
        1.. => h.start(name, Some(ms as u64)),
        0 => h.start(name, None),
        _ => h.end(name),
    };
}

struct Power;
impl Power {
    fn set_mode(m: i32, on: bool) {
        let (h, Some(name)) = (hal(), MODES.get(m as usize)) else { return };
        match m as usize {
            SUSTAINED if h.sustained.swap(on, SeqCst) == on => return,
            LAUNCH if h.sustained.load(SeqCst) => return,
            _ => {}
        }
        if on { h.hints.start(name, None) } else { h.hints.end(name) };
    }

    fn supports(names: &[&str], i: i32) -> bool {
        names.get(i as usize).is_some_and(|n| *n == "LOW_POWER" || hal().hints.cfg.supports(n))
    }

    fn bits(names: &[&str]) -> i64 {
        (0..names.len()).filter(|i| Self::supports(names, *i as i32)).fold(0, |b, i| b | 1 << i)
    }

    fn create(tgid: i32, uid: i32, tids: Vec<i32>, ns: i64, tag: i32) -> Res<(Strong, i64)> {
        let id = state(sessions()?.0.create(tgid, uid, tids, ns, tag, now()))?;
        Ok((hal().session_class.object(id), id))
    }

    fn channel(tgid: i32, uid: i32, r: Parcel) -> Res {
        let ch = &sessions()?.1;
        ch.open(tgid, uid, session_hint, |c, g, slot| {
            r.ok()?;
            r.parcelable(|r| {
                queue(r, c.queue.fd, RING, QUANTUM)?;
                queue(r, g.flag.fd, 1, 1)?;
                r.put(1 << (slot + 16))?;
                r.put(1 << slot)
            })
        })
        .unwrap_or(Err(Error::Exception(-5)))
    }

    fn support_info(r: Parcel) -> Res {
        let on = hal().adpf.is_some();
        let bit = |v: i64| if on { v } else { 0 };
        r.ok()?;
        r.parcelable(|r| {
            r.put(on as i32)?;
            r.put64(Self::bits(&BOOSTS))?;
            r.put64(Self::bits(&MODES))?;
            r.put64(bit(0x3ff & !(1 << 4)))?; // semua SessionHint kecuali POWER_EFFICIENCY
            r.put64(bit(1 << 2 | 1 << 3))?; // AUTO_CPU, AUTO_GPU
            r.put64(bit(0x3f))?;
            r.parcelable(|r| [0, 0, on as i32, 0].into_iter().try_for_each(|v| r.put(v)))?;
            r.parcelable(|r| [0, 0, 0, 0, 50, 10000, 50, 10000, 5].into_iter().try_for_each(|v| r.put(v)))
        })
    }
}

/// MQDescriptor: empat grantor dalam satu fd (susun atur `fmq::offsets`).
fn queue(r: Parcel, fd: i32, bytes: usize, quantum: usize) -> Res {
    r.parcelable(|r| {
        r.put(4)?;
        for (at, len) in offsets(bytes) {
            r.parcelable(|r| {
                r.put(0)?;
                r.put(at as i32)?;
                r.put64(len as i64)
            })?;
        }
        r.parcelable(|r| {
            r.put(1)?;
            r.put_fd(fd)?;
            r.put(0)
        })?;
        r.put(quantum as i32)?;
        r.put(1) // kSynchronizedReadWrite
    })
}

impl Interface for Power {
    const NAME: &'static CStr = c"android.hardware.power.IPower";
    const VERSION: i32 = 7;
    const HASH: &'static str = "4642211f44ad39c8c592b3611e62d29974b784b5";

    fn call(_: i64, code: u32, p: Parcel, r: Parcel) -> Res {
        match code {
            1 => {
                let (m, on) = (p.i32()?, p.bool()?);
                Self::set_mode(m, on);
            }
            2 => {
                let m = p.i32()?;
                r.ok()?;
                return r.put(Self::supports(&MODES, m) as i32);
            }
            3 => {
                let (b, ms) = (p.i32()?, p.i32()?);
                if !hal().sustained.load(SeqCst) {
                    match BOOSTS.get(b as usize) {
                        Some(&"INTERACTION") => hal().touch.acquire(ms),
                        Some(n) => boost(n, ms),
                        None => {}
                    }
                }
            }
            4 => {
                let b = p.i32()?;
                r.ok()?;
                return r.put(Self::supports(&BOOSTS, b) as i32);
            }
            5 | 7 => {
                let (tgid, uid, tids, ns) = (p.i32()?, p.i32()?, p.ints()?, p.i64()?);
                let tag = if code == 7 { p.i32()? } else { 0 };
                let (b, id) = Self::create(tgid, uid, tids, ns, tag)?;
                r.ok()?;
                r.put_binder(&b)?;
                return if code == 7 { r.parcelable(|r| r.put64(id)) } else { Ok(()) };
            }
            6 => {
                let ns = sessions()?.0.cfg.rate_ns;
                if ns <= 0 {
                    return Err(UNSUPPORTED);
                }
                r.ok()?;
                return r.put64(ns);
            }
            8 => return Self::channel(p.i32()?, p.i32()?, r),
            9 => {
                let (tgid, uid) = (p.i32()?, p.i32()?);
                sessions()?.1.close(tgid, uid);
            }
            10 => return Self::support_info(r),
            11 | 12 => return Err(UNSUPPORTED),
            13 | 14 => {}
            _ => return Err(UNKNOWN),
        }
        r.ok()
    }

    fn dump() -> String {
        let h = hal();
        let mut s = format!("cusrom-powerhal (Rust)\nidle_state: {}\nsustained: {}\n", h.touch.uses_idle(), h.sustained.load(SeqCst));
        h.hints.dump(&mut s);
        if let Some((a, _)) = &h.adpf {
            a.dump(&mut s);
        }
        let (ok, bad) = (UCLAMP[0].load(Relaxed), UCLAMP[1].load(Relaxed));
        s + &format!("uclamp berjaya {ok} gagal {bad}\n")
    }
}

struct HintSession;
impl Interface for HintSession {
    const NAME: &'static CStr = c"android.hardware.power.IPowerHintSession";
    const VERSION: i32 = Power::VERSION;
    const HASH: &'static str = Power::HASH;

    fn call(id: i64, code: u32, p: Parcel, r: Parcel) -> Res {
        let s = &sessions()?.0;
        match code {
            1 => state(s.target(id, p.i64()?))?,
            2 => {
                let d = p.parcelables(|p| p.i64().and_then(|_| p.i64()))?;
                state(s.report(id, &d, false, now()))?
            }
            3 => state(s.pause(id, now()))?,
            4 => state(s.resume(id, now()))?,
            5 => state(s.close(id, now()))?,
            6 => {
                let h = p.i32()?;
                session_hint(h, state(s.hint(id, h, now()))?)
            }
            7 => state(s.threads(id, p.ints()?, now()))?,
            8 => state(s.mode(id, p.i32()?, p.bool()?, now()))?,
            9 => {
                r.ok()?;
                return r.parcelable(|r| r.put64(id));
            }
            _ => return Err(UNKNOWN),
        }
        r.ok()
    }

    /// Klien mati atau melepaskan sesi tanpa close().
    fn dropped(id: i64) {
        if let Ok((s, _)) = sessions() {
            _ = s.close(id, now());
        }
    }
}

/// Sambungan Pixel yang dipakai HAL thermal.
struct Ext;
impl Interface for Ext {
    const NAME: &'static CStr = c"google.hardware.power.extension.pixel.IPowerExt";
    const VERSION: i32 = 1;
    const HASH: &'static str = "3ce8c3ba6e332074ed51fa88088ac4af5d6c08a5";

    fn call(_: i64, code: u32, p: Parcel, r: Parcel) -> Res {
        let name = p.string()?;
        match code {
            1 => {
                let h = &hal().hints;
                if p.bool()? { h.start(&name, None) } else { h.end(&name) };
            }
            3 => boost(&name, p.i32()?),
            2 | 4 => {
                r.ok()?;
                return r.put(hal().hints.cfg.supports(&name) as i32);
            }
            _ => return Err(UNKNOWN),
        }
        r.ok()
    }
}

fn prop(name: &str) -> String {
    let (n, mut b) = (CString::new(name).unwrap(), [0u8; 92]);
    // SAFETY: penimbal PROP_VALUE_MAX.
    let len = unsafe { libc::__system_property_get(n.as_ptr(), b.as_mut_ptr().cast()) };
    String::from_utf8_lossy(&b[..len.max(0) as usize]).into_owned()
}

fn set_prop(name: &str, v: &str) -> bool {
    match (CString::new(name), CString::new(v)) {
        (Ok(n), Ok(v)) => unsafe { libc::__system_property_set(n.as_ptr(), v.as_ptr()) == 0 },
        _ => false,
    }
}

static UCLAMP: [std::sync::atomic::AtomicU64; 2] = [const { std::sync::atomic::AtomicU64::new(0) }; 2];

fn set_uclamp(tid: i32, min: i32, max: i32) -> i32 {
    #[repr(C)]
    struct Attr {
        size: u32,
        policy: u32,
        flags: u64,
        nice: i32,
        prio: u32,
        times: [u64; 3],
        min: u32,
        max: u32,
    }
    // KEEP_POLICY | KEEP_PARAMS | UTIL_CLAMP_MIN | UTIL_CLAMP_MAX
    let a = Attr { size: 56, policy: 0, flags: 0x78, nice: 0, prio: 0, times: [0; 3], min: min as u32, max: max as u32 };
    // SAFETY: struktur sched_attr versi 1 (56 bait).
    let bad = unsafe { libc::syscall(libc::SYS_sched_setattr, tid, &a, 0) } != 0;
    UCLAMP[bad as usize].fetch_add(1, Relaxed);
    if bad { std::io::Error::last_os_error().raw_os_error().unwrap_or(0) } else { 0 }
}

/// Rantau memori kongsi melalui libcutils, sama seperti libfmq: jenis SELinux yang sama.
fn shared_memory(len: usize) -> i32 {
    type Create = unsafe extern "C" fn(*const libc::c_char, usize) -> i32;
    static C: OnceLock<Option<Create>> = OnceLock::new();
    let c = C.get_or_init(|| unsafe {
        let p = libc::dlsym(open(c"libcutils.so"), c"ashmem_create_region".as_ptr());
        // SAFETY: tandatangan cutils/ashmem.h.
        (!p.is_null()).then(|| std::mem::transmute::<*mut libc::c_void, Create>(p))
    });
    c.map_or(-1, |c| unsafe { c(c"MessageQueue".as_ptr(), len) })
}

pub fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let no_wait = args.iter().any(|a| a == "--no-wait");
    let arg = |k: &str| args.iter().position(|a| a == k).and_then(|i| args.get(i + 1)).cloned();
    let path = arg("--config").unwrap_or_else(|| {
        let f = prop("vendor.powerhal.config");
        format!("/vendor/etc/{}", if f.is_empty() { "powerhint.json" } else { &f })
    });
    let cfg = std::fs::read_to_string(&path).map_err(|e| e.to_string()).and_then(|t| Config::parse(&t));
    let cfg = cfg.unwrap_or_else(|e| fatal(&format!("{path}: {e}")));

    let adpf = cfg.adpf.clone().map(|a| {
        let s = Arc::new(Sessions::new(a, set_uclamp));
        (s.clone(), Channels::new(s, shared_memory))
    });
    let hints = Arc::new(Hints::new(cfg, set_prop, log));
    let num = |k: &str, d| prop(&format!("vendor.powerhal.{k}")).parse().unwrap_or(d);
    let lim = Limits {
        wait_ms: num("disp.idle_wait", 100),
        min_ms: num("interaction.min", 1400),
        max_ms: num("interaction.max", 5650),
        offset_ms: num("interaction.offset", 650),
    };
    let idle_ok = !["0", "false", "no", "off", "n"].contains(&prop("vendor.powerhal.disp.idle_support").as_str());
    let test = arg("--idle").and_then(|p| CString::new(p).ok());
    let touch = Interaction::new(hints.clone(), lim, idle_ok.then(|| idle_node(test.as_deref())).flatten());
    // Sambung keadaan yang hidup sebelum HAL dimulakan semula
    let sustained = prop("vendor.powerhal.state") == "SUSTAINED_PERFORMANCE";
    if sustained {
        hints.start("SUSTAINED_PERFORMANCE", None);
    }
    for (p, h) in [("vendor.powerhal.audio", "AUDIO_STREAMING_LOW_LATENCY"), ("vendor.powerhal.rendering", "EXPENSIVE_RENDERING")] {
        if prop(p) == h {
            hints.start(h, None);
        }
    }
    let h = Hal { hints, adpf, touch, sustained: sustained.into(), session_class: Class::define::<HintSession>() };
    if HAL.set(h).is_err() {
        unreachable!();
    }

    // Hidup tetapi tidak berdaftar akan menahan boot: keluar supaya init beralih ke HAL C++
    static DAFTAR: AtomicBool = AtomicBool::new(false);
    _ = std::thread::Builder::new().name("power-jaga".into()).spawn(|| {
        std::thread::sleep(std::time::Duration::from_secs(8));
        if !DAFTAR.load(SeqCst) {
            fatal("pendaftaran tidak siap dalam 8 s");
        }
    });
    unsafe { (ndk().ABinderProcess_setThreadPoolMaxThreadCount)(0) };
    let (power, ext) = (Class::define::<Power>().object(0), Class::define::<Ext>().object(0));
    boost_calls(&power);
    boost_calls(&ext);
    match register(&power, &ext, "android.hardware.power.IPower/default") {
        0 => DAFTAR.store(true, SeqCst),
        e => fatal(&format!("pendaftaran gagal: {e}")),
    }
    log(&format!("IPower/default didaftar, {path}, idle_state: {}", hal().touch.uses_idle()));

    let spawn = |name: &str, f: fn()| _ = std::thread::Builder::new().name(name.into()).spawn(f).unwrap_or_else(|e| fatal(&e.to_string()));
    if hal().adpf.is_some() {
        spawn("adpf-timer", || hal().adpf.as_ref().unwrap().0.run());
    }
    static WAIT: AtomicBool = AtomicBool::new(true);
    WAIT.store(!no_wait, SeqCst);
    // Nod ditulis hanya selepas init selesai menetapkan nilai asalnya
    spawn("power-nodes", || {
        while WAIT.load(SeqCst) && prop("vendor.powerhal.init") != "1" {
            std::thread::sleep(std::time::Duration::from_millis(100));
        }
        hal().hints.run()
    });
    unsafe { (ndk().ABinderProcess_joinThreadPool)() };
    fatal("thread pool binder tamat");
}
