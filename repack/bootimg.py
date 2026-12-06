#!/usr/bin/env python3
"""
Alat kecil untuk boot.img (header v2, macam lancelot) dan vbmeta.img.

  bootimg.py info <boot.img>
  bootimg.py replace-kernel <boot.img> <Image.gz> <out.img>
      Tukar HANYA bahagian kernel. Ramdisk, DTB, cmdline, alamat — semua kekal
      dari boot.img asal. Saiz fail dikekalkan (64 MiB) supaya muat partition.
  bootimg.py vbmeta-flags <vbmeta.img> [<out.img> --disable-verification]
      Tunjuk / set flag vbmeta (sama macam 'fastboot --disable-verification').
"""
import hashlib
import struct
import sys

MAGIC = b"ANDROID!"
# header v2: magic, kernel_size, kernel_addr, ramdisk_size, ramdisk_addr, second_size,
# second_addr, tags_addr, page_size, header_version, os_version, name[16], cmdline[512],
# id[32], extra_cmdline[1024], recovery_dtbo_size, recovery_dtbo_offset(Q), header_size,
# dtb_size, dtb_addr(Q)
HDR = struct.Struct("<8s10I16s512s32s1024sIQIIQ")


def pad(n, page):
    return (page - n % page) % page


def parse(data):
    if data[:8] != MAGIC:
        sys.exit("bukan boot.img Android")
    f = list(HDR.unpack_from(data, 0))
    h = dict(zip(["magic", "kernel_size", "kernel_addr", "ramdisk_size", "ramdisk_addr",
                  "second_size", "second_addr", "tags_addr", "page_size", "header_version",
                  "os_version", "name", "cmdline", "id", "extra_cmdline", "recovery_dtbo_size",
                  "recovery_dtbo_offset", "header_size", "dtb_size", "dtb_addr"], f))
    if h["header_version"] != 2:
        sys.exit(f"header v{h['header_version']} — alat ini hanya untuk v2 (lancelot)")
    page = h["page_size"]
    off = page  # header ambil satu page
    secs = {}
    for name in ("kernel", "ramdisk", "second", "recovery_dtbo", "dtb"):
        size = h[f"{name}_size"]
        secs[name] = data[off:off + size]
        off += size + pad(size, page)
    h["_end"] = off
    return h, secs


def build(h, secs, total_size):
    page = h["page_size"]
    sha = hashlib.sha1()
    for name in ("kernel", "ramdisk", "second", "recovery_dtbo", "dtb"):
        sha.update(secs[name])
        sha.update(struct.pack("<I", len(secs[name])))
    h = dict(h)
    for name in ("kernel", "ramdisk", "second", "recovery_dtbo", "dtb"):
        h[f"{name}_size"] = len(secs[name])
    h["id"] = sha.digest().ljust(32, b"\0")
    if h["recovery_dtbo_size"]:
        # offset mutlak recovery_dtbo dalam imej berubah bila saiz kernel/ramdisk berubah
        o = page
        for name in ("kernel", "ramdisk", "second"):
            o += len(secs[name]) + pad(len(secs[name]), page)
        h["recovery_dtbo_offset"] = o
    hdr = HDR.pack(h["magic"], h["kernel_size"], h["kernel_addr"], h["ramdisk_size"],
                   h["ramdisk_addr"], h["second_size"], h["second_addr"], h["tags_addr"],
                   h["page_size"], h["header_version"], h["os_version"], h["name"], h["cmdline"],
                   h["id"], h["extra_cmdline"], h["recovery_dtbo_size"], h["recovery_dtbo_offset"],
                   h["header_size"], h["dtb_size"], h["dtb_addr"])
    out = bytearray(hdr + b"\0" * pad(len(hdr), page))
    for name in ("kernel", "ramdisk", "second", "recovery_dtbo", "dtb"):
        out += secs[name] + b"\0" * pad(len(secs[name]), page)
    if len(out) > total_size:
        sys.exit(f"boot.img baru ({len(out)}) lebih besar dari partition ({total_size})")
    # AVB footer lama sengaja dibuang (tak sah lagi bila kernel bertukar);
    # vbmeta di-set --disable-verification oleh langkah repack.
    return bytes(out) + b"\0" * (total_size - len(out))


def info(path):
    data = open(path, "rb").read()
    h, secs = parse(data)
    print(f"header v{h['header_version']}  page {h['page_size']}  fail {len(data)} bait")
    for n, s in secs.items():
        print(f"  {n:14} {len(s):>10} bait")
    print(f"  cmdline: {h['cmdline'].rstrip(b'\\0').decode(errors='replace')}")
    avb = data[-64:]
    print(f"  AVB footer: {'ada' if avb[:4] == b'AVBf' else 'tiada'}")


def replace_kernel(boot, kernel, out):
    data = open(boot, "rb").read()
    h, secs = parse(data)
    k = open(kernel, "rb").read()
    if k[:2] != b"\x1f\x8b":
        sys.exit("kernel bukan Image.gz (gzip) — lancelot guna Image.gz")
    secs["kernel"] = k
    open(out, "wb").write(build(h, secs, len(data)))
    print(f"[boot] kernel {h['kernel_size']} -> {len(k)} bait, ditulis {out}")


def vbmeta_flags(path, out=None, disable=False):
    data = bytearray(open(path, "rb").read())
    if data[:4] != b"AVB0":
        sys.exit("bukan vbmeta.img")
    flags = struct.unpack_from(">I", data, 120)[0]
    print(f"[vbmeta] flags sekarang: {flags} (1=hashtree off, 2=verification off)")
    if out:
        if disable:
            flags |= 2
        struct.pack_into(">I", data, 120, flags)
        open(out, "wb").write(data)
        print(f"[vbmeta] flags baru: {flags} -> {out}")


if __name__ == "__main__":
    a = sys.argv[1:]
    if len(a) == 2 and a[0] == "info":
        info(a[1])
    elif len(a) == 4 and a[0] == "replace-kernel":
        replace_kernel(*a[1:])
    elif len(a) >= 2 and a[0] == "vbmeta-flags":
        vbmeta_flags(a[1], a[2] if len(a) > 2 else None, "--disable-verification" in a)
    else:
        sys.exit(__doc__)
