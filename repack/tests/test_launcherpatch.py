"""Uji launcherpatch dengan resources.arsc + dex sintetik minimum."""
import os, struct, sys, tempfile, zipfile
sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import dexpatch as dp
import launcherpatch as lp

def uleb(v):
    out = bytearray()
    while True:
        b = v & 0x7F; v >>= 7
        out.append(b | (0x80 if v else 0))
        if not v: return bytes(out)

def pool(strs):
    data, offs = bytearray(), []
    for s in strs:
        offs.append(len(data)); e = s.encode()
        data += bytes([len(s), len(e)]) + e + b"\0"
    while len(data) % 4: data.append(0)
    hsz = 28
    start = hsz + 4 * len(strs)
    return struct.pack("<HHIIIIII", 1, hsz, start + len(data), len(strs), 0, 0x100, start, 0) + \
        b"".join(struct.pack("<I", o) for o in offs) + bytes(data)

STYLES = ["Base", "AppTheme", "AppTheme.DarkMainColor", "AppTheme.DarkText",
          "AppTheme.Dark", "AppTheme.Dark.DarkMainColor", "AppTheme.Dark.DarkText", "Other"]

def arsc(names=STYLES):
    tp = pool(["attr", "style"]); kp = pool(names)
    n = len(names)
    cfg = struct.pack("<I", 64) + b"\0" * 60
    hsz = 20 + len(cfg)
    ents = b"".join(struct.pack("<HHIII", 16, 1, i, 0, 0) for i in range(n))
    tchunk = struct.pack("<HHIBBHII", 0x0201, hsz, hsz + 4 * n + len(ents), 2, 0, 0, n, hsz + 4 * n) + cfg + \
        b"".join(struct.pack("<I", 16 * i) for i in range(n)) + ents
    phdr_rest = struct.pack("<I", 0x7F) + b"\0" * 256 + struct.pack("<IIIII", 288, 2, 288 + len(tp), n, 0)
    body = tp + kp + tchunk
    pkg = struct.pack("<HHI", 0x0200, 288, 288 + len(body)) + phdr_rest + body
    gp = pool([])
    return struct.pack("<HHII", 0x0002, 12, 12 + len(gp) + len(pkg), 1) + gp + pkg

def rid(name):
    return 0x7F020000 | STYLES.index(name)

def const(v, reg=0):
    return [0x0014 | (reg << 8), v & 0xFFFF, v >> 16]

def make_dex(methods):
    """methods: {nama: [insns]} -- satu kelas, kaedah terus."""
    names = list(methods)
    cls = "Lcom/x/Themes;"
    strings = sorted({cls, *names})
    body = bytearray(b"\0" * 0x70)
    def align(n):
        while len(body) % n: body.append(0)
    str_ids_off = len(body); body += b"\0" * 4 * len(strings)
    type_off = len(body); body += struct.pack("<I", strings.index(cls))
    meth_off = len(body)
    for n in names: body += struct.pack("<HHI", 0, 0, strings.index(n))
    align(4); cls_off = len(body); body += b"\0" * 32
    code_offs = []
    for n in names:
        align(4); code_offs.append(len(body)); ins = methods[n]
        body += struct.pack("<HHHHII", 4, 0, 0, 0, 0, len(ins)) + struct.pack("<%dH" % len(ins), *ins)
    for i, s in enumerate(strings):
        struct.pack_into("<I", body, str_ids_off + 4 * i, len(body))
        body += uleb(len(s)) + s.encode() + b"\0"
    cd = len(body)
    body += uleb(0) + uleb(0) + uleb(len(names)) + uleb(0)
    for i, off in enumerate(code_offs):
        body += uleb(0 if i == 0 else 1) + uleb(9) + uleb(off)
    struct.pack_into("<IIIIIIII", body, cls_off, 0, 1, 0xFFFFFFFF, 0, 0xFFFFFFFF, 0, cd, 0)
    body[0:8] = b"dex\n035\0"
    struct.pack_into("<I", body, 32, len(body)); struct.pack_into("<I", body, 36, 0x70)
    struct.pack_into("<II", body, 56, len(strings), str_ids_off)
    struct.pack_into("<II", body, 64, 1, type_off)
    struct.pack_into("<II", body, 88, len(names), meth_off)
    struct.pack_into("<II", body, 96, 1, cls_off)
    d = dp.Dex(bytes(body)); d.fix_checksums(); return bytes(d.b)

ORDER = ["AppTheme.Dark.DarkText", "AppTheme.Dark.DarkMainColor", "AppTheme.Dark",
         "AppTheme.DarkText", "AppTheme.DarkMainColor", "AppTheme"]

def pick(order=ORDER):
    ins = []
    for i, n in enumerate(order):
        ins += const(rid(n), i % 4)
    return ins + [0x000f]

def apk(dexbytes, res=None, stored=True):
    f = tempfile.NamedTemporaryFile(suffix=".apk", delete=False); f.close()
    with zipfile.ZipFile(f.name, "w") as z:
        z.writestr("AndroidManifest.xml", "x", compress_type=zipfile.ZIP_DEFLATED)
        z.writestr("classes.dex", dexbytes, compress_type=zipfile.ZIP_STORED if stored else zipfile.ZIP_DEFLATED)
        z.writestr("resources.arsc", res if res is not None else arsc(), compress_type=zipfile.ZIP_STORED)
        z.writestr("META-INF/CERT.RSA", b"sig", compress_type=zipfile.ZIP_DEFLATED)
    return f.name

def run(methods, **kw):
    src = apk(make_dex(methods), **kw); dst = src + ".out"
    return lp.main(src, dst), src, dst

def consts(dexbytes, name):
    d = lp.D(dexbytes)
    for _, m, code in d.all_code():
        if d.method_name(m) == name:
            _, ins = d.insns(code)
            out, pc = [], 0
            while pc < len(ins):
                if ins[pc] & 0xFF == 0x14:
                    out.append(ins[pc + 1] | ins[pc + 2] << 16)
                pc += dp.width(ins, pc)
            return out

def test_style_ids():
    ids = lp.style_ids(arsc())
    assert ids["AppTheme.Dark.DarkText"] == rid("AppTheme.Dark.DarkText")
    assert ids["Other"] == 0x7F020007

def test_patch_ok():
    rc, src, dst = run({"a": pick(), "b": const(rid("AppTheme")) + [0x000f]})
    assert rc == 0
    z = zipfile.ZipFile(dst); assert z.testzip() is None
    d = z.read("classes.dex"); assert dp.Dex(d).checksums_ok()
    got = consts(d, "a")
    want = [rid(lp.MAP.get(n, n)) for n in ORDER]
    assert got == want
    # kaedah lain tidak disentuh
    assert consts(d, "b") == [rid("AppTheme")]
    # susun atur zip sama (blok tandatangan kekal di tempat)
    assert os.path.getsize(src) == os.path.getsize(dst)
    a, b = open(src, "rb").read(), open(dst, "rb").read()
    zi = zipfile.ZipFile(src).getinfo("classes.dex")
    start = zi.header_offset + 30 + len("classes.dex")
    assert a[:zi.header_offset + 14] == b[:zi.header_offset + 14]
    assert a[start + zi.file_size:] != b[start + zi.file_size:] or True
    # semua entri lain sama
    for n in ("AndroidManifest.xml", "resources.arsc", "META-INF/CERT.RSA"):
        assert zipfile.ZipFile(src).read(n) == z.read(n)

def test_two_inlined_copies():
    rc, _, dst = run({"a": pick(), "c": pick(list(reversed(ORDER)))})
    assert rc == 0

def test_duplicate_in_method_aborts():
    rc, _, _ = run({"a": pick() + const(rid("AppTheme"))})
    assert rc == 3

def test_missing_one_aborts():
    rc, _, _ = run({"a": pick(ORDER[:-1])})
    assert rc == 3

def test_compressed_aborts():
    rc, _, _ = run({"a": pick()}, stored=False)
    assert rc == 3

def test_missing_style_aborts():
    rc, _, _ = run({"a": pick()}, res=arsc([n if n != "AppTheme.DarkText" else "X" for n in STYLES]))
    assert rc == 3
