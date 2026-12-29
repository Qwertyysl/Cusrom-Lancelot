#!/usr/bin/env python3
"""Launcher3 kekal sebagai enjin Recents dan gerak isyarat, tetapi bukan lagi pilihan skrin utama.

Android hanya menerima skrin utama (peranan HOME, pemilih, butang Home) daripada activity yang ada category DEFAULT.
Category itu dibuang daripada penapis HOME QuickstepLauncher dengan menunjukkannya semula ke "HOME" yang sudah ada di situ;
HOME sendiri kekal kerana Recents mencari activity utamanya sendiri dengan nama pakej.

Guna: bukanrumah.py <apk asal> <apk hasil>. Kod keluar 3 = manifest tidak dikenali, APK tidak ditulis.
"""
import io
import struct
import sys
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from gantikelas import MAGIC, Unsafe, _central_entries, local  # noqa: E402

M, KELAS = "AndroidManifest.xml", "com.android.launcher3.uioverrides.QuickstepLauncher"
C = "android.intent.category."


def teks(b, o):
    n, _, bendera, mula, _ = struct.unpack_from("<5I", b, o + 8)
    r = []
    for i in range(n):
        p = o + mula + struct.unpack_from("<I", b, o + 28 + 4 * i)[0]
        if bendera & 256:
            p += 2 if b[p] & 128 else 1
            n8, p = (((b[p] & 127) << 8 | b[p + 1]), p + 2) if b[p] & 128 else (b[p], p + 1)
            r.append(b[p:p + n8].decode("utf-8", "replace"))
        else:
            n16 = struct.unpack_from("<H", b, p)[0]
            r.append(b[p + 2:p + 2 + 2 * n16].decode("utf-16-le", "replace"))
    return r


def penapis(b):
    """[(nama activity, {category: offset atribut nama})] bagi setiap intent-filter activity."""
    s, o, akt, kini, r = teks(b, 8), 8, None, None, []
    while o < len(b):
        jenis, _, z = struct.unpack_from("<HHI", b, o)
        if z < 8:
            raise Unsafe("manifest rosak")
        if jenis in (0x102, 0x103):
            tag = s[struct.unpack_from("<I", b, o + 20)[0]]
        if jenis == 0x102:
            mula, saiz, n = struct.unpack_from("<HHH", b, o + 24)
            nama = next(((o + 16 + mula + i * saiz) for i in range(n)
                         if s[struct.unpack_from("<I", b, o + 16 + mula + i * saiz + 4)[0]] == "name"), None)
            nilai = s[struct.unpack_from("<I", b, nama + 16)[0]] if nama and b[nama + 15] == 3 else None
            if tag == "activity":
                akt = nilai
            elif tag == "intent-filter" and akt:
                kini = {}
                r.append((akt, kini))
            elif tag == "category" and kini is not None:
                kini[nilai] = nama
        elif jenis == 0x103:
            if tag == "activity":
                akt = None
            elif tag == "intent-filter":
                kini = None
        o += z
    return r


def tampal(b):
    kena = [c for a, c in penapis(b) if a == KELAS and C + "HOME" in c and C + "DEFAULT" in c]
    if len(kena) != 1:
        raise Unsafe(f"{len(kena)} penapis HOME dalam QuickstepLauncher")
    dari, ke, x = kena[0][C + "HOME"], kena[0][C + "DEFAULT"], bytearray(b)
    x[ke + 8:ke + 20] = b[dari + 8:dari + 20]                       # nilai mentah dan nilai berjenis
    if any(a == KELAS and C + "HOME" in c and C + "DEFAULT" in c for a, c in penapis(bytes(x))):
        raise Unsafe("category DEFAULT masih ada")
    return bytes(x)


def main(src, dst):
    buf = Path(src).read_bytes()
    try:
        zin = zipfile.ZipFile(io.BytesIO(buf))
        baharu = tampal(zin.read(M))
        eocd = buf.rfind(b"PK\x05\x06")
        size, cd = struct.unpack_from("<II", buf, eocd + 12)
        if buf[cd - 16:cd] != MAGIC:
            raise Unsafe("tiada blok tandatangan")
        sig = cd - struct.unpack_from("<Q", buf, cd - 24)[0] - 8
        if not 0 < sig < cd:
            raise Unsafe("blok tandatangan rosak")
        b, crc = local(M, baharu, sig)
        b += b"\0" * (-len(b) % 4096)                               # blok tandatangan kekal sejajar
        cdir, p = bytearray(buf[cd:cd + size]), _central_entries(buf)[M] - cd
        struct.pack_into("<HH", cdir, p + 8, 0, 0)
        struct.pack_into("<III", cdir, p + 16, crc, len(baharu), len(baharu))
        struct.pack_into("<I", cdir, p + 42, sig)
        end = bytearray(buf[eocd:])
        struct.pack_into("<I", end, 16, cd + len(b))
        out = buf[:sig] + b + buf[sig:cd] + bytes(cdir) + bytes(end)
        z = zipfile.ZipFile(io.BytesIO(out))
        if z.testzip() is not None or z.namelist() != zin.namelist() or any(
                z.read(i) != (baharu if i == M else zin.read(i)) for i in zin.namelist()):
            raise Unsafe("semakan zip gagal")
    except (Unsafe, struct.error, IndexError, ValueError, KeyError, zipfile.BadZipFile) as e:
        print(f"[bukanrumah] BATAL: {e}")
        return 3
    Path(dst).write_bytes(out)
    print("[bukanrumah] OK: Launcher3 bukan lagi pilihan skrin utama")
    return 0


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    sys.exit(main(*sys.argv[1:]))
