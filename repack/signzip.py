#!/usr/bin/env python3
"""
Tandatangan "whole-file" zip OTA (format signapk -w) supaya recovery mengesahkannya
dengan sijil dalam otacerts.zip. NOTA: recovery Lineage asal hanya kenal kunci Lineage, jadi zip
CusRom ditolak semasa OTA automatik (lihat AUDIT-2026-12-07.md #2).

  signzip.py sign   <in.zip> <out.zip> <kunci.pem> <sijil.x509.pem>
  signzip.py verify <zip> <sijil.x509.pem>      (logik sama seperti bootable/recovery verifier)

Format: komen EOCD = CMS SignedData (DER, detached, SHA-256, tanpa signed attributes)
        + footer 6 bait [saiz_jumlah, 0xFFFF, saiz_jumlah]. Data ditandatangani = seluruh fail
        sehingga (tidak termasuk) medan panjang komen EOCD.
"""
import hashlib
import os
import struct
import subprocess
import sys
import tempfile

EOCD = b"PK\x05\x06"


def sign(src, dst, key, cert):
    data = open(src, "rb").read()
    if data[-22:-18] != EOCD or data[-2:] != b"\0\0":
        sys.exit("zip mesti tanpa komen (EOCD di hujung fail)")
    signed = data[:-2]
    with tempfile.TemporaryDirectory() as t:
        dp, sp = os.path.join(t, "d"), os.path.join(t, "s")
        open(dp, "wb").write(signed)
        subprocess.run(["openssl", "cms", "-sign", "-binary", "-noattr", "-nosmimecap", "-md", "sha256",
                        "-in", dp, "-signer", cert, "-inkey", key, "-outform", "DER", "-out", sp],
                       check=True)
        cms = open(sp, "rb").read()
    total = len(cms) + 6
    if total > 0xFFFF:
        sys.exit("tandatangan terlalu besar")
    comment = cms + struct.pack("<HHH", total, 0xFFFF, total)
    if EOCD in comment:
        sys.exit("tandatangan mengandungi penanda EOCD (jarang) — jana semula kunci")
    with open(dst, "wb") as o:
        o.write(signed)
        o.write(struct.pack("<H", total))
        o.write(comment)
    print(f"[sign] {dst}: {len(data)} -> {len(signed) + 2 + total} bait")


def verify(path, cert):
    b = open(path, "rb").read()
    n = len(b)
    f = b[-6:]
    if f[2:4] != b"\xff\xff":
        sys.exit("tiada footer tandatangan")
    sig_start, comment = struct.unpack("<H", f[0:2])[0], struct.unpack("<H", f[4:6])[0]
    if not 6 < sig_start <= comment:
        sys.exit("footer rosak")
    eocd_size = comment + 22
    if b[n - eocd_size:n - eocd_size + 4] != EOCD:
        sys.exit("EOCD tidak di tempat dijangka")
    if EOCD in b[n - eocd_size + 4:]:
        sys.exit("penanda EOCD dalam komen")
    signed_len = n - eocd_size + 22 - 2
    cms = b[n - sig_start:n - 6]
    with tempfile.TemporaryDirectory() as t:
        dp, sp = os.path.join(t, "d"), os.path.join(t, "s")
        open(dp, "wb").write(b[:signed_len])
        open(sp, "wb").write(cms)
        r = subprocess.run(["openssl", "cms", "-verify", "-binary", "-inform", "DER", "-in", sp,
                            "-content", dp, "-certfile", cert, "-CAfile", cert, "-purpose", "any",
                            "-out", os.devnull], capture_output=True, text=True)
    print(f"[verify] sha256(data)={hashlib.sha256(b[:signed_len]).hexdigest()[:16]}… {r.stderr.strip()}")
    if r.returncode != 0:
        sys.exit(1)


if __name__ == "__main__":
    if len(sys.argv) >= 5 and sys.argv[1] == "sign":
        sign(*sys.argv[2:6])
    elif len(sys.argv) == 4 and sys.argv[1] == "verify":
        verify(sys.argv[2], sys.argv[3])
    else:
        sys.exit(__doc__)
