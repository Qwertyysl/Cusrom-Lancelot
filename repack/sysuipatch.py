#!/usr/bin/env python3
"""
Sorok cip merah rakam skrin SystemUI (status bar) supaya hanya island CusRom yang memaparkan
rakaman. Cip kekal 'Active' (supaya cip "share to app" untuk unjuran yang sama terus ditekan,
lihat OngoingActivityChipsViewModel: suppressShareToApp), cuma isHidden = true. Laluan compose
(OngoingActivityChips, HomeStatusBarViewModel) menapis isHidden, jadi tiada ruang kosong.

Apa yang diubah, dalam ScreenRecordChipViewModel (semua kelas sintetik/inline-nya):
  setiap panggilan  new OngoingActivityChipModel$Active(..., isHidden, instanceId, MASK)
  (konstruktor sintetik Kotlin dengan nilai lalai)  ->
      const/16 vHidden, #0  ->  #1
      const/16 vMask,   #M  ->  #(M & ~BIT)      (BIT = bit 'guna nilai lalai' untuk isHidden)

Keselamatan (setiap satu gagal -> exit 3, ROM dibina tanpa patch):
  * BIT dan kedudukan isHidden dibaca dari kod konstruktor itu sendiri (bukan diandaikan):
    konstruktor penuh mesti menyimpan param itu ke medan 'isHidden'; konstruktor sintetik mesti
    ada `and-int/lit16 vT, vMask, BIT ; if-eqz vT ; move vHidden, ...`.
  * Tepat 2 tapak (Starting + Recording); setiap nilai ditakrif oleh const/16 dalam blok lurus
    sebelum panggilan, tanpa penulisan lain ke daftar itu selepasnya.
  * Checksum dex dikira semula; zip dipatch di tempat (susun atur & tandatangan kekal), CRC
    dikemas kini, dan hasilnya disemak semula dari awal.

Guna:  sysuipatch.py SystemUI.apk out.apk
"""
import struct
import sys
import zipfile
import zlib

from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))   # -I tidak menambah folder skrip
from dexpatch import Dex, width, _central_entries  # noqa: E402

VM_PREFIX = "Lcom/android/systemui/statusbar/chips/screenrecord/ui/viewmodel/ScreenRecordChipViewModel"
ACTIVE = "Lcom/android/systemui/statusbar/chips/ui/model/OngoingActivityChipModel$Active;"
FIELD = "isHidden"
WANT_SITES = 2

WIDE = {"J", "D"}


class D(Dex):
    def __init__(self, data):
        super().__init__(data)
        h = lambda o: struct.unpack_from("<I", self.b, o)[0]
        self.proto_off = h(76)
        self.field_off = h(84)

    def method(self, i):
        c, p, n = struct.unpack_from("<HHI", self.b, self.meth_off + 8 * i)
        _, ret, par = struct.unpack_from("<III", self.b, self.proto_off + 12 * p)
        ps = []
        if par:
            k = struct.unpack_from("<I", self.b, par)[0]
            ps = [self.type_name(x) for x in struct.unpack_from("<%dH" % k, self.b, par + 4)]
        return self.type_name(c), self.string(n), tuple(ps)

    def field_name(self, i):
        return self.string(struct.unpack_from("<I", self.b, self.field_off + 8 * i + 4)[0])

    def classes(self):
        for c in range(self.cls_n):
            yield self.type_name(struct.unpack_from("<I", self.b, self.cls_off + 32 * c)[0])

    def regs(self, code):
        return struct.unpack_from("<HH", self.b, code)


def pcs_of(ins):
    out, pc = [], 0
    while pc < len(ins):
        out.append(pc)
        pc += width(ins, pc)
    return out


def ctor_fingerprint(d):
    """(params sintetik, indeks arg isHidden, indeks arg mask, BIT) atau None."""
    ms = d.class_methods(ACTIVE)
    if not ms:
        return None
    full = synth = None
    for midx, code in ms:
        c, n, ps = d.method(midx)
        if n != "<init>":
            continue
        if ps and ps[-1] == "I":
            synth = (midx, code, ps)
        else:
            full = (midx, code, ps)
    if not full or not synth:
        return None
    # konstruktor penuh: param mana disimpan ke isHidden
    fm, fcode, fps = full
    if any(p in WIDE for p in fps):
        return None
    regs, nins = d.regs(fcode)
    this = regs - nins
    _, ins = d.insns(fcode)
    k = None
    for pc in pcs_of(ins):
        u = ins[pc]
        if u & 0xFF == 0x5C and d.field_name(ins[pc + 1]) == FIELD and (u >> 12) == this:
            k = ((u >> 8) & 0xF) - this          # kedudukan arg (this = 0)
    if not k or fps[k - 1] != "Z":
        return None
    # konstruktor sintetik: panggilan ke konstruktor penuh + ujian bit
    sm, scode, sps = synth
    if any(p in WIDE for p in sps):
        return None
    regs, nins = d.regs(scode)
    sthis = regs - nins
    mask_reg = regs - 1
    _, ins = d.insns(scode)
    pcs = pcs_of(ins)
    rz = None
    for pc in pcs:
        u = ins[pc]
        if u & 0xFF == 0x76 and ins[pc + 1] == fm and (u >> 8) == len(fps) + 1:
            rz = ins[pc + 2] + k
    if rz is None:
        return None
    bit = None
    for i in range(len(pcs) - 2):
        a, b, c = ins[pcs[i]], ins[pcs[i + 1]], ins[pcs[i + 2]]
        if a & 0xFF != 0xD5 or mask_reg > 15 or (a >> 12) != mask_reg:
            continue
        t = (a >> 8) & 0xF
        lit = ins[pcs[i] + 1]
        if b & 0xFF != 0x38 or ((b >> 8) & 0xFF) != t:
            continue
        dst = (c >> 8) & 0xF if c & 0xFF == 0x01 else ((c >> 8) & 0xFF if c & 0xFF == 0x02 else None)
        if dst == rz:
            bit = lit
    if not bit or bit & (bit - 1):
        return None
    kz = rz - sthis                      # kedudukan arg isHidden dalam konstruktor sintetik
    if sps[kz - 1] != "Z":
        return None
    return sps, kz, len(sps), bit


def writes(ins, pc):
    """Daftar yang ditulis oleh arahan (anggaran konservatif untuk set opcode lazim)."""
    u = ins[pc]
    op = u & 0xFF
    a4, a8 = (u >> 8) & 0xF, (u >> 8) & 0xFF
    if op in (0x01, 0x07, 0x12, 0x21, 0x20, 0x23) or 0x52 <= op <= 0x58 or 0x7B <= op <= 0x8F \
            or 0xB0 <= op <= 0xCF or 0xD0 <= op <= 0xD7:
        r = [a4]
        if op in (0x04, 0x53) or op in (0x7D, 0x80, 0x81, 0x83, 0x85, 0x86, 0x88, 0x89, 0x8A, 0x8B, 0x8C) \
                or 0xBB <= op <= 0xC5 or 0xCB <= op <= 0xCF:
            r.append(a4 + 1)
        return r
    if op in (0x02, 0x08, 0x0A, 0x0C, 0x0D, 0x13, 0x14, 0x15, 0x1A, 0x1B, 0x1C, 0x1F, 0x22) \
            or 0x44 <= op <= 0x4A or 0x60 <= op <= 0x66 or 0x90 <= op <= 0xAF or 0xD8 <= op <= 0xE2:
        r = [a8]
        if op in (0x45, 0x61) or 0x9B <= op <= 0xA0 or 0xAB <= op <= 0xAF or op in (0x0B,):
            r.append(a8 + 1)
        return r
    if op in (0x03, 0x06, 0x09):
        return [ins[pc + 1]] + ([ins[pc + 1] + 1] if op == 0x06 else [])
    if op in (0x04, 0x05, 0x0B, 0x16, 0x17, 0x18, 0x19):
        base = a4 if op == 0x04 else a8
        if op == 0x06:
            base = ins[pc + 1]
        return [base, base + 1]
    return []


BRANCH = set(range(0x27, 0x3E)) | {0x0E, 0x0F, 0x10, 0x11}


def targets(ins, pcs):
    t = set()
    for pc in pcs:
        u = ins[pc]
        op = u & 0xFF
        if op == 0x28:
            t.add(pc + ((u >> 8) - 256 if u >> 15 else u >> 8))
        elif op in (0x29,):
            t.add(pc + struct.unpack("<h", struct.pack("<H", ins[pc + 1]))[0])
        elif op == 0x2A:
            t.add(pc + struct.unpack("<i", struct.pack("<HH", ins[pc + 1], ins[pc + 2]))[0])
        elif 0x32 <= op <= 0x3D:
            t.add(pc + struct.unpack("<h", struct.pack("<H", ins[pc + 1]))[0])
        elif op in (0x2B, 0x2C):
            pl = pc + struct.unpack("<i", struct.pack("<HH", ins[pc + 1], ins[pc + 2]))[0]
            n = ins[pl + 1]
            if op == 0x2B:
                tb = pl + 4
            else:
                tb = pl + 2 + 2 * n
            for j in range(n):
                t.add(pc + struct.unpack("<i", struct.pack("<HH", ins[tb + 2 * j], ins[tb + 2 * j + 1]))[0])
    return t


def find_sites(d, fp):
    """[(off_hidden, nilai, off_mask, nilai, kelas.method)] atau None jika kod tak sepadan."""
    sps, kz, km, bit = fp
    sites = []
    for cls in d.classes():
        if not cls.startswith(VM_PREFIX):
            continue
        for midx, code in d.class_methods(cls) or []:
            start, ins = d.insns(code)
            pcs = pcs_of(ins)
            tg = None
            for i, pc in enumerate(pcs):
                u = ins[pc]
                if u & 0xFF != 0x76:
                    continue
                c, n, ps = d.method(ins[pc + 1])
                if c != ACTIVE or n != "<init>" or ps != sps or (u >> 8) != len(sps) + 1:
                    continue
                if tg is None:
                    tg = targets(ins, pcs)
                base = ins[pc + 2]
                want = {base + kz: None, base + km: None}
                seen = set()
                for j in range(i - 1, -1, -1):
                    p = pcs[j]
                    op = ins[p] & 0xFF
                    if op in BRANCH:
                        break
                    w = writes(ins, p)
                    for r in want:
                        if r in w and r not in seen:
                            seen.add(r)
                            if op == 0x13 and ((ins[p] >> 8) & 0xFF) == r:
                                want[r] = (start + 2 * p, struct.unpack("<h", struct.pack("<H", ins[p + 1]))[0])
                    if p in tg or len(seen) == 2:
                        break
                h, m = want[base + kz], want[base + km]
                if h is None or m is None:
                    return None
                sites.append((h[0], h[1], m[0], m[1], cls.split("/")[-1] + "." + d.method(midx)[1]))
    return sites


def patch(src, dst):
    buf = bytearray(open(src, "rb").read())
    zin = zipfile.ZipFile(src)
    cd = _central_entries(buf)
    fp = None
    dexes = [i for i in zin.infolist() if i.filename.startswith("classes") and i.filename.endswith(".dex")]
    for info in dexes:
        fp = ctor_fingerprint(D(zin.read(info)))
        if fp:
            break
    if not fp:
        print("[sysuipatch] BATAL: konstruktor OngoingActivityChipModel$Active tidak sepadan")
        return 3
    sps, kz, km, bit = fp
    print(f"[sysuipatch] konstruktor: isHidden arg {kz}, mask arg {km}, bit {bit:#x}")
    total = 0
    for info in dexes:
        d = D(zin.read(info))
        sites = find_sites(d, fp)
        if sites is None:
            print(f"[sysuipatch] BATAL: {info.filename}: nilai tak ditakrif oleh const/16 dalam blok lurus")
            return 3
        if not sites:
            continue
        for oh, hv, om, mv, where in sites:
            if hv != 0 or not mv & bit:
                print(f"[sysuipatch] BATAL: {where}: isHidden={hv} mask={mv:#x} (dijangka 0 dan bit {bit:#x})")
                return 3
            nm = mv & ~bit
            struct.pack_into("<H", d.b, oh + 2, 1)
            struct.pack_into("<H", d.b, om + 2, nm & 0xFFFF)
            print(f"[sysuipatch] {info.filename}: {where}: isHidden 0 -> 1, mask {mv:#x} -> {nm:#x}")
        total += len(sites)
        if info.compress_type != zipfile.ZIP_STORED:
            print(f"[sysuipatch] BATAL: {info.filename} dimampat — tak boleh patch di tempat")
            return 3
        d.fix_checksums()
        lh = info.header_offset
        nl, el = struct.unpack_from("<HH", buf, lh + 26)
        s = lh + 30 + nl + el
        if len(d.b) != info.file_size:
            return 3
        buf[s:s + info.file_size] = d.b
        crc = zlib.crc32(bytes(d.b)) & 0xFFFFFFFF
        struct.pack_into("<I", buf, lh + 14, crc)
        struct.pack_into("<I", buf, cd[info.filename] + 16, crc)
        if info.flag_bits & 0x08:
            q = s + info.compress_size
            if buf[q:q + 4] == b"PK\x07\x08":
                q += 4
            struct.pack_into("<I", buf, q, crc)
    if total != WANT_SITES:
        print(f"[sysuipatch] BATAL: dijangka {WANT_SITES} tapak, jumpa {total}")
        return 3
    open(dst, "wb").write(buf)
    # sahkan semula dari awal
    z = zipfile.ZipFile(dst)
    if z.testzip() is not None:
        print("[sysuipatch] BATAL: CRC zip gagal")
        return 3
    ok = 0
    for info in z.infolist():
        if not (info.filename.startswith("classes") and info.filename.endswith(".dex")):
            continue
        d = D(z.read(info))
        if not d.checksums_ok():
            print(f"[sysuipatch] BATAL: checksum {info.filename}")
            return 3
        for oh, hv, om, mv, _ in find_sites(d, fp) or []:
            if hv == 1 and not mv & bit:
                ok += 1
            else:
                print("[sysuipatch] BATAL: tapak belum dipatch selepas tulis")
                return 3
    if ok != WANT_SITES:
        print("[sysuipatch] BATAL: pengesahan selepas patch gagal")
        return 3
    print("[sysuipatch] OK: cip rakam skrin SystemUI disembunyikan, susun atur zip & tandatangan dikekalkan")
    return 0


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    sys.exit(patch(sys.argv[1], sys.argv[2]))
