"""Profil ART services.jar mesti mengikut dex yang ditampal: python3 repack/tests/test_profile.py"""
import struct
import sys
import tempfile
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import build_rom  # noqa: E402


def dex(code, table=b"T" * 32):
    """Pengepala minimum: string_ids di 0x70, satu class_def selepasnya, kod selepas jadual."""
    b = bytearray(0x70) + table + b"C" * 32 + code
    struct.pack_into("<I", b, 0x3C, 0x70)
    struct.pack_into("<II", b, 0x60, 1, 0x70 + len(table))
    return bytes(b)


def jar(path, *dexes):
    with zipfile.ZipFile(path, "w") as z:
        for i, d in enumerate(dexes):
            z.writestr("classes.dex" if i == 0 else f"classes{i + 1}.dex", d)
    with zipfile.ZipFile(path) as z:
        return [i.CRC for i in z.infolist()]


def profile(crcs):
    body = struct.pack("<H", len(crcs))
    for i, c in enumerate(crcs):
        key = b"services.jar" + (b"" if i == 0 else f"!classes{i + 1}.dex".encode())
        body += struct.pack("<IIIH", c, 7, 9, len(key)) + key
    return b"pro\0" b"015\0" + struct.pack("<I", 2) + struct.pack("<IIII", 0, 44, len(body), 0) \
        + struct.pack("<IIII", 3, 44 + len(body), 5, 0) + body + b"METHO"


def fails(*a):
    try:
        build_rom.sync_profile(*a)
    except SystemExit:
        return True
    return False


with tempfile.TemporaryDirectory() as t:
    a, b, c = (Path(t, n) for n in ("a.jar", "b.jar", "c.jar"))
    ca = jar(a, dex(b"satu"), dex(b"dua!"), dex(b"tiga"))
    cb = jar(b, dex(b"satu"), dex(b"DUA!"), dex(b"tiga"), dex(b"servis CusRom"))
    p = profile(ca)
    assert build_rom.sync_profile(p, a, a) == p
    assert build_rom.sync_profile(p, a, b) == profile(cb[:3])
    jar(c, dex(b"satu"), dex(b"dua!", b"U" * 32), dex(b"tiga"))
    assert fails(p, a, c), "jadual ID berubah mesti ditolak"
    assert fails(profile([1, 2, 3]), a, b), "profil untuk jar lain mesti ditolak"
    assert fails(b"pro\0" b"016\0" + p[8:], a, b), "versi lain mesti ditolak"
print("ok")
