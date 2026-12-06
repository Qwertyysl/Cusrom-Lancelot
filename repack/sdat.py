#!/usr/bin/env python3
"""
Tukar antara format block-OTA Android (*.new.dat + *.transfer.list) dan imej raw.

  sdat.py unpack <x.transfer.list> <x.new.dat> <out.img>
  sdat.py pack   <in.img> <out_prefix>          -> out_prefix.new.dat + out_prefix.transfer.list

Format transfer list v4 (digunakan oleh recovery AOSP/LineageOS):
  baris 1: versi, 2: jumlah blok ditulis, 3: stash entries, 4: max stash blocks
  kemudian arahan: erase|new|zero <rangeset>   (rangeset = "N,a,b,c,d,..." pasangan [a,b))
"""
import sys

BS = 4096


def parse_ranges(s):
    v = [int(x) for x in s.split(",")]
    n = v[0]
    assert n == len(v) - 1 and n % 2 == 0, f"rangeset rosak: {s[:60]}"
    return [(v[i], v[i + 1]) for i in range(1, n + 1, 2)]


def fmt_ranges(rs):
    flat = [x for r in rs for x in r]
    return ",".join(str(x) for x in [len(flat)] + flat)


def split_blocks(ranges, limit):
    """Pecah senarai julat kepada kumpulan yang setiap satunya <= limit blok."""
    out, cur, n = [], [], 0
    for a, b in ranges:
        while a < b:
            take = min(b - a, limit - n)
            cur.append((a, a + take))
            n += take
            a += take
            if n == limit:
                out.append(cur)
                cur, n = [], 0
    if cur:
        out.append(cur)
    return out


def unpack(tl, dat, out):
    lines = open(tl).read().splitlines()
    ver = int(lines[0])
    if ver < 2:
        sys.exit("transfer list versi < 2 tidak disokong")
    cmds = [l.split(" ", 1) for l in lines[4:] if l.strip()]
    max_blk = 0
    for c, r in cmds:
        if c in ("new", "zero", "erase"):
            for a, b in parse_ranges(r):
                max_blk = max(max_blk, b)
        else:
            sys.exit(f"arahan '{c}' tidak disokong (bukan full OTA?)")
    with open(dat, "rb") as src, open(out, "wb") as dst:
        dst.truncate(max_blk * BS)
        for c, r in cmds:
            if c != "new":
                continue
            for a, b in parse_ranges(r):
                dst.seek(a * BS)
                left = (b - a) * BS
                while left:
                    chunk = src.read(min(left, 1 << 22))
                    if not chunk:
                        sys.exit("new.dat terlalu pendek")
                    dst.write(chunk)
                    left -= len(chunk)
    print(f"[sdat] {out}: {max_blk} blok ({max_blk * BS // (1 << 20)} MiB)")


def pack(img, prefix):
    zero = bytes(BS)
    ranges, cur = [], None
    nblk = 0
    with open(img, "rb") as f:
        while True:
            blk = f.read(BS)
            if not blk:
                break
            if len(blk) < BS:
                sys.exit("saiz imej bukan gandaan 4096")
            if blk != zero:
                if cur is not None and cur[1] == nblk:
                    cur[1] += 1
                else:
                    cur = [nblk, nblk + 1]
                    ranges.append(cur)
            nblk += 1
    data_blocks = sum(b - a for a, b in ranges)
    zero_ranges, prev = [], 0
    for a, b in ranges:
        if a > prev:
            zero_ranges.append((prev, a))
        prev = b
    if prev < nblk:
        zero_ranges.append((prev, nblk))
    with open(img, "rb") as f, open(prefix + ".new.dat", "wb") as out:
        for a, b in ranges:
            f.seek(a * BS)
            out.write(f.read((b - a) * BS))
    lines = ["4", str(data_blocks), "0", "0"]
    # Sama seperti AOSP: setiap arahan 'new' maksimum 1024 blok
    for chunk in split_blocks(ranges, 1024):
        lines.append(f"new {fmt_ranges(chunk)}")
    for i in range(0, len(zero_ranges), 500):
        lines.append(f"zero {fmt_ranges(zero_ranges[i:i + 500])}")
    open(prefix + ".transfer.list", "w").write("\n".join(lines) + "\n")
    print(f"[sdat] {prefix}: {nblk} blok, {data_blocks} berdata")


if __name__ == "__main__":
    if len(sys.argv) == 5 and sys.argv[1] == "unpack":
        unpack(*sys.argv[2:])
    elif len(sys.argv) == 4 and sys.argv[1] == "pack":
        pack(*sys.argv[2:])
    else:
        sys.exit(__doc__)
