#!/usr/bin/env python3
"""
Patch services.jar supaya "auto-confirm PIN" (terus buka bila PIN betul, tanpa tekan Enter)
berfungsi untuk PIN 4 digit. Asal Android: hanya PIN >= 6 digit.

Apa yang diubah (SATU nombor sahaja):
  SyntheticPasswordManager.derivePinLength():
      sizeOfCredential < LockPatternUtils.MIN_AUTO_PIN_REQUIREMENT_LENGTH (6)
  dikompil sebagai `const/4 vX, #6` + `if-lt/if-ge ...`  ->  ditukar ke `#4`.

Keselamatan:
  * Hanya patch jika corak dijumpai TEPAT SEKALI dalam kelas SyntheticPasswordManager,
    dalam method yang memanggil isAutoPinConfirmSettingEnabled. Selain itu -> batal (exit 3),
    ROM tetap dibina tanpa patch.
  * Dekoder arahan dex penuh (lebar setiap opcode) — tiada imbasan bait buta.
  * Checksum adler32 + SHA-1 dex dikira semula, fail dibaca semula & disahkan.
  * Jar ditulis semula dengan entri 'stored' kekal 'stored' dan sejajar 4 bait.

Guna:  dexpatch.py services.jar out.jar
"""
import hashlib
import struct
import sys
import zipfile
import zlib

CLASS = "Lcom/android/server/locksettings/SyntheticPasswordManager;"
CALLEE = "isAutoPinConfirmSettingEnabled"
OLD, NEW = 6, 4

# Sasaran patch: (kelas, {method yang dibenarkan}, callee penanda (atau None), bilangan tapak dijangka)
TARGETS = {
    # system_server: panjang PIN disimpan untuk PIN >= 4 (asal >= 6)
    "services": [(CLASS, {"derivePinLength"}, None, 1)],
    # Settings: pilihan "Auto-confirm" dipapar/kekal untuk PIN >= 4, dan ditanda lalai untuk PIN 4 digit
    "settings": [
        ("Lcom/android/settings/password/ChooseLockPassword$ChooseLockPasswordFragment;",
         {"isAutoPinConfirmPossible", "setAutoPinConfirmOption"}, None, 2),
        ("Lcom/android/settings/security/screenlock/AutoPinConfirmPreferenceController;",
         {"isPinLengthEligibleForAutoConfirmation"}, None, 1),
    ],
}


def uleb(b, off):
    res = shift = 0
    while True:
        x = b[off]
        off += 1
        res |= (x & 0x7F) << shift
        if x < 0x80:
            return res, off
        shift += 7


def width(insns, pc):
    """Lebar arahan (unit 16-bit) pada pc."""
    u = insns[pc]
    op = u & 0xFF
    if op == 0x00 and u != 0:  # payload pseudo-arahan
        if u == 0x0100:
            return 4 + insns[pc + 1] * 2
        if u == 0x0200:
            return 2 + insns[pc + 1] * 4
        if u == 0x0300:
            ew = insns[pc + 1]
            n = insns[pc + 2] | (insns[pc + 3] << 16)
            return 4 + (n * ew + 1) // 2
        return 1
    if op in (0x02, 0x05, 0x08, 0x13, 0x15, 0x16, 0x19, 0x1a, 0x1c, 0x1f, 0x20, 0x22, 0x23, 0x29,
              0xfe, 0xff) or 0x2d <= op <= 0x3d or 0x44 <= op <= 0x6d or 0x90 <= op <= 0xaf \
            or 0xd0 <= op <= 0xe2:
        return 2
    if op in (0x03, 0x06, 0x09, 0x14, 0x17, 0x1b, 0x24, 0x25, 0x26, 0x2a, 0x2b, 0x2c, 0xfc, 0xfd) \
            or 0x6e <= op <= 0x72 or 0x74 <= op <= 0x78:
        return 3
    if op in (0xfa, 0xfb):
        return 4
    if op == 0x18:
        return 5
    return 1


class Dex:
    def __init__(self, data):
        self.b = bytearray(data)
        if self.b[:4] != b"dex\n":
            raise ValueError("bukan dex")
        # versi dex yang formatnya (checksum/SHA-1 header) disahkan; v041+ (container) berbeza
        ver = bytes(self.b[4:8])
        if ver == b"041\0":
            # format 'container' (D8 untuk min-api 36+): selamat HANYA jika satu bahagian sahaja
            # (header_offset 0, container_size = saiz fail) -> checksum/SHA-1 sama seperti v040
            hsize = struct.unpack_from("<I", self.b, 36)[0]
            csize, hoff = struct.unpack_from("<II", self.b, 112) if hsize >= 0x78 else (0, -1)
            if hoff != 0 or csize != len(self.b):
                raise ValueError("dex 041 berbilang bahagian tidak disokong")
        elif ver not in (b"035\0", b"037\0", b"038\0", b"039\0", b"040\0"):
            raise ValueError(f"versi dex tidak disokong: {ver[:3]!r}")
        h = lambda o: struct.unpack_from("<I", self.b, o)[0]
        self.str_n, self.str_off = h(56), h(60)
        self.type_n, self.type_off = h(64), h(68)
        self.meth_n, self.meth_off = h(88), h(92)
        self.cls_n, self.cls_off = h(96), h(100)

    def string(self, i):
        off = struct.unpack_from("<I", self.b, self.str_off + 4 * i)[0]
        _, off = uleb(self.b, off)
        end = self.b.index(0, off)
        return self.b[off:end].decode("utf-8", "replace")

    def type_name(self, i):
        return self.string(struct.unpack_from("<I", self.b, self.type_off + 4 * i)[0])

    def method_name(self, i):
        if i >= self.meth_n:
            return ""
        return self.string(struct.unpack_from("<I", self.b, self.meth_off + 8 * i + 4)[0])

    def class_methods(self, descriptor):
        """[(method_idx, code_off)] untuk kelas, atau None jika tiada dalam dex ini."""
        for c in range(self.cls_n):
            base = self.cls_off + 32 * c
            if self.type_name(struct.unpack_from("<I", self.b, base)[0]) != descriptor:
                continue
            cd = struct.unpack_from("<I", self.b, base + 24)[0]
            if cd == 0:
                return []
            sf, o = uleb(self.b, cd)
            inf, o = uleb(self.b, o)
            dm, o = uleb(self.b, o)
            vm, o = uleb(self.b, o)
            for _ in range(sf + inf):
                _, o = uleb(self.b, o)
                _, o = uleb(self.b, o)
            out = []
            for count in (dm, vm):
                idx = 0
                for _ in range(count):
                    d, o = uleb(self.b, o)
                    _, o = uleb(self.b, o)
                    code, o = uleb(self.b, o)
                    idx += d
                    if code:
                        out.append((idx, code))
            return out
        return None

    def insns(self, code_off):
        n = struct.unpack_from("<I", self.b, code_off + 12)[0]
        start = code_off + 16
        return start, list(struct.unpack_from("<%dH" % n, self.b, start))

    def fix_checksums(self):
        self.b[12:32] = hashlib.sha1(self.b[32:]).digest()
        struct.pack_into("<I", self.b, 8, zlib.adler32(bytes(self.b[12:])) & 0xFFFFFFFF)

    def checksums_ok(self):
        return (self.b[12:32] == hashlib.sha1(self.b[32:]).digest() and
                struct.unpack_from("<I", self.b, 8)[0] == zlib.adler32(bytes(self.b[12:])) & 0xFFFFFFFF)


def find_sites(dex, value, cls=CLASS, methods_ok=None, callee=CALLEE):
    """Cari `const/4 vX,#value` yang terus diikuti if-lt/ge/gt/le menggunakan vX,
    dalam method kelas CLASS yang memanggil CALLEE. Pulang [(byte_offset, method_name)]."""
    methods = dex.class_methods(cls)
    if methods is None:
        return None
    sites = []
    for midx, code in methods:
        start, ins = dex.insns(code)
        pcs, pc = [], 0
        while pc < len(ins):
            pcs.append(pc)
            pc += width(ins, pc)
        invoke_ops = set(range(0x6e, 0x73)) | set(range(0x74, 0x79))
        calls = callee is not None and any(
            (ins[p] & 0xFF) in invoke_ops and dex.method_name(ins[p + 1]) == callee for p in pcs)
        named = methods_ok is not None and dex.method_name(midx) in methods_ok
        if not (calls or named):
            continue
        for i, p in enumerate(pcs[:-1]):
            u = ins[p]
            if u & 0xFF != 0x12:
                continue
            reg, lit = (u >> 8) & 0xF, (u >> 12) & 0xF
            if lit != value:
                continue
            nxt = ins[pcs[i + 1]]
            if not 0x32 <= (nxt & 0xFF) <= 0x37:
                continue
            a, b = (nxt >> 8) & 0xF, (nxt >> 12) & 0xF
            if reg in (a, b):
                sites.append((start + 2 * p, dex.method_name(midx)))
    return sites


def patch_jar(src, dst):
    zin = zipfile.ZipFile(src)
    patched_name, found_any = None, False
    new_data = {}
    for info in zin.infolist():
        if not (info.filename.startswith("classes") and info.filename.endswith(".dex")):
            continue
        found_any = True
        dex = Dex(zin.read(info))
        sites = find_sites(dex, OLD)
        if sites is None:
            continue
        print(f"[dexpatch] {info.filename}: kelas dijumpai, tapak calon: {sites}")
        if len(sites) != 1:
            print(f"[dexpatch] BATAL: dijangka 1 tapak, jumpa {len(sites)}")
            return 3
        off, mname = sites[0]
        u = struct.unpack_from("<H", dex.b, off)[0]
        struct.pack_into("<H", dex.b, off, (u & 0x0FFF) | (NEW << 12))
        dex.fix_checksums()
        # sahkan semula dari awal
        check = Dex(bytes(dex.b))
        if not check.checksums_ok() or len(find_sites(check, NEW)) != 1 or find_sites(check, OLD):
            print("[dexpatch] BATAL: pengesahan selepas patch gagal")
            return 3
        new_data[info.filename] = bytes(dex.b)
        patched_name = info.filename
        print(f"[dexpatch] OK: {mname}() had PIN {OLD} -> {NEW} dalam {info.filename}")
        break
    if not found_any:
        print("[dexpatch] BATAL: jar tiada classes.dex (mungkin di-strip oleh dexpreopt)")
        return 3
    if not patched_name:
        print(f"[dexpatch] BATAL: kelas {CLASS} tidak dijumpai")
        return 3
    write_aligned(zin, dst, new_data)
    return 0


def write_aligned(zin, dst, replace):
    """Salin semua entri; entri 'stored' kekal stored dan data sejajar 4 bait (seperti zipalign)."""
    with zipfile.ZipFile(dst, "w") as zout:
        for info in zin.infolist():
            data = replace.get(info.filename, zin.read(info))
            ni = zipfile.ZipInfo(info.filename, date_time=info.date_time)
            ni.compress_type = info.compress_type
            ni.external_attr = info.external_attr
            ni.create_system = info.create_system
            if ni.compress_type == zipfile.ZIP_STORED:
                hdr = 30 + len(ni.filename.encode())
                pad = (-(zout.fp.tell() + hdr)) % 4
                ni.extra = b"\x00" * pad
            zout.writestr(ni, data)
    # semak penjajaran
    with zipfile.ZipFile(dst) as z, open(dst, "rb") as f:
        for i in z.infolist():
            if i.compress_type != zipfile.ZIP_STORED:
                continue
            f.seek(i.header_offset)
            h = f.read(30)
            n, e = struct.unpack_from("<HH", h, 26)
            if (i.header_offset + 30 + n + e) % 4:
                raise SystemExit(f"[dexpatch] penjajaran gagal: {i.filename}")
        if z.testzip() is not None:
            raise SystemExit("[dexpatch] zip rosak")


def _central_entries(buf):
    """{nama: offset rekod central directory} — dibaca terus dari bait zip."""
    eocd = buf.rfind(b"PK\x05\x06")
    if eocd < 0:
        raise ValueError("EOCD tiada")
    n, size, off = struct.unpack_from("<HII", buf, eocd + 10)
    out, p = {}, off
    for _ in range(n):
        if buf[p:p + 4] != b"PK\x01\x02":
            raise ValueError("central directory rosak")
        nl, el, cl = struct.unpack_from("<HHH", buf, p + 28)
        out[bytes(buf[p + 46:p + 46 + nl]).decode()] = p
        p += 46 + nl + el + cl
    return out


def patch_inplace(target, src, dst):
    """Patch dex yang disimpan 'stored' TANPA mengubah susun atur zip — blok tandatangan APK
    (v2/v3) kekal di tempatnya. App sistem di partition baca-sahaja tak disemak kandungannya
    (PackageManager: skipVerify untuk scanSystemPartition), cuma sijil dibaca."""
    specs = TARGETS[target]
    buf = bytearray(open(src, "rb").read())
    zin = zipfile.ZipFile(src)
    cd = _central_entries(buf)
    done = {i: 0 for i in range(len(specs))}
    for info in zin.infolist():
        if not (info.filename.startswith("classes") and info.filename.endswith(".dex")):
            continue
        dex = Dex(zin.read(info))
        changed = []
        for i, (cls, meths, callee, _) in enumerate(specs):
            sites = find_sites(dex, OLD, cls, meths, callee)
            if not sites:
                continue
            for off, mname in sites:
                u = struct.unpack_from("<H", dex.b, off)[0]
                struct.pack_into("<H", dex.b, off, (u & 0x0FFF) | (NEW << 12))
                changed.append(mname)
            done[i] += len(sites)
        if not changed:
            continue
        if info.compress_type != zipfile.ZIP_STORED:
            print(f"[dexpatch] BATAL: {info.filename} dimampat — tak boleh patch di tempat")
            return 3
        dex.fix_checksums()
        lh = info.header_offset
        nl, el = struct.unpack_from("<HH", buf, lh + 26)
        start = lh + 30 + nl + el
        if len(dex.b) != info.file_size:
            return 3
        buf[start:start + info.file_size] = dex.b
        crc = zlib.crc32(bytes(dex.b)) & 0xFFFFFFFF
        struct.pack_into("<I", buf, lh + 14, crc)
        struct.pack_into("<I", buf, cd[info.filename] + 16, crc)
        if info.flag_bits & 0x08:  # data descriptor selepas data
            q = start + info.compress_size
            if buf[q:q + 4] == b"PK\x07\x08":
                q += 4
            struct.pack_into("<I", buf, q, crc)
        print(f"[dexpatch] {info.filename}: {changed}")
    for i, (cls, _, _, want) in enumerate(specs):
        if done[i] != want:
            print(f"[dexpatch] BATAL: {cls} dijangka {want} tapak, jumpa {done[i]}")
            return 3
    open(dst, "wb").write(buf)
    # sahkan semula: zip sah, setiap dex checksum OK, tiada lagi tapak lama
    z = zipfile.ZipFile(dst)
    if z.testzip() is not None:
        print("[dexpatch] BATAL: CRC zip gagal")
        return 3
    left = 0
    for n in z.namelist():
        if n.startswith("classes") and n.endswith(".dex"):
            d = Dex(z.read(n))
            if not d.checksums_ok():
                print(f"[dexpatch] BATAL: checksum {n}")
                return 3
            for cls, meths, callee, _ in specs:
                left += len(find_sites(d, OLD, cls, meths, callee) or [])
    if left:
        print("[dexpatch] BATAL: masih ada tapak lama")
        return 3
    print(f"[dexpatch] OK: {target} — PIN {OLD} -> {NEW}, susun atur zip & tandatangan dikekalkan")
    return 0


if __name__ == "__main__":
    if len(sys.argv) == 4 and sys.argv[1] in TARGETS:
        sys.exit(patch_inplace(sys.argv[1], sys.argv[2], sys.argv[3]))
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    sys.exit(patch_jar(sys.argv[1], sys.argv[2]))
