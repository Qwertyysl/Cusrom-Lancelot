#!/usr/bin/env python3
"""
Ubah ramdisk recovery.img (header v2): tambah sijil OTA CusRom ke otacerts.zip recovery,
supaya recovery menerima zip CusRom yang ditandatangani — kemas kini terus dari dalam ROM
(tanpa skrin "Signature verification failed").

  ramdisk.py list    <recovery.img>
  ramdisk.py addcert <recovery.img> <cert.x509.pem> <out.img>
"""
import gzip
import io
import sys
import zipfile

CERTS = "system/etc/security/otacerts.zip"
sys.path.insert(0, __import__("os").path.dirname(__file__))
import bootimg  # noqa: E402


def parse_cpio(data):
    """newc -> senarai [nama, header_fields(list), isi]"""
    out, p = [], 0
    while True:
        if data[p:p + 6] != b"070701":
            sys.exit(f"cpio rosak di {p}")
        fields = [int(data[p + 6 + 8 * i:p + 14 + 8 * i], 16) for i in range(13)]
        nsize, fsize = fields[11], fields[6]
        name = data[p + 110:p + 110 + nsize - 1].decode()
        p = (p + 110 + nsize + 3) & ~3
        body = data[p:p + fsize]
        p = (p + fsize + 3) & ~3
        if name == "TRAILER!!!":
            break
        out.append([name, fields, body])
    return out


def build_cpio(entries):
    o = io.BytesIO()
    ino = 300000
    for name, fields, body in entries + [["TRAILER!!!", [0] * 13, b""]]:
        f = list(fields)
        f[6] = len(body)
        f[11] = len(name) + 1
        if name == "TRAILER!!!":
            f = [0] * 13
            f[4] = 1
            f[11] = len(name) + 1
        o.write(b"070701" + b"".join(b"%08X" % v for v in f) + name.encode() + b"\0")
        o.write(b"\0" * ((-o.tell()) & 3))
        o.write(body)
        o.write(b"\0" * ((-o.tell()) & 3))
        ino += 1
    return o.getvalue()


def main():
    cmd, img = sys.argv[1], sys.argv[2]
    data = open(img, "rb").read()
    h, secs = bootimg.parse(data)
    raw = secs["ramdisk"]
    if raw[:2] != b"\x1f\x8b":
        sys.exit("ramdisk bukan gzip (format tidak disokong)")
    ents = parse_cpio(gzip.decompress(raw))
    if cmd == "list":
        for e in ents:
            if "security" in e[0] or "otacert" in e[0]:
                print(e[0], len(e[2]))
        print(f"{len(ents)} entri")
        return
    if cmd != "addcert":
        sys.exit(__doc__)
    cert_pem, out = open(sys.argv[3], "rb").read(), sys.argv[4]
    tgt = [e for e in ents if e[0] == CERTS]
    if not tgt:
        sys.exit(f"{CERTS} tiada dalam ramdisk")
    zin = zipfile.ZipFile(io.BytesIO(tgt[0][2]))
    zb = io.BytesIO()
    with zipfile.ZipFile(zb, "w", zipfile.ZIP_STORED) as z:
        for n in zin.namelist():
            if n != "cusrom.x509.pem":
                z.writestr(n, zin.read(n))
        z.writestr("cusrom.x509.pem", cert_pem)
    tgt[0][2] = zb.getvalue()
    print(f"[ramdisk] otacerts: {zin.namelist()} + cusrom.x509.pem")
    secs["ramdisk"] = gzip.compress(build_cpio(ents), 9, mtime=0)
    new = bootimg.build(h, secs, len(data))
    # sahkan semula
    h2, s2 = bootimg.parse(new)
    chk = parse_cpio(gzip.decompress(s2["ramdisk"]))
    z = zipfile.ZipFile(io.BytesIO([e for e in chk if e[0] == CERTS][0][2]))
    assert "cusrom.x509.pem" in z.namelist()
    assert s2["kernel"] == secs["kernel"] and s2["dtb"] == secs["dtb"] and s2["recovery_dtbo"] == secs["recovery_dtbo"]
    assert len(chk) == len(ents)
    open(out, "wb").write(new)
    print(f"[ramdisk] OK -> {out} (ramdisk {len(raw)} -> {len(secs['ramdisk'])} bait)")


if __name__ == "__main__":
    main()
