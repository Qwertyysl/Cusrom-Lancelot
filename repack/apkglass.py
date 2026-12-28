#!/usr/bin/env python3
"""Latar kaca app LineageOS: apkglass.py <launcher|galeri|sysui> <app.apk> <dex kita> <out.apk>

- launcher: ScrimView dalam res/layout/launcher.xml -> kelas kita (laci app, Recents)
- sysui: ScrimView dalam res/layout/super_notification_shade.xml -> kelas kita (jam kaca skrin kunci)
- galeri: CoreComponentFactory dalam AndroidManifest.xml -> kilang kita (Glimpse)
- nama baharu sama panjang, jadi XML binari kekal sah; dex kita ditambah sebagai classesN.dex berikutnya

Entri baharu diletak selepas entri sedia ada dan SEBELUM blok tandatangan, jadi sijil APK masih boleh dibaca
(app di partition sistem: PackageManager membaca sijil sahaja). Data lain tidak berubah satu bait pun.
Kod keluar 3 = APK tidak seperti dijangka, fail asal patut dipakai."""
import io
import struct
import sys
import zipfile
import zlib
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from dexpatch import _central_entries  # noqa: E402

TARGETS = {
    "launcher": ("res/layout/launcher.xml", "com.android.launcher3.views.ScrimView",
                 "my.cusrom.glass.launcher.ScrimInGlass"),
    "galeri": ("AndroidManifest.xml", "androidx.core.app.CoreComponentFactory",
               "my.cusrom.glass.app.GlassComponentFact"),
    "sysui": ("res/layout/super_notification_shade.xml", "com.android.systemui.scrim.ScrimView",
              "my.cusrom.glass.sysui.ScrimGlassView"),
}
MAGIC = b"APK Sig Block 42"
assert all(len(o) == len(n) for _, o, n in TARGETS.values())


class Unsafe(Exception):
    pass


def local(name, data, pos):
    """Entri 'stored' sejajar 4 bait; pulang (bait, crc)."""
    n, crc = name.encode(), zlib.crc32(data) & 0xFFFFFFFF
    pad = -(pos + 30 + len(n)) % 4
    return (struct.pack("<IHHHHHIIIHH", 0x04034B50, 10, 0, 0, 0, 0x3A21, crc, len(data), len(data), len(n), pad)
            + n + b"\0" * pad + data), crc


def swap(xml, old, new):
    """Tukar satu rentetan dalam kolam rentetan XML binari (UTF-8 atau UTF-16)."""
    hits = [(e, xml.count(old.encode(e))) for e in ("utf-8", "utf-16-le")]
    if sum(n for _, n in hits) != 1:
        raise Unsafe(f"{old} dijangka 1 kali, jumpa {[n for _, n in hits]}")
    e = next(e for e, n in hits if n)
    return xml.replace(old.encode(e), new.encode(e))


def build(buf, dex, target):
    LAYOUT, OLD, NEW = TARGETS[target]
    ours, CLS = NEW.replace(".", "/").encode(), f"L{OLD.replace('.', '/')};".encode()
    zin = zipfile.ZipFile(io.BytesIO(buf))
    names = zin.namelist()
    if dex[:4] != b"dex\n" or ours not in dex:
        raise Unsafe("dex kita tidak sah")
    if LAYOUT not in names:
        raise Unsafe(f"{LAYOUT} tiada")
    xml = swap(zin.read(LAYOUT), OLD, NEW)
    n = 1
    while f"classes{n if n > 1 else ''}.dex" in names:
        d = zin.read(f"classes{n if n > 1 else ''}.dex")
        if ours in d:
            raise Unsafe("sudah ditampal")
        n += 1
    if n == 1:
        raise Unsafe("tiada classes.dex")
    if not any(CLS in zin.read(f"classes{i if i > 1 else ''}.dex") for i in range(1, n)):
        raise Unsafe(f"kelas {OLD} tiada dalam dex")

    eocd = buf.rfind(b"PK\x05\x06")
    count, size, cd = struct.unpack_from("<HII", buf, eocd + 10)
    if buf[cd - 16:cd] != MAGIC:
        raise Unsafe("tiada blok tandatangan")
    sig = cd - struct.unpack_from("<Q", buf, cd - 24)[0] - 8
    if not 0 < sig < cd:
        raise Unsafe("blok tandatangan rosak")

    add, ent = b"", {}
    dexname = f"classes{n}.dex"
    for name, data in ((LAYOUT, xml), (dexname, dex)):
        at = sig + len(add)
        b, crc = local(name, data, at)
        ent[name] = (at, crc, len(data))
        add += b
    # blok tandatangan mesti kekal sejajar seperti asal (4096 untuk v2)
    add += b"\0" * (-len(add) % 4096)

    cdir = bytearray(buf[cd:cd + size])
    at, crc, ln = ent[LAYOUT]
    p = _central_entries(buf)[LAYOUT] - cd
    struct.pack_into("<HH", cdir, p + 8, 0, 0)                     # flag, kaedah = stored
    struct.pack_into("<III", cdir, p + 16, crc, ln, ln)
    struct.pack_into("<I", cdir, p + 42, at)
    at, crc, ln = ent[dexname]
    nm = dexname.encode()
    cdir += struct.pack("<IHHHHHHIIIHHHHHII", 0x02014B50, 10, 10, 0, 0, 0, 0x3A21, crc, ln, ln, len(nm), 0, 0, 0, 0,
                        0, at) + nm
    end = bytearray(buf[eocd:])
    struct.pack_into("<HHII", end, 8, count + 1, count + 1, len(cdir), cd + len(add))
    return buf[:sig] + add + buf[sig:cd] + bytes(cdir) + bytes(end), dexname


def check(old, new, dexname, dex, target):
    LAYOUT, OLD, NEW = TARGETS[target]
    a, b = zipfile.ZipFile(io.BytesIO(old)), zipfile.ZipFile(io.BytesIO(new))
    if b.testzip() is not None or set(b.namelist()) != set(a.namelist()) | {dexname}:
        raise Unsafe("semakan zip gagal")
    for i in a.namelist():
        want = swap(a.read(i), OLD, NEW) if i == LAYOUT else a.read(i)
        if b.read(i) != want:
            raise Unsafe(f"{i} berubah")
    if b.read(dexname) != dex:
        raise Unsafe("dex tidak sama")


def main(target, src, dexfile, dst):
    old, dex = Path(src).read_bytes(), Path(dexfile).read_bytes()
    try:
        new, name = build(old, dex, target)
        check(old, new, name, dex, target)
    except (Unsafe, struct.error, ValueError, KeyError, zipfile.BadZipFile) as e:
        print(f"[apkglass] BATAL {target}: {e}")
        return 3
    Path(dst).write_bytes(new)
    print(f"[apkglass] OK {target}: {name} ditambah, {TARGETS[target][0]} ditukar")
    return 0


if __name__ == "__main__":
    if len(sys.argv) != 5 or sys.argv[1] not in TARGETS:
        sys.exit(__doc__)
    sys.exit(main(*sys.argv[1:]))
