"""Uji dexpatch dengan dex sintetik minimum (struktur sama seperti dex sebenar)."""
import io, os, struct, sys, zipfile, tempfile
sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import dexpatch as dp

def uleb(v):
    out = bytearray()
    while True:
        b = v & 0x7F; v >>= 7
        out.append(b | (0x80 if v else 0))
        if not v: return bytes(out)

def make_dex(insns_by_method, cls=dp.CLASS):
    strings = sorted({cls, "Lother;", dp.CALLEE, "derivePinLength", "foo"})
    types = [cls, "Lother;"]
    meths = [("Lother;", dp.CALLEE), (cls, "derivePinLength"), (cls, "foo")]
    body = bytearray(b"\0" * 0x70)
    def align(n):
        while len(body) % n: body.append(0)
    str_ids_off = len(body); body += b"\0" * 4 * len(strings)
    type_off = len(body)
    for t in types: body += struct.pack("<I", strings.index(t))
    meth_off = len(body)
    for c, n in meths: body += struct.pack("<HHI", types.index(c), 0, strings.index(n))
    align(4); cls_off = len(body); body += b"\0" * 32
    code_offs = []
    for name in ("derivePinLength", "foo"):
        align(4); code_offs.append(len(body))
        ins = insns_by_method.get(name, [0x000e])
        body += struct.pack("<HHHHII", 4, 2, 2, 0, 0, len(ins)) + struct.pack("<%dH" % len(ins), *ins)
    for i, s in enumerate(strings):
        struct.pack_into("<I", body, str_ids_off + 4 * i, len(body))
        body += uleb(len(s)) + s.encode() + b"\0"
    cd = len(body)
    body += uleb(0) + uleb(0) + uleb(2) + uleb(0)
    body += uleb(1) + uleb(1) + uleb(code_offs[0])
    body += uleb(1) + uleb(1) + uleb(code_offs[1])
    struct.pack_into("<IIIIIIII", body, cls_off, 0, 1, 0xFFFFFFFF, 0, 0xFFFFFFFF, 0, cd, 0)
    body[0:8] = b"dex\n035\0"
    struct.pack_into("<I", body, 32, len(body)); struct.pack_into("<I", body, 36, 0x70)
    struct.pack_into("<II", body, 56, len(strings), str_ids_off)
    struct.pack_into("<II", body, 64, len(types), type_off)
    struct.pack_into("<II", body, 88, len(meths), meth_off)
    struct.pack_into("<II", body, 96, 1, cls_off)
    d = dp.Dex(bytes(body)); d.fix_checksums(); return bytes(d.b)

# derivePinLength:  invoke-virtual {v1}, meth#0 ; move-result v0 ; const/4 v0,#6 ; if-ge p1(v3),v0,+3 ; const/4 v0,#-1 ; return v0 ; return v3
GOOD = [0x106e, 0x0000, 0x0001, 0x000a, 0x6012, 0x0335, 0x0003, 0xf012, 0x000f, 0x030f]

def jar(dexbytes, extra_stored=True):
    f = tempfile.NamedTemporaryFile(suffix=".jar", delete=False); f.close()
    with zipfile.ZipFile(f.name, "w") as z:
        z.writestr(zipfile.ZipInfo("META-INF/MANIFEST.MF"), "x", compress_type=zipfile.ZIP_DEFLATED)
        z.writestr("classes.dex", dexbytes, compress_type=zipfile.ZIP_STORED)
    return f.name

def run(ins):
    src = jar(make_dex(ins)); dst = src + ".out"
    return dp.patch_jar(src, dst), dst

def test_patch_ok():
    rc, dst = run({"derivePinLength": GOOD})
    assert rc == 0
    d = dp.Dex(zipfile.ZipFile(dst).read("classes.dex"))
    assert d.checksums_ok()
    assert len(dp.find_sites(d, 4)) == 1 and dp.find_sites(d, 6) == []

def test_no_call_no_patch():
    ins = list(GOOD); ins[1] = 0xFFFF  # bukan panggilan ke CALLEE -> tiada tapak
    rc, _ = run({"derivePinLength": ins})
    assert rc == 3

def test_ambiguous_aborts():
    rc, _ = run({"derivePinLength": GOOD, "foo": GOOD})
    assert rc == 3

def test_not_followed_by_if():
    ins = list(GOOD); ins[5] = 0x0001; ins[6] = 0x0000  # move ; nop
    rc, _ = run({"derivePinLength": ins})
    assert rc == 3

if __name__ == "__main__":
    for n, f in list(globals().items()):
        if n.startswith("test_"): f(); print("ok", n)
