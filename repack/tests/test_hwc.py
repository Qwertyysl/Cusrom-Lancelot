#!/usr/bin/env python3
"""Modul HWC masuk ke imej vendor dengan label betul; vendor yang tidak dikenali dan modul rosak ditolak."""
import re
import subprocess
import sys
import tempfile
from pathlib import Path

H = Path(__file__).resolve().parent
sys.path.insert(0, str(H.parent))
import build_rom  # noqa: E402

LABEL = "u:object_r:vendor_hal_file:s0"
sh = lambda *a: subprocess.run([str(x) for x in a], check=True, capture_output=True, text=True).stdout


def modul(d, nama, *lagi):
    """ELF hos dengan nombor mesin arm64: semakan hanya membaca bentuk fail."""
    c = d / "m.c"
    c.write_text("int HMI = 1;\n")
    sh("cc", "-shared", "-fPIC", "-nostdlib", "-o", d / nama, c, *lagi)
    b = bytearray((d / nama).read_bytes())
    b[18:20] = b"\xb7\x00"
    (d / nama).write_bytes(b)
    return d / nama


def vendor(d, prop="ro.hardware.hwcomposer=mtk_common\n", ada=False):
    akar = d / "v"
    (akar / "lib64/hw").mkdir(parents=True, exist_ok=True)
    (akar / "build.prop").write_text("a=1\n" + prop)
    (akar / "lib64/hw/hwcomposer.mt6768.so").write_bytes(b"asal" * 9000)
    kedua = akar / "lib64/hw/hwcomposer.mtk_common.so"
    kedua.write_bytes(b"x") if ada else kedua.unlink(missing_ok=True)
    img = d / "vendor.img"
    img.unlink(missing_ok=True)
    sh("mkfs.ext4", "-q", "-O", "^has_journal,^metadata_csum", "-d", akar, img, "16M")
    for f in ("/lib64/hw/hwcomposer.mt6768.so", "/lib64/hw"):
        sh("debugfs", "-w", "-R", f"ea_set {f} security.selinux {LABEL}", img)
    return img


def ditolak(f, *a):
    try:
        f(*a)
    except SystemExit:
        return True
    return False


with tempfile.TemporaryDirectory() as t:
    d = Path(t)
    baik, asing = modul(d, "baik.so"), modul(d, "asing.so", "-Wl,-soname,x", "-Wl,--no-as-needed", "-lm")
    build_rom.KPATCHES = ""
    assert build_rom.hwc_rust(baik, vendor(d), d) is False            # kernel tanpa sokongan
    build_rom.KPATCHES = "0008-cusrom-panel-refresh-rate.patch"
    assert ditolak(build_rom.hwc_rust, None, vendor(d), d)            # kernel ada, modul tiada
    assert ditolak(build_rom.hwc_rust, asing, vendor(d), d)           # pustaka yang tiada pada telefon
    assert build_rom.hwc_rust(baik, vendor(d, "x=1\n"), d) is False   # vendor berubah
    assert build_rom.hwc_rust(baik, vendor(d, ada=True), d) is False  # nama sudah diguna
    v = vendor(d)
    assert build_rom.hwc_rust(baik, v, d) is True
    sh("debugfs", "-R", f"dump /lib64/hw/hwcomposer.mtk_common.so {d}/keluar", v)
    assert (d / "keluar").read_bytes() == baik.read_bytes()
    label = sh("debugfs", "-R", "ea_get /lib64/hw/hwcomposer.mtk_common.so security.selinux", v)
    assert LABEL in label, label
    st = sh("debugfs", "-R", "stat /lib64/hw/hwcomposer.mtk_common.so", v)
    assert re.search(r"Mode:\s+0644", st) and re.search(r"User:\s+0\s+Group:\s+0", st), st
    sh("e2fsck", "-fn", v)
print("hwc_rust: LULUS")
