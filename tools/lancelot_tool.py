#!/usr/bin/env python3
"""
Lancelot Tool — backup, restore & flash untuk Redmi 9 (lancelot)
Jalan di Windows / Linux / macOS. Perlu Python 3.9+.

  python lancelot_tool.py                 -> menu
  python lancelot_tool.py backup          -> backup kritikal (IMEI/NV/persist dll)
  python lancelot_tool.py backup-full     -> backup semua partition kecuali userdata
  python lancelot_tool.py restore         -> pulihkan partition kritikal dari backup
  python lancelot_tool.py flash-rom [folder]     -> pasang ROM bersih (wipe data)
  python lancelot_tool.py update-rom [folder]    -> update ROM, data kekal
  python lancelot_tool.py flash-kernel [folder]  -> flash boot.img + dtbo.img sahaja
  python lancelot_tool.py info            -> maklumat phone
"""
from __future__ import annotations

import hashlib
import os
import platform
import shutil
import subprocess
import sys
import time
import urllib.request
import zipfile
from datetime import datetime
from pathlib import Path

TOOLS_DIR = Path(__file__).resolve().parent
WS_DIR = TOOLS_DIR.parent
BIN_DIR = TOOLS_DIR / "bin"
BACKUP_ROOT = WS_DIR / "backups"
RELEASE_GUESSES = [WS_DIR / "release", Path.home() / "lancelot" / "release"]

DEVICE_NAMES = {"lancelot", "galahad"}  # Redmi 9 / Redmi 9 Prime / Poco M2 (global) codename
# Partition yang simpan IMEI, kalibrasi radio, MAC, sensor. Rosak = tiada signal.
CRITICAL_PARTS = ["nvram", "nvdata", "nvcfg", "persist", "protect1", "protect2", "proinfo"]
# Partition besar yang tidak perlu untuk backup "kritikal"
BIG_PARTS = ["userdata", "super", "cache", "metadata"]

IS_WIN = platform.system() == "Windows"
EXE = ".exe" if IS_WIN else ""

# ---------------------------------------------------------------- UI


if IS_WIN:
    os.system("")  # hidupkan warna ANSI di cmd.exe


def c(code: str, s: str) -> str:
    return f"\033[{code}m{s}\033[0m"


def info(s): print(c("1;36", "[..] ") + s)
def ok(s): print(c("1;32", "[OK] ") + s)
def warn(s): print(c("1;33", "[!!] ") + s)
def err(s): print(c("1;31", "[XX] ") + s)


def pause(msg="Tekan ENTER untuk teruskan..."):
    input(c("1;35", ">> ") + msg)


def confirm(question: str, word: str = "YA") -> bool:
    ans = input(c("1;33", f"?? {question} Taip {word} untuk setuju: ")).strip()
    return ans.upper() == word.upper()


def die(s):
    err(s)
    sys.exit(1)

# ---------------------------------------------------------------- tools setup


def platform_tools() -> tuple[str, str]:
    """Pulangkan path adb & fastboot. Muat turun platform-tools Google jika tiada."""
    local = BIN_DIR / "platform-tools"
    adb, fb = local / f"adb{EXE}", local / f"fastboot{EXE}"
    if adb.exists() and fb.exists():
        return str(adb), str(fb)
    if shutil.which("adb") and shutil.which("fastboot"):
        return shutil.which("adb"), shutil.which("fastboot")
    osname = {"Windows": "windows", "Linux": "linux", "Darwin": "darwin"}[platform.system()]
    url = f"https://dl.google.com/android/repository/platform-tools-latest-{osname}.zip"
    info(f"Muat turun platform-tools (adb/fastboot) dari Google...")
    BIN_DIR.mkdir(parents=True, exist_ok=True)
    zpath = BIN_DIR / "platform-tools.zip"
    urllib.request.urlretrieve(url, zpath)
    with zipfile.ZipFile(zpath) as z:
        z.extractall(BIN_DIR)
    zpath.unlink()
    if not IS_WIN:
        for f in (adb, fb):
            f.chmod(0o755)
    ok("platform-tools siap.")
    return str(adb), str(fb)


def mtk_cmd() -> list[str]:
    """Pulangkan arahan mtkclient. Pasang jika tiada."""
    if shutil.which("mtk"):
        return ["mtk"]
    try:
        import mtkclient  # noqa: F401
        return [sys.executable, "-m", "mtkclient.mtk"]
    except ImportError:
        pass
    warn("mtkclient belum dipasang. Ia diperlukan untuk backup tanpa root (mod BROM).")
    if not confirm("Pasang mtkclient sekarang (pip, dari GitHub bkerler/mtkclient)?"):
        die("Dibatalkan.")
    subprocess.run([sys.executable, "-m", "pip", "install", "--user", "--upgrade",
                    "git+https://github.com/bkerler/mtkclient.git"], check=True)
    if IS_WIN:
        warn("Windows: pastikan driver UsbDk dipasang (lihat README, bahagian Driver).")
    return [sys.executable, "-m", "mtkclient.mtk"]


ADB, FASTBOOT = "", ""


def adb(*args, capture=True, timeout=None):
    r = subprocess.run([ADB, *args], capture_output=capture, text=True, timeout=timeout)
    return (r.stdout or "").strip() if capture else r.returncode


def fastboot(*args, capture=True, timeout=None):
    r = subprocess.run([FASTBOOT, *args], capture_output=capture, text=True, timeout=timeout)
    if capture:
        return r.returncode, ((r.stdout or "") + (r.stderr or "")).strip()
    return r.returncode, ""

# ---------------------------------------------------------------- device state


def adb_state() -> str:
    """'device' | 'recovery' | 'sideload' | 'unauthorized' | '' """
    out = adb("devices")
    for line in out.splitlines()[1:]:
        parts = line.split()
        if len(parts) >= 2:
            return parts[1]
    return ""


def wait_adb(states: set[str], msg: str, timeout=300) -> str:
    info(msg)
    t0 = time.time()
    while time.time() - t0 < timeout:
        s = adb_state()
        if s == "unauthorized":
            warn("Benarkan 'USB debugging' pada skrin phone (tick 'Always allow').")
            time.sleep(3)
        elif s in states:
            return s
        time.sleep(2)
    die("Phone tak dikesan. Semak kabel USB / driver, kemudian cuba lagi.")


def wait_fastboot(timeout=180):
    info("Menunggu phone dalam mod FASTBOOT...")
    t0 = time.time()
    while time.time() - t0 < timeout:
        _, out = fastboot("devices", timeout=15)
        if "fastboot" in out:
            ok("Fastboot dikesan.")
            return
        time.sleep(2)
    die("Fastboot tak dikesan. Windows: pasang driver fastboot (lihat README).")


def check_fastboot_product():
    _, out = fastboot("getvar", "product")
    prod = ""
    for line in out.splitlines():
        if line.lower().startswith("product:"):
            prod = line.split(":", 1)[1].strip().lower()
    if prod and prod not in DEVICE_NAMES:
        warn(f"Fastboot lapor product='{prod}', bukan lancelot/galahad.")
        if not confirm("Ini BUKAN Redmi 9? Teruskan juga?", "TERUSKAN"):
            die("Dibatalkan.")
    elif prod:
        ok(f"Device: {prod}")


def to_fastboot():
    s = adb_state()
    if s in ("device", "recovery"):
        info("Reboot ke bootloader (fastboot)...")
        adb("reboot", "bootloader")
    else:
        warn("Masuk FASTBOOT secara manual: matikan phone, tahan Volume DOWN + Power.")
    wait_fastboot()
    check_fastboot_product()


def has_root() -> bool:
    if adb_state() != "device":
        return False
    return "uid=0" in adb("shell", "su -c id", timeout=20)

# ---------------------------------------------------------------- backup / restore


def sha256_dir(folder: Path):
    lines = [f"{file_sha256(f)}  {f.name}" for f in sorted(folder.iterdir())
             if f.is_file() and f.name != "SHA256SUMS.txt"]
    (folder / "SHA256SUMS.txt").write_text("\n".join(lines) + "\n")


def backup(full: bool):
    kind = "full" if full else "kritikal"
    dest = BACKUP_ROOT / f"{datetime.now():%Y%m%d-%H%M%S}-{kind}"
    dest.mkdir(parents=True, exist_ok=True)
    skip = ["userdata"] if full else BIG_PARTS
    print()
    info(f"Backup {kind.upper()} -> {dest}")
    if full:
        warn("Backup penuh ~8-9GB (termasuk 'super' = sistem). Pastikan ruang cukup.")
    warn("Data peribadi (gambar, WhatsApp, dll dalam userdata) TIDAK termasuk — salin sendiri.")

    if has_root():
        ok("Root dikesan — backup terus dari phone yang hidup.")
        method = "root"
        names = adb("shell", "su -c 'ls /dev/block/by-name'").split()
        parts = [p for p in names if p not in skip]
        for i, p in enumerate(parts, 1):
            print(f"  [{i}/{len(parts)}] {p}", end="", flush=True)
            out = dest / f"{p}.bin"
            with open(out, "wb") as fh:
                subprocess.run([ADB, "exec-out", f"su -c 'dd if=/dev/block/by-name/{p} bs=4M 2>/dev/null'"],
                               stdout=fh, check=False)
            want = adb("shell", f"su -c 'blockdev --getsize64 /dev/block/by-name/{p}'").strip()
            got = out.stat().st_size
            if want.isdigit() and int(want) != got:
                print(c("1;31", f"  SAIZ TAK SAMA ({got} vs {want})"))
            else:
                print(c("1;32", f"  {got // 1024} KB"))
    else:
        method = "mtkclient (BROM)"
        info("Tiada root — guna mtkclient (mod BROM). Phone mesti MATI.")
        print("""
   1. Cabut kabel USB dari phone.
   2. Matikan phone sepenuhnya.
   3. Bila script tunggu 'Waiting for PreLoader VCOM', tahan VOLUME UP + VOLUME DOWN
      serentak, dan PASANG kabel USB. Lepas bila tulisan bergerak.
""")
        pause()
        cmd = mtk_cmd() + ["rl", str(dest), "--skip", ",".join(skip)]
        r = subprocess.run(cmd)
        if r.returncode != 0:
            die("mtkclient gagal. Lihat README > Masalah biasa.")

    got = {f.stem for f in dest.glob("*.bin")}
    missing = [p for p in CRITICAL_PARTS if p not in got]
    info("Kira checksum...")
    sha256_dir(dest)
    (dest / "INFO.txt").write_text(
        f"Jenis: {kind}\nKaedah: {method}\nTarikh: {datetime.now()}\nPartition: {len(got)}\n"
        f"Kritikal hilang: {', '.join(missing) or 'tiada'}\n")
    print()
    if missing:
        warn(f"Partition kritikal TIADA dalam backup: {', '.join(missing)}")
    else:
        ok("Semua partition kritikal (IMEI/NV/persist) berjaya dibackup.")
    ok(f"Backup siap: {dest}")
    warn("SALIN folder ini ke tempat lain juga (Google Drive / pendrive)!")


def restore():
    backups = sorted([d for d in BACKUP_ROOT.glob("*") if d.is_dir()], reverse=True) if BACKUP_ROOT.exists() else []
    if not backups:
        die(f"Tiada backup dalam {BACKUP_ROOT}")
    print("\nBackup yang ada:")
    for i, d in enumerate(backups, 1):
        print(f"  {i}. {d.name}")
    sel = input("Pilih nombor: ").strip()
    if not sel.isdigit() or not 1 <= int(sel) <= len(backups):
        die("Pilihan tak sah.")
    src = backups[int(sel) - 1]
    parts = [p for p in CRITICAL_PARTS if (src / f"{p}.bin").exists()]
    if not parts:
        die("Backup ini tiada partition kritikal.")
    warn(f"Akan TULIS semula: {', '.join(parts)}")
    warn("Guna ini HANYA jika IMEI hilang / tiada signal / WiFi/Bluetooth rosak.")
    if not confirm("Teruskan restore?", "RESTORE"):
        die("Dibatalkan.")
    print("\nMatikan phone, tahan VOLUME UP + VOLUME DOWN dan pasang kabel bila diminta.\n")
    pause()
    cmd = mtk_cmd() + ["w", ",".join(parts), ",".join(str(src / f"{p}.bin") for p in parts)]
    r = subprocess.run(cmd)
    if r.returncode == 0:
        ok("Restore siap. Cabut kabel dan hidupkan phone.")
    else:
        die("Restore gagal.")

# ---------------------------------------------------------------- flash


def find_build(arg: str | None, need: list[str]) -> Path:
    cands: list[Path] = []
    if arg:
        cands = [Path(arg)]
    else:
        for root in RELEASE_GUESSES:
            if root.exists():
                cands += sorted([d for d in root.iterdir() if d.is_dir() and d.name != "latest"], reverse=True)
    for d in cands:
        if all(list(d.glob(n)) for n in need):
            ok(f"Guna build: {d}")
            return d
    p = input(f"Masukkan path folder build (yang ada {', '.join(need)}): ").strip().strip('"')
    d = Path(p)
    if not all(list(d.glob(n)) for n in need):
        die(f"Folder tak lengkap. Perlu: {', '.join(need)}")
    return d


def file_sha256(f: Path) -> str:
    h = hashlib.sha256()
    with open(f, "rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def verify_sums(folder: Path):
    sums = folder / "SHA256SUMS.txt"
    if not sums.exists():
        warn("Tiada SHA256SUMS.txt — langkau semakan.")
        return
    info("Semak checksum fail build...")
    for line in sums.read_text().splitlines():
        if not line.strip():
            continue
        h, name = line.split(maxsplit=1)
        f = folder / name.strip().lstrip("*")
        if f.exists() and file_sha256(f) != h:
            die(f"Checksum SALAH untuk {f.name} — fail rosak, salin semula.")
    ok("Checksum OK.")


def sideload(zipf: Path):
    wait_adb({"sideload"}, "Dalam recovery: pilih 'Apply update' > 'Apply from ADB'. Menunggu...", timeout=600)
    info(f"Sideload {zipf.name} ... (berhenti di 47% atau 'Total xfer: 1.00x' itu NORMAL)")
    r = subprocess.run([ADB, "sideload", str(zipf)], capture_output=True, text=True)
    out = (r.stdout or "") + (r.stderr or "")
    print(out)
    if r.returncode == 0 or "Total xfer" in out or "Success" in out:
        ok("Sideload selesai. Lihat skrin phone untuk status akhir.")
    else:
        die("Sideload gagal. Lihat mesej di atas dan di skrin phone.")


def flash_rom(folder_arg: str | None, clean: bool):
    d = find_build(folder_arg, ["lineage-*.zip", "recovery.img"] if clean else ["lineage-*.zip"])
    zipf = sorted(d.glob("lineage-*.zip"))[-1]
    verify_sums(d)
    print()
    if clean:
        warn("PASANG BERSIH: SEMUA DATA dalam phone akan DIPADAM.")
        warn("Syarat: phone mesti dari MIUI stok Android 11 (firmware), bootloader unlock.")
        if not confirm("Dah backup (pilihan 1 dalam menu) dan setuju padam semua data?", "PADAM"):
            die("Dibatalkan.")
        to_fastboot()
        info("Flash recovery...")
        rc, out = fastboot("flash", "recovery", str(d / "recovery.img"))
        print(out)
        if rc != 0:
            die("Flash recovery gagal.")
        ok("Recovery dipasang.")
        print("""
   SEKARANG (penting!): masuk recovery TERUS, jangan boot ke sistem lama:
     Tahan VOLUME UP + POWER sampai logo 'Redmi' keluar, kemudian lepas.
   Dalam recovery LineageOS:
     1. Factory reset  >  Format data / factory reset  >  sahkan
     2. Kembali, pilih  Apply update  >  Apply from ADB
""")
        sideload(zipf)
        print("\n   Akhir sekali pilih 'Reboot system now'. Boot pertama boleh ambil 5-10 minit.\n")
    else:
        warn("UPDATE: data kekal. Hanya untuk update ROM kau sendiri (jangan dari ROM lain).")
        if not confirm("Teruskan update?"):
            die("Dibatalkan.")
        if adb_state() == "device":
            info("Reboot ke recovery...")
            adb("reboot", "recovery")
        else:
            warn("Masuk recovery manual: tahan VOLUME UP + POWER.")
        sideload(zipf)
        print("\n   Pilih 'Reboot system now' bila siap.\n")
    ok("Selesai!")


def flash_kernel(folder_arg: str | None):
    d = find_build(folder_arg, ["boot.img"])
    verify_sums(d)
    warn("Kernel ini HANYA untuk phone yang sedang guna ROM dari workspace ini.")
    warn("Kalau bootloop: flash boot.img dari build sebelum ini, atau update-rom dengan zip.")
    if not confirm("Flash boot.img" + (" + dtbo.img" if (d / "dtbo.img").exists() else "") + "?"):
        die("Dibatalkan.")
    to_fastboot()
    for part in ("boot", "dtbo"):
        img = d / f"{part}.img"
        if img.exists():
            info(f"Flash {part}...")
            rc, out = fastboot("flash", part, str(img))
            print(out)
            if rc != 0:
                die(f"Flash {part} gagal.")
    fastboot("reboot")
    ok("Kernel dipasang, phone sedang reboot.")


def device_info():
    s = adb_state()
    if s != "device":
        die("Hidupkan phone, aktifkan USB debugging, dan sambung kabel.")
    props = {
        "Codename": "ro.product.device", "Model": "ro.product.model",
        "Android": "ro.build.version.release", "Build": "ro.build.display.id",
        "Security patch": "ro.build.version.security_patch", "Bootloader unlock": "ro.boot.flash.locked",
    }
    print()
    for k, p in props.items():
        v = adb("shell", "getprop", p)
        if p == "ro.boot.flash.locked":
            v = {"0": "YA (unlocked)", "1": "TIDAK (locked)"}.get(v, v or "?")
        print(f"  {k:18}: {v}")
    print(f"  {'Kernel':18}: {adb('shell', 'uname -r')}")
    lvl = adb("shell", "cat /sys/class/power_supply/battery/capacity")
    print(f"  {'Bateri':18}: {lvl}%")
    print(f"  {'Root':18}: {'YA' if has_root() else 'tidak'}")
    print()

# ---------------------------------------------------------------- main


MENU = """
 ================================================
      LANCELOT TOOL  -  Redmi 9 custom ROM
 ================================================
   1. Backup KRITIKAL  (IMEI, NV, persist)  << buat dulu!
   2. Backup PENUH     (semua kecuali data peribadi)
   3. Restore partition kritikal (bila IMEI/signal hilang)
   ------------------------------------------------
   4. Pasang ROM (bersih, padam data)
   5. Update ROM (data kekal)
   6. Flash kernel sahaja (boot.img + dtbo.img)
   ------------------------------------------------
   7. Info phone
   0. Keluar
"""

ACTIONS = {
    "backup": lambda a: backup(False), "backup-full": lambda a: backup(True),
    "restore": lambda a: restore(),
    "flash-rom": lambda a: flash_rom(a, True), "update-rom": lambda a: flash_rom(a, False),
    "flash-kernel": lambda a: flash_kernel(a), "info": lambda a: device_info(),
}
MENU_MAP = {"1": "backup", "2": "backup-full", "3": "restore", "4": "flash-rom",
            "5": "update-rom", "6": "flash-kernel", "7": "info"}


def main():
    global ADB, FASTBOOT
    ADB, FASTBOOT = platform_tools()
    adb("start-server")
    if len(sys.argv) > 1:
        cmd = sys.argv[1]
        if cmd not in ACTIONS:
            print(__doc__)
            sys.exit(2)
        ACTIONS[cmd](sys.argv[2] if len(sys.argv) > 2 else None)
        pause("Siap. Tekan ENTER untuk keluar...")
        return
    while True:
        print(MENU)
        ch = input("Pilih: ").strip()
        if ch == "0":
            return
        if ch in MENU_MAP:
            try:
                ACTIONS[MENU_MAP[ch]](None)
            except SystemExit:
                pass
            except KeyboardInterrupt:
                warn("Dihentikan.")
            pause()


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        print()
