#!/usr/bin/env python3
"""
Bina CusROM untuk lancelot dengan repack build asas yang sedia ada:
suntik GApps minimum, buang bloat, (pilihan) tukar kernel, pek semula zip.

  build_rom.py --config rom.toml --work WORK --out OUT
               [--gapps MTG_OUT/system] [--kernel Image.gz]

Hasil dalam OUT/:
  CusROM-lancelot-<tarikh>.zip  -> dipasang melalui recovery (adb sideload)
  recovery.img boot.img dtbo.img vbmeta.img  -> untuk lancelot-tool (fastboot/rescue)
  manifest.json SHA256SUMS
"""
import argparse
import hashlib
import json
import os
import re
import shutil
import struct
import subprocess
import sys
import tomllib
import urllib.request
import zipfile
from datetime import datetime, timezone
from pathlib import Path

HERE = Path(__file__).resolve().parent
KPATCHES = ""


def kpatch(name):
    """Tampalan kernel CusRom yang benar-benar masuk (kout/cusrom-patches.txt)."""
    return name in KPATCHES.split()


def sync_profile(prof, before, after):
    """Selaraskan checksum dex dalam profil ART (services.jar.prof) dengan jar yang ditampal.

    odrefresh mengompil services.jar mengikut profil ini. ART mengabaikan data dex yang checksumnya (CRC
    entri zip) berbeza, jadi tanpa penyelarasan semua kaedah panas dalam dex yang ditampal tidak dikompil.
    Indeks profil merujuk jadual ID dex, maka jadual itu mesti sama bait demi bait. Pulang bait profil baharu."""
    b = bytearray(prof)
    if b[:8] != b"pro\0" b"015\0":
        sys.exit(f"profil services.jar: format {bytes(b[:8])!r} tidak dikenali")
    kind, off, size, inflated = struct.unpack_from("<IIII", b, 12)
    if kind != 0 or inflated:
        sys.exit("profil services.jar: bahagian DexFiles tiada di awal")
    count, = struct.unpack_from("<H", b, off)
    p, end, fixed, seen = off + 2, off + size, [], set()
    with zipfile.ZipFile(before) as za, zipfile.ZipFile(after) as zb:
        for _ in range(count):
            crc, types, methods, n = struct.unpack_from("<IIIH", b, p)
            key = bytes(b[p + 14:p + 14 + n]).decode()
            dex = key.partition("!")[2] or "classes.dex"
            seen.add(dex)
            new = zb.getinfo(dex).CRC
            if crc != new:
                da, db = za.read(dex), zb.read(dex)
                if za.getinfo(dex).CRC != crc:
                    sys.exit(f"profil services.jar: {dex} asal pun tidak sepadan")
                # string_ids hingga hujung class_defs: 0x3c = mula string_ids, 0x60/0x64 = class_defs
                lo, (cn, co) = struct.unpack_from("<I", da, 0x3C)[0], struct.unpack_from("<II", da, 0x60)
                if da[0x38:0x68] != db[0x38:0x68] or da[lo:co + 32 * cn] != db[lo:co + 32 * cn]:
                    sys.exit(f"profil services.jar: jadual ID {dex} berubah, profil tidak boleh diselaraskan")
                struct.pack_into("<I", b, p, new)
                fixed.append(dex)
            p += 14 + n
    if p != end:
        sys.exit("profil services.jar: saiz bahagian DexFiles tidak sepadan")
    print(f"   profil services.jar: {len(seen)} dex, checksum diselaraskan: {', '.join(fixed) or 'tiada'}")
    return bytes(b)


API = "https://download.lineageos.org/api/v2/devices/{dev}/builds"
BASE_PARTS = ("product", "system_ext")
APP_DIR = HERE.parent / "app" / "system"


def log(m):
    print(f"\n==> {m}", flush=True)


def run(*cmd):
    print("   $ " + " ".join(map(str, cmd)), flush=True)
    subprocess.run([str(c) for c in cmd], check=True)


def tool(name):
    """Arahan alat repack: romtool (Rust) jika CUSROM_ROMTOOL diberi, jika tidak skrip Python yang setara."""
    rust = os.environ.get("CUSROM_ROMTOOL")
    return [rust, name] if rust else [sys.executable, "-I", HERE / f"{name}.py"]


def same_zip(a, b):
    """Fail sama, atau zip dengan entri dan isi sama (jar: Python memampat semula entri yang Rust salin terus)."""
    if sha256(a) == sha256(b):
        return True
    with zipfile.ZipFile(a) as x, zipfile.ZipFile(b) as y:
        def key(z):
            return [(i.filename, i.compress_type, i.date_time, i.external_attr) for i in z.infolist()]
        return key(x) == key(y) and all(x.read(i) == y.read(j) for i, j in zip(x.infolist(), y.infolist()))


def patch(name, *args):
    """Tampal dex; pulang kod keluar (3 = tidak selamat). Dengan romtool kedua-dua versi dijalankan dan
    hasilnya dibanding, kerana dex LineageOS berubah setiap binaan: jika berbeza, versi Python dipakai."""
    *src, dst = args
    rc = subprocess.run([sys.executable, "-I", HERE / f"{name}.py", *src, dst]).returncode
    rust = os.environ.get("CUSROM_ROMTOOL")
    if rust:
        alt = Path(f"{dst}.rust")
        rrc = subprocess.run([rust, name, *src, alt]).returncode
        same = rrc == rc and (rc != 0 or same_zip(alt, dst))
        alt.unlink(missing_ok=True)
        print(f"   {name}: Rust dan Python sama" if same else
              f"::warning::{name}: hasil Rust ({rrc}) berbeza dari Python ({rc}), versi Python dipakai", flush=True)
    return rc


def sha256(p):
    h = hashlib.sha256()
    with open(p, "rb") as f:
        for c in iter(lambda: f.read(1 << 20), b""):
            h.update(c)
    return h.hexdigest()


def pick_build(dev, want):
    with urllib.request.urlopen(API.format(dev=dev), timeout=60) as r:
        builds = json.load(r)
    for b in builds:
        if want in ("latest", b["date"].replace("-", "")):
            z = next(f for f in b["files"] if f["filename"].endswith(".zip"))
            return b, z
    sys.exit(f"build '{want}' untuk {dev} tak dijumpai")


# Cache muat turun antara build (CI: actions/cache, folder dl-cache). Fail dinamakan ikut sha256,
# jadi fail yang sama tidak dimuat turun semula; fail yang tidak digunakan build ini dibuang.
DL_CACHE = Path(os.environ["CUSROM_DL_CACHE"]) if os.environ.get("CUSROM_DL_CACHE") else None
DL_USED = set()


def download(url, dest, want_sha):
    if dest.exists() and sha256(dest) == want_sha:
        print(f"   (guna semula {dest.name})")
        return
    cached = None
    if DL_CACHE is not None and want_sha:
        DL_CACHE.mkdir(parents=True, exist_ok=True)
        cached = DL_CACHE / f"{want_sha[:16]}-{dest.name}"
        DL_USED.add(cached.name)
        if cached.exists() and sha256(cached) == want_sha:
            print(f"   (dari cache {dest.name})")
            _link(cached, dest)
            return
    run("curl", "-fL", "--retry", "5", "-o", dest, url)
    got = sha256(dest)
    if got != want_sha:
        sys.exit(f"SHA256 tak sepadan untuk {dest.name}: {got}")
    print(f"   SHA256 OK {got}")
    if cached is not None:
        cached.unlink(missing_ok=True)
        _link(dest, cached)


def _link(src, dst):
    """Pautan keras (sistem fail sama, tiada salinan 1 GB); salin jika tidak boleh."""
    dst.unlink(missing_ok=True)
    try:
        os.link(src, dst)
    except OSError:
        shutil.copy(src, dst)


def prune_dl_cache():
    if DL_CACHE is None or not DL_CACHE.is_dir():
        return
    for f in DL_CACHE.iterdir():
        if f.name not in DL_USED:
            print(f"   cache: buang {f.name} (tidak digunakan lagi)")
            f.unlink(missing_ok=True)


ALPHA = os.environ.get("CUSROM_ALPHA") == "1"


def build_rev(stamp):
    """Nombor build hari ini (R1, R2, ...): bilangan release rom-<tarikh>-* sedia ada + 1.
    Tag dibaca dari checkout (fetch-depth 0); tiada git = R1."""
    try:
        tags = subprocess.run(["git", "tag", "-l", f"rom-{stamp}-*"], capture_output=True, text=True,
                              cwd=HERE, check=True).stdout.split()
    except Exception:
        tags = []
    return len(tags) + 1


def alpha_no(tags):
    """Nombor ROM ujian (Alpha 1, 2, ...): keluaran ujian-* sejak ROM rasmi terakhir + 1.
    Tag berakhir dengan nombor larian CI, jadi susunannya tidak bergantung pada tarikh."""
    runs = lambda p: [int(m[1]) for t in tags if (m := re.fullmatch(p + r"-\d{8}-(\d+)", t))]
    last = max(runs("rom"), default=0)
    return sum(r > last for r in runs("ujian")) + 1


def release_tag(stamp):
    run_no = os.environ.get("GITHUB_RUN_NUMBER", "0")
    return f"{'ujian' if ALPHA else 'rom'}-{stamp}-{run_no}"


def ota_keys(work):
    """Kunci tandatangan OTA dari rahsia GitHub CUSROM_OTA_KEY + CUSROM_OTA_CERT (PEM).
    Kunci peribadi TIDAK pernah disimpan dalam repo. Tiada rahsia -> (None, None): zip tidak
    ditandatangani dan kemas kini dari dalam phone dimatikan (pasang guna lancelot-tool)."""
    pem = os.environ.get("CUSROM_OTA_KEY", "").strip()
    crt = os.environ.get("CUSROM_OTA_CERT", "").strip()
    if not (pem and crt):
        return None, None
    k, c = work / "ota.key.pem", work / "ota.x509.pem"
    if not k.exists():
        k.write_text(pem + "\n")
        os.chmod(k, 0o600)
        c.write_text(crt + "\n")
    return k, c


def kuasa_rust(binari, vendor: Path, work: Path):
    """Ganti power HAL C++ dengan HAL Rust. Apa-apa yang tidak dikenali -> HAL C++ kekal; sentiasa tepat satu HAL."""
    from kuasa import tukar
    asal = "android.hardware.power-service.lineage-libperfmgr"
    rc = subprocess.run(["debugfs", "-R", f"cat /etc/init/{asal}.rc", vendor], capture_output=True, text=True).stdout
    st = subprocess.run(["debugfs", "-R", f"ea_get /bin/hw/{asal} security.selinux", vendor], capture_output=True, text=True).stdout
    label = "u:object_r:hal_power_default_exec:s0"
    if not binari or not Path(binari).is_file():
        sys.exit("tuning.powerhal_rust=true tapi --powerhal tiada")
    if Path(binari).read_bytes()[:20][18:20] != b"\xb7\x00":
        sys.exit("--powerhal bukan binari arm64")
    try:
        if label not in st:
            raise ValueError(f"label HAL asal berubah: {st.strip()}")
        baharu = tukar(rc, "/vendor/bin/hw/cusrom-power-service")
        sb = subprocess.run(["dumpe2fs", "-h", vendor], capture_output=True, text=True).stdout
        kosong = int(re.search(r"Free blocks:\s+(\d+)", sb)[1]) * int(re.search(r"Block size:\s+(\d+)", sb)[1])
        if kosong < Path(binari).stat().st_size + (256 << 10):
            raise ValueError(f"ruang vendor tinggal {kosong >> 10} KB")
    except ValueError as e:
        print(f"::warning::Power HAL Rust dilangkau ({e}); HAL C++ kekal", flush=True)
        return False
    for sub, isi, lb in (("bin/hw/cusrom-power-service", Path(binari).read_bytes(), label),
                         (f"etc/init/{asal}.rc", baharu.encode(), "u:object_r:vendor_configs_file:s0")):
        akar = work / f"kuasa-{sub.split('/')[0]}"
        f = akar / sub
        f.parent.mkdir(parents=True, exist_ok=True)
        f.write_bytes(isi)
        run(*tool("ext4inject"), vendor, "--add", akar, "--label", lb)
    run(*tool("ext4inject"), vendor, "--remove", f"bin/hw/{asal}")
    isi = subprocess.run(["debugfs", "-R", "ls -p /bin/hw", vendor], capture_output=True, text=True).stdout
    rc = subprocess.run(["debugfs", "-R", f"cat /etc/init/{asal}.rc", vendor], capture_output=True, text=True).stdout
    if "/cusrom-power-service/" not in isi or f"/{asal}/" in isi or rc != baharu:
        sys.exit("vendor tidak mengandungi tepat satu power HAL")
    print("   Power HAL: Rust (C++ dibuang)")
    return True


def hwc_rust(binari, vendor: Path, work: Path):
    """Modul HWC CusRom (senarai kadar 60/75/90) di hadapan HWC MediaTek, yang kekal tidak disentuh.

    Vendor menetapkan ro.hardware.hwcomposer=mtk_common tetapi tiada fail itu, jadi libhardware jatuh ke
    hwcomposer.mt6768.so. Kita mengisi nama yang kosong itu. Apa-apa yang tidak dikenali -> tidak dipasang."""
    asal, baharu = "hwcomposer.mt6768.so", "hwcomposer.mtk_common.so"
    if not kpatch("0008-cusrom-panel-refresh-rate.patch"):
        return False
    if not binari or not Path(binari).is_file():
        sys.exit("kernel menyokong 75/90 Hz tapi --hwc tiada")
    from kuasa import semak_hwc
    semak_hwc(Path(binari).read_bytes())
    baca = lambda c: subprocess.run(["debugfs", "-R", c, vendor], capture_output=True, text=True).stdout
    isi = baca("ls -p /lib64/hw")
    label = re.search(r"u:object_r:\w+:s0", baca(f"ea_get /lib64/hw/{asal} security.selinux"))
    if (f"/{asal}/" not in isi or f"/{baharu}/" in isi or not label
            or "ro.hardware.hwcomposer=mtk_common" not in baca("cat /build.prop").splitlines()):
        print("::warning::Susunan HWC vendor berubah: 75/90 Hz dilangkau", flush=True)
        return False
    f = work / "hwctree" / "lib64" / "hw" / baharu
    f.parent.mkdir(parents=True, exist_ok=True)
    f.write_bytes(Path(binari).read_bytes())
    run(*tool("ext4inject"), vendor, "--add", work / "hwctree", "--label", label[0])
    if f"/{baharu}/" not in baca("ls -p /lib64/hw"):
        sys.exit("modul HWC tidak masuk ke vendor")
    print(f"   HWC: modul CusRom dipasang ({label[0]})")
    return True


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--config", default=HERE / "rom.toml")
    ap.add_argument("--work", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--gapps", help="folder 'system' hasil build MindTheGapps")
    ap.add_argument("--kernel", help="Image.gz kernel custom")
    ap.add_argument("--apk", help="Assistant.apk (app paparan cas + animasi 0.75x)")
    ap.add_argument("--camera", help="Camera.apk (Kamera CusRom, /product/app/CusCamera)")
    ap.add_argument("--browser", help="Browser.apk (CusRom Browser, /product/app/CusBrowser)")
    ap.add_argument("--hwc", help="libcushwc.so arm64 (hwc/): senarai kadar segar semula 60/75/90 Hz")
    ap.add_argument("--powerhal", help="cusrom-power-service arm64 (power HAL Rust, /vendor/bin/hw)")
    ap.add_argument("--uidex", help="cusrom-sysui.dex (jam skrin kunci CusRom dalam SystemUI)")
    ap.add_argument("--l3dex", help="cusrom-recents.dex (gaya Recents CusRom dalam Launcher3)")
    ap.add_argument("--files", help="Files.apk (pengurus fail CusRom, /product/app/CusFiles)")
    ap.add_argument("--launcher", help="Launcher.apk (skrin utama CusRom, /system/priv-app/CusLauncher)")
    ap.add_argument("--gallery", help="Gallery.apk (Galeri CusRom, /product/app/CusGallery)")
    ap.add_argument("--gpudriver", help="CusRomGpuDriver.apk (pemacu Vulkan PanVK pilihan, gpu/panvk/build.sh)")
    ap.add_argument("--muat", help="libcusmuat.so arm64 (enjin muat turun ROM; tanpanya enjin Java dipakai)")
    ap.add_argument("--sysdex", help="cusrom-services.dex (servis system_server: screenshot 3 jari)")
    ap.add_argument("--overlays", help="folder hasil overlays/build.sh (fon & bentuk ikon)")
    ap.add_argument("--base-zip", help="(ujian) guna zip asas tempatan, langkau muat turun")
    a = ap.parse_args()
    global KPATCHES
    if a.kernel:
        kp = Path(a.kernel).resolve().parent.parent.parent.parent / "cusrom-patches.txt"
        KPATCHES = kp.read_text() if kp.exists() else ""

    cfg = tomllib.loads(Path(a.config).read_text())
    dev = cfg["base"]["device"]
    name = cfg["branding"]["name"]
    work, out = Path(a.work), Path(a.out)
    work.mkdir(parents=True, exist_ok=True)
    out.mkdir(parents=True, exist_ok=True)

    # ---------------------------------------------------------- 1. build asas
    if a.base_zip:
        base_zip, base_info = Path(a.base_zip), {"date": "local", "version": "?", "os_patch_level": "?"}
        zmeta = {"filename": base_zip.name, "sha256": sha256(base_zip)}
    else:
        log("Cari build asas")
        base_info, zmeta = pick_build(dev, cfg["base"]["build"])
        print(f"   {zmeta['filename']}  ({base_info['date']}, patch {zmeta.get('os_patch_level')})")
        base_zip = work / zmeta["filename"]
        download(zmeta["url"], base_zip, zmeta["sha256"])

    profile = cfg.get("tuning", {}).get("profile", "asal")
    pin4 = cfg.get("framework", {}).get("pin4_autoconfirm", False)
    hide_rec = cfg.get("framework", {}).get("hide_screenrecord_chip", False)
    lbl_theme = cfg.get("framework", {}).get("launcher_labels_follow_theme", False)
    EDIT_PARTS = BASE_PARTS + (("vendor",) if profile != "asal" else ()) + ("system",)
    zin = zipfile.ZipFile(base_zip)
    names = zin.namelist()
    names_all = set(names)
    zmeta_meta = dict(l.split("=", 1) for l in zin.read("META-INF/com/android/metadata").decode().splitlines()
                      if "=" in l)
    for p in EDIT_PARTS:
        if f"{p}.new.dat.br" not in names:
            sys.exit(f"{p}.new.dat.br tiada — format zip asas dah berubah, semak manual")

    # ---------------------------------------------------------- 2. buka partition
    imgs = {}
    for p in EDIT_PARTS:
        log(f"Buka {p}")
        zin.extract(f"{p}.new.dat.br", work)
        zin.extract(f"{p}.transfer.list", work)
        run("brotli", "-d", "-f", "-j", work / f"{p}.new.dat.br", "-o", work / f"{p}.new.dat")
        imgs[p] = work / f"{p}.img"
        run(*tool("sdat"), "unpack", work / f"{p}.transfer.list",
            work / f"{p}.new.dat", imgs[p])
        (work / f"{p}.new.dat").unlink()

    # ---------------------------------------------------------- 3. GApps + debloat + props
    gapps_list = []
    if cfg["gapps"]["enabled"]:
        if not a.gapps:
            sys.exit("gapps.enabled=true tapi --gapps tak diberi")
        g = Path(a.gapps)
        for rel in cfg["gapps"]["remove"]:
            shutil.rmtree(g / rel, ignore_errors=True)
        for p in EDIT_PARTS:
            for d in ("priv-app", "app"):
                if (g / p / d).is_dir():
                    gapps_list += sorted(x.name for x in (g / p / d).iterdir())
    props_dir = work / "props" / "etc"
    props_dir.mkdir(parents=True, exist_ok=True)
    cur = subprocess.run(["debugfs", "-R", "cat /etc/build.prop", imgs["product"]],
                         capture_output=True, text=True).stdout
    now = datetime.now(timezone.utc)
    stamp = now.strftime("%Y%m%d")
    build_ts = int(now.timestamp())
    br = cfg["branding"]
    # Nama build: jenama + tarikh + nombor build hari itu (CusRom 20261211 R1); ROM ujian: Alpha 1, 2, ...
    if ALPHA:
        tags = subprocess.run(["git", "tag", "-l"], capture_output=True, text=True, cwd=HERE, check=True).stdout.split()
        rev = f"Alpha {alpha_no(tags)}"
    else:
        rev = f"R{build_rev(stamp)}"
    build = f"{stamp} {rev}"
    disp = f'{br["name"]} {build}'
    log(f"Build: {disp}")
    hz_ok = "vendor" in imgs and cfg["kernel"]["custom"] and bool(a.kernel) and hwc_rust(a.hwc, imgs["vendor"], work)
    extra = {**cfg.get("props", {}), "ro.cusrom.version": stamp, "ro.cusrom.base": zmeta["filename"],
             # Jenama: dipapar di Settings > Tentang phone (mengatasi nilai asal dalam /system)
             "ro.lineage.version": disp,
             "ro.cusrom.build": build,
             "ro.lineage.display.version": disp,
             # nama kernel custom HANYA jika kernel custom benar-benar dipasang (langkah 4);
             # kosong = kernel asal -> Assistant papar versi kernel sebenar (os.version)
             "ro.cusrom.kernel": br.get("kernel", "") if (cfg["kernel"]["custom"] and a.kernel) else "",
             "ro.build.display.id": disp,
             # ciri kernel ProjectSiKucing (Assistant guna untuk papar/aktifkan pilihan berkaitan)
             "ro.cusrom.bypass_charging": "1" if kpatch("0001-cusrom-bypass-boost") else "0",
             # MADV_COLD/PAGEOUT + process_madvise: mampatan app cache Android boleh berfungsi
             "ro.cusrom.kernel_compaction": "1" if kpatch("0001-mm-madv-cold-pageout-process-madvise.patch") else "0",
             # kecerahan lampu suluh (PWM pada pin EN LED191): Assistant papar pilihan tahap
             "ro.cusrom.torch_pwm": "1" if kpatch("0001-cusrom-led191-torch-pwm.patch") else "0",
             # kadar segar semula 75/90 Hz: kernel + modul HWC (hwc/)
             "ro.cusrom.hz": "1" if hz_ok else "0",
             # identiti release GitHub (sama seperti tag): pengemas kini dalam ROM membandingkan ini
             "ro.cusrom.release": release_tag(stamp),
             # masa binaan CusRom (bukan masa binaan asas) -> Updater kenal build lebih baharu
             "ro.build.date.utc": str(build_ts)}
    # Pemacu Vulkan pilihan (PanVK): didaftar sebagai pemacu "production" Android. Hanya app yang
    # dipilih dalam Game Space (updatable_driver_production_opt_in_apps) memakainya; lalai = Mali.
    gpu_ok = bool(a.gpudriver) and Path(a.gpudriver).is_file() and cfg.get("apps", {}).get("cusrom_assistant", False)
    if gpu_ok and "vendor" not in imgs:
        print("   AMARAN: imej vendor tidak dibuka (profil asal) -> nama pemacu tak dapat disemak, PanVK dilangkau")
        gpu_ok = False
    if gpu_ok:
        # Pemuat Vulkan cari vulkan.<ro.hardware.vulkan | ro.board.platform>.so dalam pakej pemacu dan
        # FATAL jika tiada. APK hanya ada vulkan.mt6768.so -> semak prop vendor, langkau jika lain.
        vp = {}
        for f in ("/build.prop", "/default.prop", "/etc/build.prop"):
            for ln in subprocess.run(["debugfs", "-R", f"cat {f}", imgs["vendor"]],
                                     capture_output=True, text=True).stdout.splitlines():
                if "=" in ln and not ln.lstrip().startswith("#"):
                    k, v = ln.split("=", 1)
                    vp.setdefault(k.strip(), v.strip())
        vk = vp.get("ro.hardware.vulkan") or vp.get("ro.board.platform", "")
        log(f"Pemacu PanVK: ro.hardware.vulkan={vp.get('ro.hardware.vulkan', '-')} "
            f"ro.board.platform={vp.get('ro.board.platform', '-')}")
        if vk != "mt6768":
            print(f"   AMARAN: pemuat Vulkan akan cari vulkan.{vk or '?'}.so, APK hanya ada vulkan.mt6768.so"
                  " -> pemacu PanVK dilangkau")
            gpu_ok = False
    if gpu_ok:
        extra["ro.gfx.driver.0"] = "my.cusrom.gpudriver"
    # Cap jari partition product unik setiap build -> PackageManager anggap ini 'upgrade':
    # cache parse pakej dibuang, kebenaran lalai (notifikasi/kamera app CusRom) diberi semula,
    # app dioptimumkan semula. Tanpa ini, update kotor dari build CusRom lain tarikh/asas sama
    # boleh mengekalkan keadaan pakej lama. (Build.FINGERPRINT/Play tidak disentuh.)
    lines = []
    for ln in cur.rstrip("\n").splitlines():
        if ln.startswith("ro.product.build.fingerprint="):
            fp = ln.split("=", 1)[1]
            head, _, tail = fp.rpartition(":")
            pre, _, inc = head.rpartition("/")
            ln = f"ro.product.build.fingerprint={pre}/{inc.split('.cr')[0]}.cr{build_ts}:{tail}"
        lines.append(ln)
    cur = "\n".join(lines)
    (props_dir / "build.prop").write_text(
        cur.rstrip("\n") + "\n\n# CusROM\n" + "".join(f"{k}={v}\n" for k, v in extra.items()))

    for p in BASE_PARTS:
        log(f"Ubah {p}")
        args = [*tool("ext4inject"), imgs[p]]
        rm = cfg["debloat"].get(p, [])
        if rm:
            args += ["--remove", *rm]
        if cfg["gapps"]["enabled"] and (Path(a.gapps) / p).is_dir():
            args += ["--add", Path(a.gapps) / p]
        run(*args)
    run(*tool("ext4inject"), imgs["product"], "--add", work / "props")
    if cfg["gapps"]["enabled"] and "SetupWizard" in gapps_list:
        # Sama seperti pemasang MindTheGapps: buang Provision bila SetupWizard Google ada
        run(*tool("ext4inject"), imgs["system_ext"],
            "--remove", "priv-app/Provision")

    # ---------------------------------------------------------- 3b. app CusRom Assistant
    apps = []
    if cfg.get("apps", {}).get("cusrom_assistant", False):
        if not a.apk or not Path(a.apk).is_file():
            sys.exit("apps.cusrom_assistant=true tapi --apk tiada")
        log("Pasang app CusRom Assistant")
        tree = work / "apptree"
        shutil.rmtree(tree, ignore_errors=True)
        (tree / "priv-app" / "Assistant").mkdir(parents=True)
        shutil.copy(a.apk, tree / "priv-app" / "Assistant" / "Assistant.apk")
        # Launcher CusRom: priv-app untuk kad muzik (MEDIA_CONTENT_CONTROL). Launcher3 kekal: ia memiliki Recents dan gerak isyarat
        if cfg.get("apps", {}).get("cusrom_launcher", False):
            if not a.launcher or not Path(a.launcher).is_file():
                sys.exit("apps.cusrom_launcher=true tapi --launcher tiada")
            (tree / "priv-app" / "CusLauncher").mkdir(parents=True)
            shutil.copy(a.launcher, tree / "priv-app" / "CusLauncher" / "CusLauncher.apk")
        shutil.copytree(APP_DIR / "etc", tree / "etc")
        # Papan kekunci (/product/app): Gboard jika gboard_url diisi, jika tidak HeliBoard.
        # APK prebuilt mungkin simpan .so termampat -> keluarkan ke lib/arm64 (app sistem tidak
        # diekstrak oleh PackageManager).
        def install_kb(name, url, sha, glide):
            f = work / f"{name}.apk"
            download(url, f, sha)
            with zipfile.ZipFile(f) as hz:
                names = hz.namelist()
                if "AndroidManifest.xml" not in names:
                    raise ValueError("bukan APK tunggal (.apkm/.xapk tidak disokong)")
                hd = tree / "app" / name
                (hd / "lib" / "arm64").mkdir(parents=True)
                shutil.copy(f, hd / f"{name}.apk")
                for n in names:
                    if n.startswith("lib/arm64-v8a/") and n.endswith(".so"):
                        (hd / "lib" / "arm64" / Path(n).name).write_bytes(hz.read(n))
            # taip luncur (glide typing) HeliBoard: perpustakaan Google dari MindTheGapps jika ada
            if glide and a.gapps:
                gl = next(Path(a.gapps).rglob("libjni_latinimegoogle.so"), None)
                if gl is not None and "64" in str(gl.parent):
                    shutil.copy(gl, hd / "lib" / "arm64" / gl.name)
                    print(f"   {name}: taip luncur (libjni_latinimegoogle) dipasang")
            apps.append(name)

        kb_cfg = cfg["apps"]
        kb_done = False
        if kb_cfg.get("gboard_url"):
            try:
                install_kb("Gboard", kb_cfg["gboard_url"], kb_cfg["gboard_sha256"], False)
                kb_done = True
            except (SystemExit, Exception) as e:
                print(f"   AMARAN: Gboard gagal ({e}) -> cuba HeliBoard")
                shutil.rmtree(tree / "app", ignore_errors=True)
        if not kb_done and kb_cfg.get("heliboard_url"):
            try:
                install_kb("HeliBoard", kb_cfg["heliboard_url"], kb_cfg["heliboard_sha256"], True)
            except (SystemExit, Exception) as e:
                print(f"   AMARAN: HeliBoard gagal ({e}) -> papan kekunci AOSP kekal")
                shutil.rmtree(tree / "app", ignore_errors=True)
        # Google Go (Gemini Go untuk peranti RAM rendah dihantar melalui Google Go). APK tunggal arm64
        # dari release repo ini, disahkan SHA-256. Gagal: dilangkau, ROM tetap dibina.
        if kb_cfg.get("googlego_url"):
            try:
                install_kb("GoogleGo", kb_cfg["googlego_url"], kb_cfg["googlego_sha256"], False)
            except (SystemExit, Exception) as e:
                print(f"   AMARAN: Google Go gagal ({e}) -> dilangkau")
                shutil.rmtree(tree / "app" / "GoogleGo", ignore_errors=True)
        # Kamera CusRom: dipasang bersama Aperture. Aperture hanya dibuang bila
        # apps.replace_aperture = true (selepas Kamera CusRom disahkan pada peranti).
        cam_cfg = cfg["apps"]
        if cam_cfg.get("cusrom_camera", False):
            if not a.camera or not Path(a.camera).is_file():
                sys.exit("apps.cusrom_camera=true tapi --camera tiada")
            (tree / "app" / "CusCamera").mkdir(parents=True, exist_ok=True)
            shutil.copy(a.camera, tree / "app" / "CusCamera" / "CusCamera.apk")
            apps.append("Kamera")
        stale = []
        if cam_cfg.get("cusrom_camera", False) and cam_cfg.get("replace_aperture", False):
            ls = subprocess.run(["debugfs", "-R", "ls -p /app", imgs["product"]],
                                capture_output=True, text=True).stdout
            found = [n for n in ("Aperture", "ApertureLensLauncher") if f"/{n}/" in ls]
            if "Aperture" not in found:
                sys.exit("replace_aperture=true tapi /product/app/Aperture tiada dalam imej asas")
            stale = [f"app/{n}" for n in found]
            print(f"   Aperture dibuang: {', '.join(stale)}")
        # CusRom Browser: dipasang bersama Jelly. Jelly hanya dibuang bila
        # apps.replace_jelly = true (selepas CusRom Browser disahkan pada peranti).
        if cam_cfg.get("cusrom_browser", False):
            if not a.browser or not Path(a.browser).is_file():
                sys.exit("apps.cusrom_browser=true tapi --browser tiada")
            (tree / "app" / "CusBrowser").mkdir(parents=True, exist_ok=True)
            shutil.copy(a.browser, tree / "app" / "CusBrowser" / "CusBrowser.apk")
            apps.append("Browser")
            if cam_cfg.get("replace_jelly", False):
                ls = subprocess.run(["debugfs", "-R", "ls -p /app", imgs["product"]],
                                    capture_output=True, text=True).stdout
                if "/Jelly/" in ls:
                    stale.append("app/Jelly")
                    print("   Jelly dibuang: app/Jelly")
                else:
                    print("   AMARAN: replace_jelly=true tapi /product/app/Jelly tiada -> dilangkau")
        # Galeri CusRom: dipasang bersama Glimpse. Glimpse hanya dibuang bila
        # apps.replace_glimpse = true (selepas Galeri CusRom disahkan pada peranti).
        if cam_cfg.get("cusrom_gallery", False):
            if not a.gallery or not Path(a.gallery).is_file():
                sys.exit("apps.cusrom_gallery=true tapi --gallery tiada")
            (tree / "app" / "CusGallery").mkdir(parents=True, exist_ok=True)
            shutil.copy(a.gallery, tree / "app" / "CusGallery" / "CusGallery.apk")
            apps.append("Galeri")
            if cam_cfg.get("replace_glimpse", False):
                ls = subprocess.run(["debugfs", "-R", "ls -p /app", imgs["product"]],
                                    capture_output=True, text=True).stdout
                if "/Glimpse/" in ls:
                    stale.append("app/Glimpse")
                    print("   Glimpse dibuang: app/Glimpse")
                else:
                    print("   AMARAN: replace_glimpse=true tapi /product/app/Glimpse tiada -> dilangkau")
        if cam_cfg.get("cusrom_files", False):
            if not a.files or not Path(a.files).is_file():
                sys.exit("apps.cusrom_files=true tapi --files tiada")
            (tree / "app" / "CusFiles").mkdir(parents=True, exist_ok=True)
            shutil.copy(a.files, tree / "app" / "CusFiles" / "CusFiles.apk")
            apps.append("Fail")
        if gpu_ok:
            (tree / "app" / "CusRomGpuDriver").mkdir(parents=True, exist_ok=True)
            shutil.copy(a.gpudriver, tree / "app" / "CusRomGpuDriver" / "CusRomGpuDriver.apk")
            apps.append("PemacuPanVK")
        elif a.gpudriver:
            print("   AMARAN: --gpudriver tiada fail -> pemacu PanVK dilangkau")
        args = [*tool("ext4inject"), imgs["product"], "--add", tree]
        if stale:
            args += ["--remove", *stale]
        run(*args)
        apps.append("Assistant")

    # ---------------------------------------------------------- 3b1. boot animation CusRom
    bootanim_note = "asal"
    if cfg["branding"].get("bootanimation", True):
        log("Boot animation CusRom")
        ba = work / "bootanimation.zip"
        try:
            run(sys.executable, "-I", HERE / "bootanim.py", HERE.parent / "overlays" / "fonts" / "Outfit-VF.ttf", ba)
        except Exception as e:  # boot animation bukan kritikal
            print(f"   AMARAN: boot animation gagal dijana ({e}) -> kekal asal")
            ba = None
        # ext4inject di LUAR try: jika suntikan gagal separuh jalan imej mungkin rosak -> build mesti gagal
        if ba is not None and ba.is_file():
            # ganti di mana sahaja Lineage meletakkannya; jika tiada, letak di /product/media
            placed = False
            for part, d in (("product", "/media"), ("system", "/system/media"), ("system", "/media")):
                if part not in imgs:
                    continue
                ls = subprocess.run(["debugfs", "-R", f"ls -p {d}", imgs[part]], capture_output=True, text=True).stdout
                if "/bootanimation.zip/" in ls:
                    t = work / f"batree_{part}" / d.strip("/")
                    t.mkdir(parents=True, exist_ok=True)
                    shutil.copy(ba, t / "bootanimation.zip")
                    run(*tool("ext4inject"), imgs[part], "--add", work / f"batree_{part}")
                    placed = True
                    print(f"   diganti: {part}:{d}/bootanimation.zip")
            if not placed:
                t = work / "batree_product" / "media"
                t.mkdir(parents=True, exist_ok=True)
                shutil.copy(ba, t / "bootanimation.zip")
                run(*tool("ext4inject"), imgs["product"], "--add", work / "batree_product")
            bootanim_note = "CusRom"

    # ---------------------------------------------------------- 3b2. fon & bentuk ikon (overlay tema)
    if a.overlays and Path(a.overlays, "overlay").is_dir():
        log("Pasang fon & bentuk ikon")
        ov = Path(a.overlays)
        tree = work / "themetree"
        shutil.rmtree(tree, ignore_errors=True)
        shutil.copytree(ov / "overlay", tree / "overlay", ignore=shutil.ignore_patterns("CusRomGesture"))
        shutil.copytree(ov / "fonts", tree / "fonts")
        fc = subprocess.run(["debugfs", "-R", "cat /etc/fonts_customization.xml", imgs["product"]],
                            capture_output=True, text=True).stdout
        if "</fonts-modification>" not in fc:
            fc = '<?xml version="1.0" encoding="utf-8"?>\n<fonts-modification version="1">\n</fonts-modification>\n'
        extra = (ov / "fonts_families.xml").read_text()
        fc = fc.replace("</fonts-modification>", extra + "</fonts-modification>", 1)
        (tree / "etc").mkdir(parents=True)
        (tree / "etc" / "fonts_customization.xml").write_text(fc)
        # Mod PC: ciri tetingkap bebas (freeform) — app & launcher tawarkan tetingkap desktop
        (tree / "etc" / "permissions").mkdir()
        (tree / "etc" / "permissions" / "cusrom-pc.xml").write_text(
            '<?xml version="1.0" encoding="utf-8"?>\n<permissions>\n'
            '    <feature name="android.software.freeform_window_management" />\n</permissions>\n')
        # wallpaper gelap CusRom: pakej untuk pemilih wallpaper + wallpaper lalai (ro.config.wallpaper)
        if (ov / "app" / "CusRomWallpapers").is_dir():
            shutil.copytree(ov / "app", tree / "app")
        if (ov / "wallpaper" / "default.png").is_file():
            (tree / "media" / "wallpaper").mkdir(parents=True)
            shutil.copy(ov / "wallpaper" / "default.png", tree / "media" / "wallpaper" / "cusrom_default.png")
            apps.append("Wallpaper")
        run(*tool("ext4inject"), imgs["product"], "--add", tree)
        apps.append("Fon+BentukIkon")

    # ---------------------------------------------------------- 3c. tuning prestasi (vendor)
    hal_note = "tidak"
    if profile != "asal":
        log(f"Tuning prestasi: {profile}")
        ph = work / "vendortree" / "etc"
        ph.mkdir(parents=True, exist_ok=True)
        orig = work / "powerhint.orig.json"
        orig.write_text(subprocess.run(["debugfs", "-R", "cat /etc/powerhint.json", imgs["vendor"]],
                                       capture_output=True, text=True).stdout)
        # Python yang menulis: fail ini kritikal untuk boot (power HAL berhenti jika ia rosak), Rust hanya disemak.
        run(sys.executable, "-I", HERE / "tuning.py", orig, ph / "powerhint.json", profile)
        if os.environ.get("CUSROM_ROMTOOL"):
            alt = work / "powerhint.rust.json"
            rc = subprocess.run([*tool("tuning"), orig, alt, profile]).returncode
            ok = rc == 0 and alt.read_bytes() == (ph / "powerhint.json").read_bytes()
            print("   tuning: Rust dan Python sama" if ok else
                  f"::warning::tuning: hasil Rust ({rc}) berbeza dari Python, versi Python dipakai", flush=True)
        run(*tool("ext4inject"), imgs["vendor"], "--add", work / "vendortree",
            "--label", "u:object_r:vendor_configs_file:s0")
        if profile == "laju":
            run(*tool("ext4inject"), imgs["product"], "--add", HERE.parent / "app" / "perf")
        if cfg["tuning"].get("powerhal_rust", False) or os.environ.get("CUSROM_POWERHAL_RUST"):
            hal_note = "ya" if kuasa_rust(a.powerhal, imgs["vendor"], work) else "dilangkau"

    # ---------------------------------------------------------- 3c2. sijil OTA dalam /system (RecoverySystem.verifyPackage dalam OtaDownloader)
    ota_key, ota_cert = ota_keys(work)
    if ota_cert is None:
        print("   AMARAN: rahsia CUSROM_OTA_KEY/CERT tiada -> kemas kini dari phone dimatikan untuk build ini")
    simg = imgs["system"]
    if ota_cert is not None:
        log("Sijil OTA CusRom -> /system/etc/security/otacerts.zip")
        croot = "/system/etc/security" if "otacerts.zip" in subprocess.run(
            ["debugfs", "-R", "ls -p /system/etc/security", simg], capture_output=True, text=True).stdout \
            else "/etc/security"
        orig = work / "otacerts.orig.zip"
        run("debugfs", "-R", f"dump {croot}/otacerts.zip {orig}", simg)
        ct = work / "certtree" / croot.strip("/")
        ct.mkdir(parents=True, exist_ok=True)
        with zipfile.ZipFile(orig) as zi, zipfile.ZipFile(ct / "otacerts.zip", "w", zipfile.ZIP_STORED) as zo:
            for n in zi.namelist():
                if n != "cusrom.x509.pem":
                    zo.writestr(n, zi.read(n))
            zo.write(ota_cert, "cusrom.x509.pem")
        run(*tool("ext4inject"), simg, "--add", work / "certtree")

    # ---------------------------------------------------------- 3d. services.jar: PIN 4 digit + servis gerak isyarat
    pin4_note = "tidak"
    gesture_note = "tidak"
    want_gesture = bool(cfg.get("framework", {}).get("three_finger_screenshot", False) and a.sysdex
                        and Path(a.sysdex).is_file() and a.overlays
                        and Path(a.overlays, "overlay", "CusRomGesture").is_dir())
    if pin4 or want_gesture:
        log("Patch services.jar" + (" (PIN 4 digit)" if pin4 else "") + (" (gerak isyarat)" if want_gesture else ""))
        img = imgs["system"]
        root = None
        for cand in ("/system/framework", "/framework"):
            if "services.jar" in subprocess.run(["debugfs", "-R", f"ls -p {cand}", img],
                                                capture_output=True, text=True).stdout:
                root = cand
                break
        if not root:
            print("   AMARAN: services.jar tak dijumpai -> langkau patch services")
        else:
            jt = work / "fwtree" / "framework"
            jt.mkdir(parents=True, exist_ok=True)
            orig = work / "services.orig.jar"
            run("debugfs", "-R", f"dump {root}/services.jar {orig}", img)
            sj = orig
            changed = False
            if pin4:
                pinned = work / "services.pin4.jar"
                rc = patch("dexpatch", orig, pinned)
                if rc != 0:
                    print("   AMARAN: patch PIN tidak selamat untuk build ini -> langkau (ROM tetap dibina)")
                else:
                    sj, changed, pin4_note = pinned, True, "ya"
            if want_gesture:
                # Diagnostik: nama kaedah yang servis gerak isyarat cari (R8 boleh membuangnya)
                with zipfile.ZipFile(sj) as z:
                    blob = b"".join(z.read(n) for n in z.namelist() if n.endswith(".dex"))
                for sym in ("registerPointerEventListener", "registerInputEventListener",
                            "PointerEventDispatcher", "getDefaultDisplayContentLocked"):
                    print(f"   services.jar {sym}: {'ADA' if sym.encode() in blob else 'TIADA'}")
                del blob
                with zipfile.ZipFile(sj) as z:
                    names = set(z.namelist())
                    want_hash = hashlib.sha256(Path(a.sysdex).read_bytes()).hexdigest()
                    dup = any(n.endswith(".dex") and hashlib.sha256(z.read(n)).hexdigest() == want_hash
                              for n in names)
                if "classes.dex" not in names:
                    # dex dibuang (odex sahaja) -> menambah classesN.dex & membuang odex akan bootloop
                    print("   AMARAN: services.jar tiada classes.dex -> langkau gerak isyarat")
                elif dup:
                    print("   services.jar sudah ada servis gerak isyarat")
                else:
                    k = 2
                    while f"classes{k}.dex" in names:
                        k += 1
                    tmp = work / "services.gesture.jar"
                    shutil.copy(sj, tmp)
                    # entri baharu di hujung zip; entri sedia ada (dan tandatangan in-place) tak disentuh
                    with zipfile.ZipFile(tmp, "a", zipfile.ZIP_STORED) as z:
                        z.write(a.sysdex, f"classes{k}.dex")
                    sj, changed, gesture_note = tmp, True, f"ya (classes{k}.dex)"
                    gov = Path(a.overlays, "overlay", "CusRomGesture")
                    gt = work / "gesturetree" / "overlay" / "CusRomGesture"
                    gt.mkdir(parents=True, exist_ok=True)
                    for f in gov.iterdir():
                        shutil.copy(f, gt / f.name)
                    run(*tool("ext4inject"), imgs["product"], "--add", work / "gesturetree")
            if changed:
                shutil.copy(sj, jt / "services.jar")
                prof = work / "services.jar.prof"
                subprocess.run(["debugfs", "-R", f"dump {root}/services.jar.prof {prof}", img], capture_output=True)
                if prof.is_file() and prof.stat().st_size:
                    (jt / "services.jar.prof").write_bytes(sync_profile(prof.read_bytes(), orig, sj))
                else:
                    print("   services.jar tiada profil: odrefresh mengompil penuh")
                prefix = root.rsplit("/framework", 1)[0]  # "/system" atau ""
                # odex/vdex lama tak sepadan dengan jar baru -> buang; ART kompil semula di phone
                stale = [f"{root}/oat/{arch}/services.{ext}" for arch in ("arm64", "arm")
                         for ext in ("odex", "vdex", "art")]
                tree = work / "fwtree"
                if prefix:
                    tree = work / "fwtree_root"
                    (tree / prefix.strip("/")).mkdir(parents=True, exist_ok=True)
                    shutil.move(str(work / "fwtree" / "framework"), str(tree / prefix.strip("/") / "framework"))
                run(*tool("ext4inject"), img, "--add", tree, "--remove", *stale)
                # enjin muat turun Rust: dimuat oleh servis di atas; tanpa fail ini ia memakai enjin Java
                if want_gesture and a.muat and Path(a.muat).is_file():
                    lt = work / "muattree" / prefix.strip("/") / "lib64"
                    lt.mkdir(parents=True, exist_ok=True)
                    shutil.copy(a.muat, lt / "libcusmuat.so")
                    run(*tool("ext4inject"), img, "--add", work / "muattree", "--label", "u:object_r:system_lib_file:s0")
                    print("   enjin muat turun: Rust (libcusmuat.so)")
    if pin4:
        # Settings: tanpa ini, Settings MEMATIKAN auto-confirm setiap kali PIN < 6 digit disimpan
        se = imgs["system_ext"]
        sdir = "/priv-app/Settings"
        if "Settings.apk" in subprocess.run(["debugfs", "-R", f"ls -p {sdir}", se],
                                            capture_output=True, text=True).stdout:
            st = work / "settree" / "priv-app" / "Settings"
            st.mkdir(parents=True, exist_ok=True)
            so = work / "Settings.orig.apk"
            run("debugfs", "-R", f"dump {sdir}/Settings.apk {so}", se)
            rc = patch("dexpatch", "settings", so, st / "Settings.apk")
            so.unlink()
            if rc == 0:
                stale = [f"{sdir}/oat/{a}/Settings.{e}" for a in ("arm64", "arm") for e in ("odex", "vdex", "art")]
                run(*tool("ext4inject"), se, "--add", work / "settree", "--remove", *stale)
                pin4_note += "+settings"
            else:
                print("   AMARAN: patch Settings tidak selamat -> langkau (auto-confirm 4 digit tak akan kekal)")

    rec_note = "tidak"
    jam_note = "tidak"
    jam = cfg.get("framework", {}).get("lock_clock", False) or bool(os.environ.get("CUSROM_LOCK_CLOCK"))
    if jam and not a.uidex:
        sys.exit("framework.lock_clock=true tapi --uidex tiada")
    if hide_rec or jam:
        # SystemUI: jam skrin kunci CusRom, dan cip rakam skrin status bar disembunyikan (island CusRom paparkan rakaman)
        log("Patch SystemUI (sorok cip rakam skrin, jam skrin kunci)")
        se = imgs["system_ext"]
        udir = "/priv-app/SystemUI"
        if "SystemUI.apk" in subprocess.run(["debugfs", "-R", f"ls -p {udir}", se],
                                            capture_output=True, text=True).stdout:
            ut = work / "suitree" / "priv-app" / "SystemUI"
            ut.mkdir(parents=True, exist_ok=True)
            uo = work / "SystemUI.orig.apk"
            run("debugfs", "-R", f"dump {udir}/SystemUI.apk {uo}", se)
            un = ut / "SystemUI.apk"
            chip = hide_rec and patch("sysuipatch", uo, un) == 0
            if jam:
                src = work / "SystemUI.asal.apk"
                shutil.copy(un if chip else uo, src)
                rc = subprocess.run([sys.executable, "-I", HERE / "gantikelas.py", "sysui", src, a.uidex, un]).returncode
                if rc not in (0, 3):        # 3 = SystemUI tidak seperti dijangka; selain itu alat kita sendiri rosak
                    sys.exit(f"gantikelas.py gagal ({rc})")
                jam = rc == 0
                jam_note = "ya" if jam else "dilangkau: SystemUI tidak sepadan"
                src.unlink()
                if not jam:
                    print("::warning::jam skrin kunci CusRom tidak dipasang; jam Android kekal")
                    if chip:
                        chip = patch("sysuipatch", uo, un) == 0
            uo.unlink()
            if hide_rec and not chip:
                print("   AMARAN: patch SystemUI tidak selamat -> langkau (cip rakam skrin Android kekal)")
            if chip or jam:
                # odex/vdex lama tak sepadan -> buang; BootDexopt (sysservice) kompil semula selepas boot
                stale = [f"{udir}/oat/{a}/SystemUI.{e}" for a in ("arm64", "arm") for e in ("odex", "vdex", "art")]
                run(*tool("ext4inject"), se, "--add", work / "suitree", "--remove", *stale)
                rec_note = "ya" if chip else "tidak"
            else:
                shutil.rmtree(work / "suitree")
        else:
            print("   AMARAN: SystemUI.apk tak dijumpai -> langkau patch cip rakam skrin")

    recents = cfg.get("framework", {}).get("recents_styles", False) or bool(os.environ.get("CUSROM_RECENTS"))
    recents_note, rumah_note = "tidak", "kekal"
    if recents and not a.l3dex:
        sys.exit("framework.recents_styles=true tapi --l3dex tiada")
    if lbl_theme or recents or cfg.get("apps", {}).get("cusrom_launcher", False):
        # Launcher3: gaya Recents CusRom, dan warna label home ikut tema sistem (cerah = hitam, gelap = putih), bukan wallpaper
        log("Patch Launcher3 (label home ikut tema sistem, gaya Recents)")
        found = None
        for part in ("system_ext", "product", "system"):
            for d in ("/priv-app/Launcher3QuickStep", "/system/priv-app/Launcher3QuickStep",
                      "/system_ext/priv-app/Launcher3QuickStep"):
                if part not in imgs:
                    continue
                if "Launcher3QuickStep.apk" in subprocess.run(["debugfs", "-R", f"ls -p {d}", imgs[part]],
                                                             capture_output=True, text=True).stdout:
                    found = (part, d)
                    break
            if found:
                break
        if found:
            part, ldir = found
            lt = work / "l3tree" / ldir.strip("/")
            lt.mkdir(parents=True, exist_ok=True)
            lo = work / "Launcher3QuickStep.orig.apk"
            run("debugfs", "-R", f"dump {ldir}/Launcher3QuickStep.apk {lo}", imgs[part])
            l3 = lt / "Launcher3QuickStep.apk"
            done = label = lbl_theme and patch("launcherpatch", lo, l3) == 0
            if recents:
                src = work / "Launcher3.asal.apk"
                shutil.copy(l3 if label else lo, src)
                rc = subprocess.run([sys.executable, "-I", HERE / "gantikelas.py", "recents", src, a.l3dex, l3]).returncode
                if rc not in (0, 3):
                    sys.exit(f"gantikelas.py gagal ({rc})")
                recents_note = "ya" if rc == 0 else "dilangkau: launcher tidak sepadan"
                if rc == 0:
                    done = True
                elif label:
                    shutil.copy(src, l3)
                # launcher CusRom jadi lalai: Launcher3 memakai paparan Recents sandaran, yang perlukan gaya yang sama
                for t, d in (("recents_w", "w"), ("recents_a", "a")) if rc == 0 else ():
                    shutil.copy(l3, src)
                    x = subprocess.run([sys.executable, "-I", HERE / "gantikelas.py", t, src, Path(a.l3dex).with_name(f"cusrom-recents-{d}.dex"), l3]).returncode
                    if x not in (0, 3):
                        sys.exit(f"gantikelas.py gagal ({x})")
                    if x:
                        shutil.copy(src, l3)
                        print(f"::warning::{t}: Recents dengan launcher lain memakai rupa Android")
                src.unlink()
            if cfg.get("apps", {}).get("cusrom_launcher", False):
                # Launcher3 kekal untuk Recents dan gerak isyarat sahaja: bukan lagi pilihan skrin utama
                src = work / "Launcher3.asal.apk"
                shutil.copy(l3 if done else lo, src)
                rc = subprocess.run([sys.executable, "-I", HERE / "bukanrumah.py", src, l3]).returncode
                if rc not in (0, 3):
                    sys.exit(f"bukanrumah.py gagal ({rc})")
                rumah_note = "dibuang" if rc == 0 else "kekal: manifest tidak dikenali"
                if rc == 0:
                    done = True
                else:
                    if done:
                        shutil.copy(src, l3)
                    print("::warning::skrin utama Trebuchet kekal sebagai pilihan")
                src.unlink()
            if lbl_theme and not label:
                print("::warning::patch label Launcher3 tidak selamat -> langkau (label ikut wallpaper)")
            lo.unlink()
            if done:
                stale = [f"{ldir}/oat/{a}/Launcher3QuickStep.{e}" for a in ("arm64", "arm")
                         for e in ("odex", "vdex", "art")]
                run(*tool("ext4inject"), imgs[part], "--add", work / "l3tree",
                    "--remove", *stale)
            else:
                shutil.rmtree(work / "l3tree")
        else:
            print("   AMARAN: Launcher3QuickStep.apk tak dijumpai -> langkau patch label")

    # ---------------------------------------------------------- 4. kernel + vbmeta
    for f in ("boot.img", "vbmeta.img", "recovery.img", "dtbo.img"):
        if f not in names_all:
            sys.exit(f"{f} tiada dalam zip asas — format zip asas dah berubah, semak manual")
        zin.extract(f, work)
    # simpan boot & vbmeta ASAL — lancelot-tool guna sebagai jalan keluar jika kernel custom bermasalah
    shutil.copy(work / "boot.img", out / "boot-stock.img")
    shutil.copy(work / "vbmeta.img", out / "vbmeta-stock.img")
    kernel_note = "asal"
    if cfg["kernel"]["custom"] and a.kernel:
        log("Pasang kernel custom")
        run(*tool("bootimg"), "replace-kernel", work / "boot.img", a.kernel,
            work / "boot.new.img")
        os.replace(work / "boot.new.img", work / "boot.img")
        run(*tool("bootimg"), "vbmeta-flags", work / "vbmeta.img",
            work / "vbmeta.new.img", "--disable-verification")
        os.replace(work / "vbmeta.new.img", work / "vbmeta.img")
        cipf = Path(a.kernel).parent.parent.parent.parent / "cip.txt"   # kout/cip.txt
        cip = cipf.read_text().strip() if cipf.is_file() else ""
        kernel_note = f'{cfg["branding"].get("kernel", "custom")}' + (f" (CIP{cip})" if cip else "")
    elif cfg["kernel"]["custom"]:
        print("   AMARAN: kernel.custom=true tapi --kernel tiada -> guna kernel asal")

    # ---------------------------------------------------------- 5. pek semula
    for p in EDIT_PARTS:
        log(f"Pek semula {p}")
        run(*tool("sdat"), "pack", imgs[p], work / p)
        imgs[p].unlink()
        run("brotli", "-q", "6", "-f", "-j", work / f"{p}.new.dat", "-o", work / f"{p}.new.dat.br")

    log("Bina zip ROM")
    # nama unik setiap build (dulu dua build sehari berkongsi nama fail yang sama)
    zname = f"{name}-{dev}-{stamp}-{rev.replace(" ", "")}.zip"
    replaced = {f"{p}.new.dat.br": work / f"{p}.new.dat.br" for p in EDIT_PARTS}
    replaced |= {f"{p}.transfer.list": work / f"{p}.transfer.list" for p in EDIT_PARTS}
    replaced |= {"boot.img": work / "boot.img", "vbmeta.img": work / "vbmeta.img"}
    # recovery: JANGAN ubah. Recovery bukan A/B disahkan oleh bootloader melalui AVB footer di
    # hujung imej; imej yang diubah (tanpa footer sah) membuat LK panic -> bootloop tanpa jalan ke
    # fastboot (rom-20261207-12/13). Recovery Lineage asal dipasang semula setiap OTA supaya phone
    # yang sudah menerima recovery rosak dibaiki. Zip CusRom: recovery tanya "install anyway?".
    rec = (work / "recovery.img").read_bytes()
    if rec[-64:-60] != b"AVBf":
        sys.exit("recovery.img tiada AVB footer — bootloader tidak akan dapat memuatkannya")
    banner = (f'ui_print("==============================");\n'
              f'ui_print("  {name} untuk Redmi 9 ({dev})");\n'
              f'ui_print("  {build} | kernel {kernel_note}");\n'
              f'ui_print("==============================");\n')
    with zipfile.ZipFile(out / zname, "w", allowZip64=True) as zo:
        for info in zin.infolist():
            n = info.filename
            # META-INF/com/android/metadata WAJIB kekal: recovery baca device/jenis OTA dari situ.
            # Tandatangan asal (dalam komen zip) memang hilang -> recovery akan tanya
            # "Signature verification failed, install anyway?" -> pilih Yes.
            ni =zipfile.ZipInfo(n, date_time=info.date_time)
            ni.compress_type = info.compress_type
            ni.external_attr = info.external_attr
            if n in replaced:
                with open(replaced[n], "rb") as src, zo.open(ni, "w", force_zip64=True) as dst:
                    shutil.copyfileobj(src, dst, 1 << 22)
            elif n == "META-INF/com/google/android/updater-script":
                s = zin.read(n).decode()
                dt = 'package_extract_file("dtbo.img", "/dev/block/by-name/dtbo");\n'
                if "recovery.img" in zin.namelist() and dt in s:
                    # pulihkan recovery Lineage ASAL (dengan AVB footer) pada setiap kemas kini
                    s = s.replace(dt, dt + 'package_extract_file("recovery.img", "/dev/block/by-name/recovery");\n', 1)
                zo.writestr(ni, banner + s)
            else:
                with zin.open(info) as src, zo.open(ni, "w", force_zip64=True) as dst:
                    shutil.copyfileobj(src, dst, 1 << 22)

    if ota_key is not None:
        log("Tandatangan zip (OTA dari dalam ROM)")
        run(*tool("signzip"), "sign", out / zname, work / "signed.zip", ota_key, ota_cert)
        run(*tool("signzip"), "verify", work / "signed.zip", ota_cert)
        os.replace(work / "signed.zip", out / zname)

    for f in ("boot.img", "vbmeta.img", "recovery.img", "dtbo.img"):
        shutil.copy(work / f, out / f)

    log("Manifest & checksum")
    files = {f.name: {"sha256": sha256(f), "size": f.stat().st_size}
             for f in sorted(out.iterdir()) if f.suffix in (".zip", ".img")}
    manifest = {
        "name": name, "device": dev, "version": stamp, "zip": zname,
        "build": build, "build_name": disp,
        "base": {"file": zmeta["filename"], "sha256": zmeta["sha256"], "date": base_info["date"]},
        "android": 17, "kernel": kernel_note, "gapps": sorted(set(gapps_list)),
        "removed": {p: cfg["debloat"].get(p, []) for p in BASE_PARTS},
        "pin4_autoconfirm": pin4_note,
        "hide_screenrecord_chip": rec_note,
        "lock_clock": jam_note,
        "powerhal_rust": hal_note,
        "recents_styles": recents_note,
        "trebuchet_home": rumah_note,
        "three_finger_screenshot": gesture_note,
        "kernel_patches": KPATCHES.split() if KPATCHES else [],
        "bootanimation": bootanim_note,
        "tuning": profile, "apps": apps,
        "required_firmware": "MIUI 13 (Android 12)", "files": files,
        "release": release_tag(stamp), "ota_signed": ota_key is not None, "datetime": build_ts,
        "sdk": int(zmeta_meta.get("post-sdk-level", 0) or 0),
        "spl": zmeta_meta.get("post-security-patch-level", ""),
    }
    (out / "manifest.json").write_text(json.dumps(manifest, indent=2))
    (out / "SHA256SUMS").write_text("".join(f"{v['sha256']}  {k}\n" for k, v in files.items()))
    print(json.dumps(manifest, indent=2))
    print(f"\nSIAP: {out / zname}")


if __name__ == "__main__":
    main()
    prune_dl_cache()
