#!/usr/bin/env python3
"""
Warna label ikon home ikut tema sistem, bukan wallpaper.

Launcher3 (Themes.getActivityThemeRes) memilih tema aktiviti dari petunjuk warna wallpaper:
    gelap ? (darkText ? AppTheme.Dark.DarkText : mainDark ? AppTheme.Dark.DarkMainColor : AppTheme.Dark)
          : (darkText ? AppTheme.DarkText      : mainDark ? AppTheme.DarkMainColor      : AppTheme)
Akibatnya label putih (berbayang) atas wallpaper cerah dalam tema cerah, dsb. Patch ini menukar
pemalar ID tema dalam kaedah itu sahaja supaya:
    tema cerah -> AppTheme.DarkText   (label hitam, tanpa bayang)
    tema gelap -> AppTheme.Dark       (label putih, berbayang)
    AppTheme, AppTheme.DarkMainColor           -> AppTheme.DarkText
    AppTheme.Dark.DarkText, Dark.DarkMainColor -> AppTheme.Dark

Cara (tiada andaian nama kelas/kaedah, kerana R8 boleh menamakan semula atau inline):
  * ID 6 gaya AppTheme* dibaca dari resources.arsc APK itu sendiri.
  * Kaedah sasaran = kaedah yang memuatkan KEENAM-ENAM ID (sebagai `const` literal, atau `sget`
    medan R$style;->AppTheme_*). Setiap ID mesti muncul tepat sekali dalam kaedah itu.
  * 1..3 kaedah sedemikian dibenarkan (salinan inline); lebih/kurang -> batal.
  * Hanya nilai pemalar / indeks medan ditukar; panjang kod tidak berubah.
  * Dex mesti disimpan 'stored'; zip dipatch di tempat (susun atur & blok tandatangan kekal),
    checksum dex + CRC zip dikira semula, hasil disemak semula dari awal.
Sebarang perkara tak dijangka -> exit 3, ROM dibina tanpa patch.

Guna:  launcherpatch.py Launcher3QuickStep.apk out.apk
"""
import struct
import sys
import zipfile
import zlib

from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))   # -I tidak menambah folder skrip
from dexpatch import Dex, uleb, width, _central_entries  # noqa: E402

NAMES = ["AppTheme", "AppTheme.DarkMainColor", "AppTheme.DarkText",
         "AppTheme.Dark", "AppTheme.Dark.DarkMainColor", "AppTheme.Dark.DarkText"]
MAP = {"AppTheme": "AppTheme.DarkText",
       "AppTheme.DarkMainColor": "AppTheme.DarkText",
       "AppTheme.Dark.DarkText": "AppTheme.Dark",
       "AppTheme.Dark.DarkMainColor": "AppTheme.Dark"}
MAX_METHODS = 3


def log(m):
    print(f"[launcherpatch] {m}")


# ------------------------------------------------------------------ resources.arsc

def _pool(b, off):
    """Senarai rentetan dari ResStringPool pada off."""
    typ, hsz, _ = struct.unpack_from("<HHI", b, off)
    if typ != 0x0001:
        raise ValueError("bukan string pool")
    n, _, flags, sstart, _ = struct.unpack_from("<IIIII", b, off + 8)
    utf8 = bool(flags & 0x100)
    out = []
    for i in range(n):
        p = off + sstart + struct.unpack_from("<I", b, off + hsz + 4 * i)[0]
        if utf8:
            for _ in range(2):        # panjang utf16, kemudian panjang utf8
                ln = b[p]
                if ln & 0x80:
                    ln = ((ln & 0x7F) << 8) | b[p + 1]
                    p += 2
                else:
                    p += 1
            out.append(bytes(b[p:p + ln]).decode("utf-8", "replace"))
        else:
            ln = struct.unpack_from("<H", b, p)[0]
            p += 2
            if ln & 0x8000:
                ln = ((ln & 0x7FFF) << 16) | struct.unpack_from("<H", b, p)[0]
                p += 2
            out.append(bytes(b[p:p + 2 * ln]).decode("utf-16-le", "replace"))
    return out


def style_ids(arsc):
    """{nama gaya: id} untuk pakej 0x7f."""
    b = arsc
    typ, hsz, size = struct.unpack_from("<HHI", b, 0)
    if typ != 0x0002:
        raise ValueError("bukan resources.arsc")
    res = {}
    p = hsz
    while p < size:
        ctyp, chsz, csz = struct.unpack_from("<HHI", b, p)
        if ctyp == 0x0200:
            pid = struct.unpack_from("<I", b, p + 8)[0]
            tso, _, kso, _ = struct.unpack_from("<IIII", b, p + 268)
            tid_off = struct.unpack_from("<I", b, p + 284)[0] if chsz >= 288 else 0
            types = _pool(b, p + tso)
            keys = _pool(b, p + kso)
            q = p + chsz
            while q < p + csz:
                t2, h2, s2 = struct.unpack_from("<HHI", b, q)
                if t2 == 0x0201 and pid == 0x7F:
                    tid, tflags = b[q + 8], b[q + 9]
                    cnt, estart = struct.unpack_from("<II", b, q + 12)
                    if types[tid - 1 - tid_off] == "style":
                        for i in range(cnt):
                            if tflags & 0x01:      # sparse: (idx u16, off/4 u16)
                                idx, o = struct.unpack_from("<HH", b, q + h2 + 4 * i)
                                o *= 4
                            elif tflags & 0x02:    # offset16
                                idx = i
                                o = struct.unpack_from("<H", b, q + h2 + 2 * i)[0]
                                if o == 0xFFFF:
                                    continue
                                o *= 4
                            else:
                                idx = i
                                o = struct.unpack_from("<I", b, q + h2 + 4 * i)[0]
                                if o == 0xFFFFFFFF:
                                    continue
                            e = q + estart + o
                            esz, eflags = struct.unpack_from("<HH", b, e)
                            key = esz if eflags & 0x0008 else struct.unpack_from("<I", b, e + 4)[0]
                            name = keys[key]
                            rid = (pid << 24) | (tid << 16) | idx
                            if res.setdefault(name, rid) != rid:
                                raise ValueError(f"id bercanggah untuk {name}")
                q += s2
        p += csz
    return res


# ------------------------------------------------------------------ dex

class D(Dex):
    def __init__(self, data):
        super().__init__(data)
        self.field_n, self.field_off = struct.unpack_from("<II", self.b, 80)

    def field(self, i):
        c, _, n = struct.unpack_from("<HHI", self.b, self.field_off + 8 * i)
        return self.type_name(c), self.string(n)

    def all_code(self):
        """[(class_idx, method_idx, code_off)] untuk semua kaedah berkod."""
        out = []
        for c in range(self.cls_n):
            base = self.cls_off + 32 * c
            cd = struct.unpack_from("<I", self.b, base + 24)[0]
            if cd == 0:
                continue
            sf, o = uleb(self.b, cd)
            inf, o = uleb(self.b, o)
            dm, o = uleb(self.b, o)
            vm, o = uleb(self.b, o)
            for _ in range(sf + inf):
                _, o = uleb(self.b, o)
                _, o = uleb(self.b, o)
            for count in (dm, vm):
                idx = 0
                for _ in range(count):
                    d, o = uleb(self.b, o)
                    _, o = uleb(self.b, o)
                    code, o = uleb(self.b, o)
                    idx += d
                    if code:
                        out.append((c, idx, code))
        return out


def scan(dex, ids):
    """{(code_off): [(nama, jenis, pc_offset_bait)]} untuk kaedah yang merujuk mana-mana ID gaya."""
    by_val = {v: k for k, v in ids.items()}
    fields = {}                                  # field_idx -> nama gaya
    for i in range(dex.field_n):
        cls, n = dex.field(i)
        if cls.endswith("/R$style;") and n.replace("_", ".") in ids and n.startswith("AppTheme"):
            fields[i] = n.replace("_", ".")
    pats = [struct.pack("<I", v) for v in by_val]
    fpats = [struct.pack("<H", f) for f in fields]
    hi16 = {v >> 16 for v in by_val if v & 0xFFFF == 0}
    out = {}
    for _, midx, code in dex.all_code():
        n = struct.unpack_from("<I", dex.b, code + 12)[0]
        start = code + 16
        raw = bytes(dex.b[start:start + 2 * n])
        if not any(p in raw for p in pats) and not any(p in raw for p in fpats) and not hi16:
            continue
        ins = struct.unpack("<%dH" % n, raw)
        pc, sites = 0, []
        while pc < n:
            op = ins[pc] & 0xFF
            if op == 0x14:                                   # const vAA, #+BBBBBBBB
                v = ins[pc + 1] | (ins[pc + 2] << 16)
                if v in by_val:
                    sites.append((by_val[v], "const", start + 2 * pc))
            elif op == 0x15 and ins[pc + 1] in hi16:         # const/high16: tak boleh dipatch
                sites.append(("?high16", "high16", start + 2 * pc))
            elif op == 0x60 and ins[pc + 1] in fields:       # sget vAA, field
                sites.append((fields[ins[pc + 1]], "sget", start + 2 * pc))
            pc += width(ins, pc)
        if sites:
            out[code] = (midx, sites)
    return out, {v: k for k, v in fields.items()}


def targets(found):
    """Kaedah yang memuatkan keenam-enam gaya; None jika tak selamat."""
    tg = []
    for code, (midx, sites) in found.items():
        names = [s[0] for s in sites]
        if not all(n in names for n in NAMES):
            continue
        if any(names.count(n) != 1 for n in NAMES) or len(names) != len(NAMES):
            log(f"BATAL: kaedah #{midx} ada rujukan tambahan/berulang: {names}")
            return None
        tg.append((code, midx, sites))
    return tg


def patch_dex(dex, ids):
    found, fidx = scan(dex, ids)
    tg = targets(found)
    if tg is None:
        return None
    for code, midx, sites in tg:
        for name, kind, off in sites:
            if name not in MAP:
                continue
            new = MAP[name]
            if kind == "const":
                v = ids[new]
                struct.pack_into("<HH", dex.b, off + 2, v & 0xFFFF, v >> 16)
            elif kind == "sget":
                if new not in fidx:
                    log(f"BATAL: medan R$style untuk {new} tiada dalam dex")
                    return None
                struct.pack_into("<H", dex.b, off + 2, fidx[new])
            else:
                return None
        log(f"kaedah #{midx} ({dex.method_name(midx)}): {[(s[0], s[1]) for s in sites]}")
    return len(tg)


def verify(dex, ids, nmeth):
    found, _ = scan(dex, ids)
    if targets(found):
        return False                         # masih ada kaedah dengan keenam-enam gaya
    ok = 0
    for _, sites in found.values():
        names = sorted(s[0] for s in sites)
        if names == sorted(["AppTheme.DarkText"] * 3 + ["AppTheme.Dark"] * 3):
            ok += 1
    return ok >= nmeth


def main(src, dst):
    buf = bytearray(open(src, "rb").read())
    zin = zipfile.ZipFile(src)
    try:
        ids = style_ids(zin.read("resources.arsc"))
    except Exception as e:  # noqa: BLE001
        log(f"BATAL: resources.arsc: {e}")
        return 3
    if not all(n in ids for n in NAMES):
        log(f"BATAL: gaya tiada dalam resources.arsc: {[n for n in NAMES if n not in ids]}")
        return 3
    if len({ids[n] for n in NAMES}) != len(NAMES):
        log("BATAL: id gaya tidak unik")
        return 3
    log("id gaya: " + ", ".join(f"{n}=0x{ids[n]:08x}" for n in NAMES))
    cd = _central_entries(buf)
    total = 0
    for info in zin.infolist():
        if not (info.filename.startswith("classes") and info.filename.endswith(".dex")):
            continue
        try:
            dex = D(zin.read(info))
        except ValueError as e:
            log(f"BATAL: {info.filename}: {e}")
            return 3
        n = patch_dex(dex, ids)
        if n is None:
            return 3
        if n == 0:
            continue
        if info.compress_type != zipfile.ZIP_STORED:
            log(f"BATAL: {info.filename} dimampat, tak boleh patch di tempat")
            return 3
        if not verify(D(bytes(dex.b)), ids, n):
            log(f"BATAL: semakan selepas patch gagal ({info.filename})")
            return 3
        dex.fix_checksums()
        if len(dex.b) != info.file_size:
            return 3
        lh = info.header_offset
        nl, el = struct.unpack_from("<HH", buf, lh + 26)
        start = lh + 30 + nl + el
        buf[start:start + info.file_size] = dex.b
        crc = zlib.crc32(bytes(dex.b)) & 0xFFFFFFFF
        struct.pack_into("<I", buf, lh + 14, crc)
        struct.pack_into("<I", buf, cd[info.filename] + 16, crc)
        if info.flag_bits & 0x08:
            q = start + info.compress_size
            if buf[q:q + 4] == b"PK\x07\x08":
                q += 4
            struct.pack_into("<I", buf, q, crc)
        total += n
    if not 1 <= total <= MAX_METHODS:
        log(f"BATAL: dijangka 1..{MAX_METHODS} kaedah sasaran, jumpa {total}")
        return 3
    open(dst, "wb").write(buf)
    z = zipfile.ZipFile(dst)
    if z.testzip() is not None:
        log("BATAL: CRC zip gagal")
        return 3
    for nm in z.namelist():
        if nm.startswith("classes") and nm.endswith(".dex"):
            d = D(z.read(nm))
            if not d.checksums_ok() or targets(scan(d, ids)[0]):
                log(f"BATAL: semakan akhir {nm}")
                return 3
    log(f"OK: {total} kaedah dipatch; label home ikut tema sistem")
    return 0


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    sys.exit(main(sys.argv[1], sys.argv[2]))
