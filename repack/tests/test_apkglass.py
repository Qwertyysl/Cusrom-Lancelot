"""Uji apkglass dengan APK sintetik (termasuk blok tandatangan)."""
import io
import struct
import sys
import tempfile
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import apkglass as lg

LAYOUT, OLD, NEW = (x if i == 0 else x.encode() for i, x in enumerate(lg.TARGETS["launcher"]))
CLS = b"L" + OLD.replace(b".", b"/") + b";"
DEX = b"dex\n039\0" + b"L" + NEW.replace(b".", b"/") + b";" + b"x" * 101


def apk(xml=b"<" + OLD + b">", cls=CLS, sig=True):
    f = io.BytesIO()
    with zipfile.ZipFile(f, "w") as z:
        z.writestr(LAYOUT, xml, zipfile.ZIP_DEFLATED)
        z.writestr("classes.dex", b"dex\n039\0abc")
        z.writestr("classes2.dex", b"dex\n039\0" + cls)
        z.writestr("resources.arsc", b"r" * 33)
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
    rc = lg.main("launcher", tmp / "a", tmp / "d", tmp / "o")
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
    assert run(tmp_path, apk(cls=b"lain"))[0] == 3
    assert run(tmp_path, apk(sig=False))[0] == 3
    assert run(tmp_path, apk(), b"bukan dex")[0] == 3


if __name__ == "__main__":
    for f in (test_ok, test_tolak):
        with tempfile.TemporaryDirectory() as d:
            f(Path(d))
    test_utf16()
    print("test_apkglass: OK")
