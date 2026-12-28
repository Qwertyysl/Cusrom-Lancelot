#!/usr/bin/env python3
"""Ganti satu kelas View dalam susun atur app LineageOS dengan subkelas kita: gantikelas.py <sysui|recents> <app.apk> <dex kita> <out.apk>

- sysui: ScrimView dalam res/layout/super_notification_shade.xml -> kelas kita (jam skrin kunci CusRom)
- recents: LauncherRecentsView dalam res/layout/overview_panel.xml -> kelas kita (gaya Recents)
- nama baharu sama panjang, jadi XML binari kekal sah; dex kita ditambah sebagai classesN.dex berikutnya
- kelas induk mesti boleh diwarisi dan ada pembina (Context, AttributeSet), dan setiap nama yang kod kita cari mesti
  wujud: tanpa semakan ini kesilapan hanya kelihatan sebagai SystemUI yang ranap semasa boot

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
from dexpatch import _central_entries, uleb  # noqa: E402

TARGETS = {
    "sysui": ("res/layout/super_notification_shade.xml", "com.android.systemui.scrim.ScrimView",
              "my.cusrom.kunci.sysui.ScrimKunciView"),
    "recents": ("res/layout/overview_panel.xml", "com.android.quickstep.views.LauncherRecentsView",
                "my.cusrom.recents.launcher.CusRomLauncherRecent"),
}
# nama yang dicari oleh kod kita semasa berjalan: (dalam mana-mana dex, dalam resources.arsc)
PERLU = {
    "sysui": (("Lcom/android/systemui/plugins/keyguard/ui/clocks/ClockViewIds;", "LOCKSCREEN_CLOCK_VIEW_LARGE",
               "LOCKSCREEN_CLOCK_VIEW_SMALL"), ("keyguard_root_view", "scrim_behind")),
    "recents": (("mRecentsViewModel", "updateVisibleTasks"), ("overview_panel", "action_buttons", "recents_clear_all")),
}
# kaedah launcher yang diganti atau dipanggil: mesti ada dalam rantaian kelas; yang diganti mesti maya dan tidak final
_R = "Lcom/android/quickstep/views/RecentsView;"
KAEDAH = {
    "sysui": (),
    "recents": tuple((_R, n, True) for n in ("setOverviewStateEnabled", "onGestureAnimationStart", "onGestureAnimationEnd", "reset",
                                             "loadVisibleTaskData", "isTaskViewVisible"))
               + tuple((_R, n, False) for n in ("isSplitSelectionActive", "getEnableDrawingLiveTile", "getRunningTaskView", "showAsGrid", "setDisallowScrollToClearAll",
                                                "switchToScreenshot", "finishRecentsAnimation", "dismissTaskView", "getActionsView",
                                                "getClearAllButton", "getPagedOrientationHandler", "getTaskOverlayFactory"))
               + (("Lcom/android/launcher3/PagedView;", "computeScroll", True), ("Lcom/android/launcher3/PagedView;", "snapToPage", False),
                  ("Lcom/android/launcher3/PagedView;", "setCurrentPage", False), ("Lcom/android/launcher3/PagedView;", "getCurrentPage", False),
                  ("Lcom/android/quickstep/views/TaskView;", "getFirstTaskContainer", False),
                  ("Lcom/android/quickstep/views/TaskView;", "getSnapshotViews", False),
                  ("Lcom/android/quickstep/views/TaskContainer;", "getTask", False),
                  ("Lcom/android/quickstep/views/TaskContainer;", "getIconView", False),
                  ("Lcom/android/quickstep/TaskOverlayFactory;", "getEnabledShortcuts", False),
                  ("Lcom/android/launcher3/popup/SystemShortcut;", "setIconAndLabelFor", False)),
}
MAGIC = b"APK Sig Block 42"
assert all(len(o) == len(n) for _, o, n in TARGETS.values())
AWAM, AKHIR, PEMBINA = 0x1, 0x10, ["Landroid/content/Context;", "Landroid/util/AttributeSet;"]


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


def kelas(d, nama):
    """(bendera kelas, [(bendera, jenis hujah) setiap pembina], {kaedah maya: bendera}) bagi satu kelas; None jika tiada."""
    u = lambda o: struct.unpack_from("<I", d, o)[0]
    so, to, po, mo, n, co = u(60), u(68), u(76), u(92), u(96), u(100)

    def teks(i):
        p = uleb(d, u(so + 4 * i))[1]
        return d[p:d.index(b"\0", p)].decode("utf-8", "replace")

    for k in range(n):
        c = struct.unpack_from("<8I", d, co + 32 * k)
        if teks(u(to + 4 * c[0])) != nama:
            continue
        kira, p, bina, maya = [], c[6], [], {}
        if not p:
            return c[1], bina, maya
        for _ in range(4):
            v, p = uleb(d, p)
            kira.append(v)
        for _ in range(2 * (kira[0] + kira[1])):
            p = uleb(d, p)[1]
        m = 0
        for _ in range(kira[2]):
            v, p = uleb(d, p)
            fl, p = uleb(d, p)
            p = uleb(d, p)[1]
            m += v
            _, proto, nm = struct.unpack_from("<HHI", d, mo + 8 * m)
            if teks(nm) == "<init>":
                q = u(po + 12 * proto + 8)
                bina.append((fl, [teks(u(to + 4 * struct.unpack_from("<H", d, q + 4 + 2 * i)[0])) for i in range(u(q))] if q else []))
        m = 0
        for _ in range(kira[3]):
            v, p = uleb(d, p)
            fl, p = uleb(d, p)
            p = uleb(d, p)[1]
            m += v
            nm = teks(struct.unpack_from("<I", d, mo + 8 * m + 4)[0])
            maya[nm] = maya.get(nm, 0) | fl
        return c[1], bina, maya
    return None


def semak(zin, dexs, target, induk):
    """Semua yang kod kita harapkan daripada app sasaran."""
    k = next((x for x in (kelas(d, induk) for d in dexs) if x), None)
    if not k:
        raise Unsafe(f"kelas {induk} tiada dalam dex")
    if k[0] & AKHIR or not k[0] & AWAM:
        raise Unsafe(f"{induk} tidak boleh diwarisi (bendera {k[0]:#x})")
    if not any(fl & AWAM and h == PEMBINA for fl, h in k[1]):
        raise Unsafe(f"{induk} tiada pembina (Context, AttributeSet)")
    for kls, nm, ganti in KAEDAH[target]:
        j = next((x for x in (kelas(d, kls) for d in dexs) if x), None)
        fl = j and j[2].get(nm)
        if not fl or not fl & AWAM or ganti and fl & AKHIR:
            raise Unsafe(f"{kls}{nm} tiada atau tidak boleh diganti")
    kod, sumber = PERLU[target]
    arsc = zin.read("resources.arsc")
    for t in kod:
        if not any(t.encode() in d for d in dexs):
            raise Unsafe(f"{t} tiada dalam dex")
    for t in sumber:
        if t.encode() not in arsc and t.encode("utf-16-le") not in arsc:
            raise Unsafe(f"sumber {t} tiada")


def build(buf, dex, target):
    LAYOUT, OLD, NEW = TARGETS[target]
    ours, CLS = NEW.replace(".", "/").encode(), f"L{OLD.replace('.', '/')};"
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
    semak(zin, [zin.read(f"classes{i if i > 1 else ''}.dex") for i in range(1, n)], target, CLS)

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
        print(f"[gantikelas] BATAL {target}: {e}")
        return 3
    Path(dst).write_bytes(new)
    print(f"[gantikelas] OK {target}: {name} ditambah, {TARGETS[target][0]} ditukar")
    return 0


if __name__ == "__main__":
    if len(sys.argv) != 5 or sys.argv[1] not in TARGETS:
        sys.exit(__doc__)
    sys.exit(main(*sys.argv[1:]))
