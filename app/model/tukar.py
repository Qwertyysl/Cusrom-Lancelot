#!/usr/bin/env python3
"""u2netp.onnx (U^2-Net kecil, Apache-2.0, github.com/xuebinqin/U-2-Net) -> subjek.bin untuk app/rust/core/src/subject.rs.

Guna: tukar.py u2netp.onnx subjek.bin
Hanya cabang keluaran akhir dikekalkan; pemberat disimpan f16. Saiz masukan tetap 320x320.

Format (LE): "CRS1", u32 bil tensor, u32 bil operasi; setiap operasi 8 x u32:
  1 conv   : keluar, masuk, saluran masuk, saluran keluar, kernel, dilasi, relu   (pemberat menyusul mengikut turutan)
  2 pool   : keluar, masuk
  3 resize : keluar, masuk, sisi keluar
  4 cantum : keluar, bilangan masukan, kemudian bilangan itu x u32 (dilapik kepada gandaan 8)
  5 tambah : keluar, a, b
Selepas operasi: pemberat f16 (conv: berat kemudian bias). Tensor 0 = gambar, tensor terakhir = sebelum sigmoid."""
import struct
import sys

import numpy as np

from onnxmini import load


def main(src, dst):
    nodes, init, ins, outs = load(src)
    by = {o: n for n in nodes for o in n[2]}
    need, st = set(), [by[outs[0]][1][0]]
    final = st[0]
    while st:
        t = st.pop()
        if t in need or t not in by:
            continue
        need.add(t)
        n = by[t]
        st += n[1][:1] if n[0] in ("Resize", "Conv") else n[1]
    side = {next(i for i in ins if i not in init): 320}
    ids = {k: 0 for k in side}
    alias, ops, blob = {}, [], []
    r = lambda t: alias.get(t, t)

    def target(n):                                     # saiz Resize: ikut tensor yang bentuknya dirujuk
        seen, s = set(), [x for x in n[1][1:] if x]
        while s:
            t = s.pop()
            if t in seen or t not in by:
                continue
            seen.add(t)
            m = by[t]
            if m[0] == "Shape" and r(m[1][0]) != r(n[1][0]):
                return side[r(m[1][0])]
            s += m[1]
        raise SystemExit("saiz Resize tidak dijumpai")

    relu = {n[1][0]: n[2][0] for n in nodes if n[0] == "Relu"}
    for n in nodes:
        op, i, o, a = n[0], n[1], n[2][0], n[3]
        if o not in need or op in ("Constant", "Shape", "Gather", "Unsqueeze", "Slice", "Cast"):
            continue
        if op == "Relu":
            assert alias.get(o) == i[0]
            continue
        ids[o] = len(ids)
        if op == "Conv":
            d, t, w = init[i[1]]
            bd, bt, b = init[i[2]]
            assert t == bt == 1 and d[2] == d[3] and a["pads"][0] == a["dilations"][0] * (d[2] // 2)
            side[o] = side[r(i[0])]
            ops.append([1, ids[o], ids[r(i[0])], d[1], d[0], d[2], a["dilations"][0], int(o in relu)])
            blob += [np.frombuffer(w, "<f4").astype("<f2").tobytes(), np.frombuffer(b, "<f4").astype("<f2").tobytes()]
            if o in relu:
                alias[relu[o]] = o
        elif op == "MaxPool":
            side[o] = (side[r(i[0])] + 1) // 2
            ops.append([2, ids[o], ids[r(i[0])]])
        elif op == "Resize":
            assert a["mode"] == "linear" and a["coordinate_transformation_mode"] in ("pytorch_half_pixel", "align_corners"), a
            assert a["coordinate_transformation_mode"] == "pytorch_half_pixel", a
            side[o] = target(n)
            ops.append([3, ids[o], ids[r(i[0])], side[o]])
        elif op == "Concat":
            side[o] = side[r(i[0])]
            ops.append([4, ids[o], len(i)] + [ids[r(x)] for x in i])
        elif op == "Add":
            side[o] = side[r(i[0])]
            ops.append([5, ids[o], ids[r(i[0])], ids[r(i[1])]])
        else:
            raise SystemExit(op)
    assert ids[final] == len(ids) - 1 and side[final] == 320
    body = b"".join(struct.pack(f"<{len(x)}I", *x) + b"\0" * (4 * (-len(x) % 8)) for x in ops)
    open(dst, "wb").write(b"CRS1" + struct.pack("<II", len(ids), len(ops)) + body + b"".join(blob))
    macs = sum(op[3] * op[4] * op[5] ** 2 * list(side.values())[op[1]] ** 2 for op in ops if op[0] == 1)
    print(len(ids), "tensor,", len(ops), "operasi,", round(macs / 1e9, 2), "GMAC")


if __name__ == "__main__":
    main(*sys.argv[1:])
