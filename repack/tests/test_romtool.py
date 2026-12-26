"""Banding romtool (Rust) dengan skrip Python: kod keluar dan fail output mesti sama.

    test_romtool.py <romtool>        perlukan e2fsprogs dan openssl
"""
import copy, gzip, hashlib, json, os, random, shutil, struct, subprocess, sys, tempfile, zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPACK = HERE.parent
sys.path[:0] = [str(HERE), str(REPACK)]
import test_dexpatch as td
import test_launcherpatch as tl

ROMTOOL = os.path.abspath(sys.argv[1]) if len(sys.argv) == 2 else sys.exit(__doc__)
ENV = dict(os.environ, E2FSPROGS_FAKE_TIME="1700000000")
RND = random.Random(7)
T = Path(tempfile.mkdtemp())
bad = 0


def pair(name, script, args, outs=(), inplace=None):
    """Jalankan kedua-dua versi dalam folder berasingan; `{}` dalam args = folder itu."""
    global bad
    res = []
    for kind in ("py", "rs"):
        d = T / kind
        shutil.rmtree(d, ignore_errors=True)
        d.mkdir()
        if inplace:
            shutil.copy(inplace, d / "img")
        cmd = [sys.executable, "-I", str(REPACK / f"{script}.py")] if kind == "py" else [ROMTOOL, script]
        r = subprocess.run(cmd + [str(a).replace("{}", str(d)) for a in args], env=ENV, capture_output=True, text=True)
        res.append((r.returncode, [(d / o).read_bytes() if (d / o).exists() else None for o in outs], r.stdout + r.stderr))
    (pc, po, pl), (rc, ro, rl) = res
    # gagal: kod mesti sama; fail separa jalan tidak dibanding
    same = pc == rc and (pc != 0 or (po == ro and all(o is not None for o in po)))
    print(f"{'ok  ' if same else 'BEZA'} {name}: python {pc}, rust {rc}")
    if not same:
        bad += 1
        print("  python:", pl[-600:], "\n  rust:", rl[-600:])


def sdat():
    for n, density in [(0, 0), (3000, 0), (3000, 1), (9000, .5), (9000, .98), (5000, .02)]:
        p = T / "in.img"
        with open(p, "wb") as f:
            for _ in range(n):
                f.write(RND.randbytes(4096) if RND.random() < density else bytes(4096))
        pair(f"sdat pack {n} blok, {density}", "sdat", ["pack", p, "{}/o"], ["o.new.dat", "o.transfer.list"])
        d = T / "keep"
        d.mkdir(exist_ok=True)
        subprocess.run([ROMTOOL, "sdat", "pack", p, d / "o"], check=True, stdout=subprocess.DEVNULL)
        pair("sdat unpack", "sdat", ["unpack", d / "o.transfer.list", d / "o.new.dat", "{}/img"], ["img"])
        if n and (T / "rs/img").read_bytes() != p.read_bytes():
            sys.exit("unpack(pack(x)) != x")
    (T / "keep/o.transfer.list").write_text("4\n1\n0\n0\nmove 2,0,1\n")
    pair("sdat arahan asing", "sdat", ["unpack", T / "keep/o.transfer.list", T / "keep/o.new.dat", "{}/img"])


def boot():
    page = 2048
    secs = [gzip.compress(RND.randbytes(70000)), RND.randbytes(30001), b"", RND.randbytes(5000), RND.randbytes(4096)]
    h = bytearray(page)
    h[:8] = b"ANDROID!"
    struct.pack_into("<I", h, 36, page)
    struct.pack_into("<I", h, 40, 2)
    h[64:80] = b"console=ttyS0 ab"
    struct.pack_into("<I", h, 1644, 1660)
    body = b""
    for s, o in zip(secs, (8, 16, 24, 1632, 1648)):
        struct.pack_into("<I", h, o, len(s))
        if o == 1632:
            struct.pack_into("<Q", h, 1636, page + len(body))
        body += s + bytes(-len(s) % page)
    img, k, big, raw = (T / n for n in ("boot.img", "k.gz", "big.gz", "raw"))
    img.write_bytes((bytes(h) + body).ljust(262144, b"\0"))
    k.write_bytes(gzip.compress(RND.randbytes(90000)))
    big.write_bytes(gzip.compress(RND.randbytes(300000)))
    raw.write_bytes(b"MZ" + bytes(1000))
    for n, f in (("", k), (" terlalu besar", big), (" bukan gzip", raw)):
        pair(f"replace-kernel{n}", "bootimg", ["replace-kernel", img, f, "{}/o"], ["o"])
    pair("replace-kernel bukan boot", "bootimg", ["replace-kernel", raw, k, "{}/o"], ["o"])
    vb = T / "vbmeta"
    vb.write_bytes(b"AVB0" + RND.randbytes(4092))
    pair("vbmeta-flags", "bootimg", ["vbmeta-flags", vb, "{}/o", "--disable-verification"], ["o"])


def ext4():
    base, tree, tree2 = T / "base.img", T / "tree", T / "tree2"
    for f in ("etc/a.conf", "etc/init/x.rc", "bin/alat", "bin/s.sh", "app/Satu Dua/Satu.apk", "etc/c=d.txt"):
        (tree / f).parent.mkdir(parents=True, exist_ok=True)
        (tree / f).write_bytes(RND.randbytes(RND.randrange(1, 90000)))
    for f in ("etc/a.conf", "app/Baru/oat/b.odex", "app/Baru/Baru.apk"):
        (tree2 / f).parent.mkdir(parents=True, exist_ok=True)
        (tree2 / f).write_bytes(RND.randbytes(5000))
    subprocess.run(["mke2fs", "-q", "-t", "ext4", "-b", "4096", "-O", "^has_journal", "-d", tree, base, "16M"],
                   env=ENV, check=True)
    pair("ext4 tambah", "ext4inject", ["{}/img", "--add", tree2], ["img"], base)
    pair("ext4 buang", "ext4inject", ["{}/img", "--remove", "app/Satu Dua", "/bin/alat", "/tiada"], ["img"], base)
    pair("ext4 ganti + label", "ext4inject", ["{}/img", "--add", tree2, "--remove", "/app", "/etc/init",
                                              "--label", "u:object_r:vendor_configs_file:s0"], ["img"], base)
    small, huge = T / "small.img", T / "huge"
    huge.mkdir()
    (huge / "besar.bin").write_bytes(RND.randbytes(3 << 20))
    subprocess.run(["mke2fs", "-q", "-t", "ext4", "-b", "4096", "-O", "^has_journal", small, "2M"], env=ENV, check=True)
    pair("ext4 penuh", "ext4inject", ["{}/img", "--add", huge], [], small)


def sign():
    key, cert, other, z = (T / n for n in ("k.pem", "c.pem", "c2.pem", "in.zip"))
    for c, k in ((cert, key), (other, T / "k2.pem")):
        subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-keyout", k, "-out", c,
                        "-subj", "/CN=ujian", "-days", "3650"], check=True, capture_output=True)
    with zipfile.ZipFile(z, "w") as f:
        f.writestr("a", RND.randbytes(100000))
    pair("signzip sign", "signzip", ["sign", z, "{}/o", key, cert], ["o"])
    signed = T / "signed.zip"
    shutil.copy(T / "rs/o", signed)
    pair("signzip verify", "signzip", ["verify", signed, cert])
    pair("signzip verify sijil lain", "signzip", ["verify", signed, other])
    b = bytearray(signed.read_bytes())
    b[500] ^= 1
    signed.write_bytes(b)
    pair("signzip verify data diubah", "signzip", ["verify", signed, cert])
    pair("signzip verify tanpa tandatangan", "signzip", ["verify", z, cert])


def dex():
    good, noif, nocall = td.GOOD, list(td.GOOD), list(td.GOOD)
    noif[5:7] = [1, 0]
    nocall[1] = 0xFFFF
    for name, methods in (("ok", {"derivePinLength": good}), ("dua tapak", {"derivePinLength": good, "foo": good}),
                          ("bukan if", {"derivePinLength": noif}), ("tiada panggilan", {"derivePinLength": nocall})):
        pair(f"dexpatch {name}", "dexpatch", [td.jar(td.make_dex(methods)), "{}/o"], ["o"])
    pick = tl.pick()
    for name, methods, kw in (
            ("ok", {"a": pick}, {}), ("dua salinan", {"a": pick, "b": pick}, {}),
            ("empat salinan", {n: pick for n in "abcd"}, {}), ("berulang", {"a": tl.pick(tl.ORDER + ["AppTheme"])}, {}),
            ("kurang satu", {"a": tl.pick(tl.ORDER[:-1])}, {}), ("dimampat", {"a": pick}, {"stored": False}),
            ("gaya tiada", {"a": pick}, {"res": tl.arsc([n if n != "AppTheme.DarkText" else "X" for n in tl.STYLES])})):
        pair(f"launcherpatch {name}", "launcherpatch", [tl.apk(tl.make_dex(methods), **kw), "{}/o"], ["o"])


def tuning():
    names = {"TAUclampMin": ["50", "100", "0"], "FGUclampMin": ["25", "0"], "GPUMinFreq": ["0", "2"], "DRAMOppMin": ["0", "16"],
             "CPULittleClusterMinFreq": ["1800000", "1500000", "1275000", "500000"],
             "CPUBigClusterMinFreq": ["2000000", "1800000", "1443000", "1295000", "850000"],
             "CPULittleClusterMaxFreq": ["1800000", "1500000"], "CPUBigClusterMaxFreq": ["2000000", "1443000"]}
    base = {"Nodes": [{"Name": n, "Path": "/sys/" + n, "Values": v, "ResetOnInit": True} for n, v in names.items()],
            "Actions": [{"PowerHint": h, "Node": n, "Duration": t, "Value": v[0]} for n, v in names.items()
                        for h, t in (("INTERACTION", 0), ("LAUNCH", 3000), ("LAUNCH", 700), ("GAME", 0))]
            + [{"PowerHint": "LAUNCH", "Type": "EndHint", "Value": "INTERACTION"}]}

    def case(name, edit=lambda d: None, profiles=("laju",)):
        d = copy.deepcopy(base)
        edit(d)
        p = T / "ph.json"
        p.write_text(json.dumps(d, ensure_ascii=False))
        for prof in profiles:
            pair(f"tuning {name}, {prof}", "tuning", [p, "{}/o", prof], ["o"])

    case("biasa", profiles=("asal", "seimbang", "laju", "tiada"))
    case("aksara dan nombor", lambda d: d.update(Nota='é \U0001f600 \x7f\t"\\/', N=[1.5, -3, 0.0001, 0.1, 12345678901, [], {}, None]))
    case("tiada node LOW_POWER", lambda d: d.update(Nodes=[n for n in d["Nodes"] if "Max" not in n["Name"]]))
    case("nilai asing", lambda d: d["Actions"][-2].update(Value="7"), ("asal",))
    case("indeks luar julat", lambda d: d["Nodes"][4].update(DefaultIndex=9))
    case("adpf sendiri tak lengkap", lambda d: d.update(AdpfConfig=[{"Name": "x"}]))
    (T / "ph.json").write_text("{ rosak")
    pair("tuning json rosak", "tuning", [T / "ph.json", "{}/o", "laju"])


try:
    for t in (sdat, boot, ext4, sign, dex, tuning):
        t()
finally:
    shutil.rmtree(T)
print(f"{bad} berbeza")
sys.exit(bad != 0)
