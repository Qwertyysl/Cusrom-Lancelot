"""Uji gantikelas dengan APK sintetik (termasuk blok tandatangan)."""
import io
import struct
import sys
import tempfile
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import gantikelas as lg

lg.KAEDAH["sysui"] = ()   # dex tiruan tiada kelas SystemUI; semakan kaedah diuji pada APK sebenar dalam CI
LAYOUT, OLD, NEW = (x if i == 0 else x.encode() for i, x in enumerate(lg.TARGETS["sysui"]))
CLS = "L" + OLD.decode().replace(".", "/") + ";"
DEX = b"dex\n039\0" + b"L" + NEW.replace(b".", b"/") + b";" + b"x" * 101


def dex(cls=CLS, flag=0x1, hujah=lg.PEMBINA, tambah=lg.PERLU["sysui"][0]):
    """Dex paling kecil: satu kelas dengan satu pembina."""
    ss = ["<init>", cls, *hujah, *tambah]
    so, to = 112, 112 + 4 * len(ss)
    po = to + 4 * (1 + len(hujah))
    mo = po + 12
    co = mo + 8
    ho = co + 32                                    # senarai hujah, data kelas, kemudian teks
    b = struct.pack("<I", len(hujah)) + b"".join(struct.pack("<H", 1 + i) for i in range(len(hujah)))
    do = ho + len(b)
    b += bytes([0, 0, 1, 0, 0, 1, 0])               # 1 kaedah langsung: indeks 0, awam, tiada kod
    off = []
    for x in ss:
        off.append(ho + len(b))
        b += bytes([len(x)]) + x.encode() + b"\0"
    h = bytearray(112)
    h[:8] = b"dex\n039\0"
    for at, v in ((56, len(ss)), (60, so), (64, 1 + len(hujah)), (68, to), (72, 1), (76, po), (88, 1), (92, mo), (96, 1), (100, co)):
        struct.pack_into("<I", h, at, v)
    return (bytes(h) + b"".join(struct.pack("<I", o) for o in off) + b"".join(struct.pack("<I", 1 + i) for i in range(1 + len(hujah)))
            + struct.pack("<III", 0, 0, ho) + struct.pack("<HHI", 0, 0, 0) + struct.pack("<8I", 0, flag, 0, 0, 0, 0, do, 0) + b)


def apk(xml=b"<" + OLD + b">", kod=None, sig=True, arsc=b"r" + b" ".join(x.encode() for x in lg.PERLU["sysui"][1])):
    f = io.BytesIO()
    with zipfile.ZipFile(f, "w") as z:
        z.writestr(LAYOUT, xml, zipfile.ZIP_DEFLATED)
        z.writestr("classes.dex", dex("Llain;", tambah=()))
        z.writestr("classes2.dex", dex() if kod is None else kod)
        z.writestr("resources.arsc", arsc)
    b = f.getvalue()
    if not sig:
        return b
    e = b.rfind(b"PK\x05\x06")
    size, cd = struct.unpack_from("<II", b, e + 12)
    body = b"SIJIL" * 20
    n = len(body) + 24
    block = struct.pack("<Q", n) + body + struct.pack("<Q", n) + lg.MAGIC
    end = bytearray(b[e:])
    struct.pack_into("<I", end, 16, cd + len(block))
    return b[:cd] + block + b[cd:e] + bytes(end)


def run(tmp, data, dex=DEX):
    (tmp / "a").write_bytes(data)
    (tmp / "d").write_bytes(dex)
    rc = lg.main("sysui", tmp / "a", tmp / "d", tmp / "o")
    return rc, (tmp / "o").read_bytes() if rc == 0 else None


def test_ok(tmp_path):
    rc, o = run(tmp_path, apk())
    assert rc == 0
    z = zipfile.ZipFile(io.BytesIO(o))
    assert z.testzip() is None
    assert z.read("classes3.dex") == DEX and NEW in z.read(LAYOUT) and OLD not in z.read(LAYOUT)
    # blok tandatangan kekal betul-betul sebelum central directory
    e = o.rfind(b"PK\x05\x06")
    cd = struct.unpack_from("<I", o, e + 16)[0]
    assert o[cd - 16:cd] == lg.MAGIC and b"SIJIL" * 20 in o[cd - 124:cd]
    i = z.getinfo("classes3.dex")
    nl, el = struct.unpack_from("<HH", o, i.header_offset + 26)
    assert (i.header_offset + 30 + nl + el) % 4 == 0
    assert run(tmp_path, o)[0] == 3          # tidak boleh ditampal dua kali


def test_utf16():
    x = b"\x01" + OLD.decode().encode("utf-16-le")
    assert lg.swap(x, OLD.decode(), NEW.decode()) == b"\x01" + NEW.decode().encode("utf-16-le")


def test_tolak(tmp_path):
    assert run(tmp_path, apk(xml=b"<lain>"))[0] == 3
    assert run(tmp_path, apk(xml=(b"<" + OLD + b">") * 2))[0] == 3
    assert run(tmp_path, apk(kod=dex("Llain/Kelas;")))[0] == 3
    assert run(tmp_path, apk(kod=dex(flag=0x11)))[0] == 3                      # kelas final
    assert run(tmp_path, apk(kod=dex(hujah=lg.PEMBINA[:1])))[0] == 3           # pembina lain
    assert run(tmp_path, apk(kod=dex(tambah=())))[0] == 3                      # medan jam tiada
    assert run(tmp_path, apk(arsc=b"kosong"))[0] == 3
    assert run(tmp_path, apk(sig=False))[0] == 3
    assert run(tmp_path, apk(), b"bukan dex")[0] == 3


if __name__ == "__main__":
    for f in (test_ok, test_tolak):
        with tempfile.TemporaryDirectory() as d:
            f(Path(d))
    test_utf16()
    print("gantikelas.py: LULUS")
