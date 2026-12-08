#!/usr/bin/env python3
"""Jana sumber overlay ikon bertema Trebuchet dari pek ikon SVG (Lawnicons / Arcticons).

Guna: build.py <id> <Label> <folder-svg> <appfilter.xml> <folder-keluaran-src>

Keluaran <src>/CusRomThemed<Label>/: AndroidManifest.xml, res/drawable/*.xml (VectorDrawable),
res/xml/grayscale_icon_map.xml. Trebuchet (LauncherIconProvider, USE_LOCAL_ICON_OVERRIDES) baca
peta itu & guna ikon monokrom untuk app yang tiada lapisan monokrom sendiri bila "Ikon bertema"
dihidupkan. Kategori sendiri (my.cusrom.themed_icons) supaya enjin tema SystemUI tak mematikannya;
Assistant menghidupkannya secara eksklusif dalam kategori itu.

Setiap ikon disahkan: SVG asal & hasil VectorDrawable dilukis (cairosvg) dan dibandingkan; ikon
yang berbeza > 5% atau guna ciri tak disokong dibuang (dilaporkan, build tidak gagal).
"""
import io
import os
import re
import sys
import xml.etree.ElementTree as ET
from multiprocessing import Pool

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import svg2vd  # noqa: E402

A = "{http://schemas.android.com/apk/res/android}"
N = 96


def _vd2svg(x):
    r = ET.fromstring(x)
    o = []
    for p in r:
        s = f'<path d="{p.get(A + "pathData")}"'
        s += ' fill="#fff"' if p.get(A + "fillColor") else ' fill="none"'
        if p.get(A + "fillAlpha"):
            s += f' fill-opacity="{p.get(A + "fillAlpha")}"'
        if p.get(A + "fillType") == "evenOdd":
            s += ' fill-rule="evenodd"'
        if p.get(A + "strokeColor"):
            s += (f' stroke="#fff" stroke-width="{p.get(A + "strokeWidth")}"'
                  f' stroke-linecap="{p.get(A + "strokeLineCap", "butt")}"'
                  f' stroke-linejoin="{p.get(A + "strokeLineJoin", "miter")}"')
            if p.get(A + "strokeAlpha"):
                s += f' stroke-opacity="{p.get(A + "strokeAlpha")}"'
            if p.get(A + "strokeMiterLimit"):
                s += f' stroke-miterlimit="{p.get(A + "strokeMiterLimit")}"'
        o.append(s + "/>")
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {r.get(A + "viewportWidth")} '
            f'{r.get(A + "viewportHeight")}" width="{N}" height="{N}">' + "".join(o) + "</svg>")


def _alpha(svg_bytes):
    import cairosvg
    import numpy as np
    from PIL import Image
    png = cairosvg.svg2png(bytestring=svg_bytes, output_width=N, output_height=N)
    return np.asarray(Image.open(io.BytesIO(png)).convert("RGBA"))[:, :, 3].astype(float) / 255


def convert_checked(path):
    """(nama, xml) atau (nama, None, sebab)."""
    name = os.path.splitext(os.path.basename(path))[0]
    try:
        x = svg2vd.convert(path)
        # aapt2 tak boleh simpan rentetan UTF-8 > 32767 bait (diganti pemegang tempat -> pelancar
        # ranap semasa parse); nan/inf juga merosakkan pathData
        longest = max((len(m) for m in re.findall(r'pathData="([^"]*)"', x)), default=0)
        if longest > 30000:
            return name, None, f"pathData {longest} bait"
        if re.search(r"nan|inf", x, re.I):
            return name, None, "nan/inf"
        a = _alpha(open(path, "rb").read())
        b = _alpha(_vd2svg(x).encode())
        diff = abs(a - b).sum() / max(1.0, a.sum())
        if diff >= 0.05:
            return name, None, f"beza {diff:.2f}"
        return name, x, longest
    except svg2vd.SvgError as e:
        return name, None, str(e)
    except Exception as e:  # jangan biar satu ikon gagalkan build
        return name, None, repr(e)[:80]


def res_name(n):
    s = re.sub(r"[^a-z0-9_]", "_", n.lower())
    return "ic_" + s


def main(pid, label, svgdir, appfilter, out):
    want = {}
    for it in ET.parse(appfilter).getroot().iter("item"):
        m = re.match(r"ComponentInfo\{([^/}]+)/", it.get("component", ""))
        dr = it.get("drawable")
        if m and dr and m.group(1) not in want:
            want[m.group(1)] = dr
    needed = sorted({d for d in want.values() if os.path.isfile(os.path.join(svgdir, d + ".svg"))})
    with Pool(os.cpu_count()) as p:
        res = p.map(convert_checked, [os.path.join(svgdir, d + ".svg") for d in needed], chunksize=64)
    d = os.path.join(out, f"CusRomThemed{label}")
    dr_dir = os.path.join(d, "res", "drawable")
    os.makedirs(dr_dir, exist_ok=True)
    os.makedirs(os.path.join(d, "res", "xml"), exist_ok=True)
    good, bad, maxlen = {}, [], 0
    for name, x, why in res:
        if x is None:
            bad.append(f"{name}: {why}")
            continue
        maxlen = max(maxlen, why)
        rn = res_name(name)
        with open(os.path.join(dr_dir, rn + ".xml"), "w") as f:
            f.write(x)
        good[name] = rn
    with open(os.path.join(d, "res", "xml", "grayscale_icon_map.xml"), "w") as f:
        f.write('<?xml version="1.0" encoding="utf-8"?>\n<icons>\n')
        n = 0
        for pkg in sorted(want):
            rn = good.get(want[pkg])
            if rn:
                f.write(f'    <icon package="{pkg}" drawable="@drawable/{rn}" />\n')
                n += 1
        f.write("</icons>\n")
    with open(os.path.join(d, "AndroidManifest.xml"), "w") as f:
        f.write(f"""<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="my.cusrom.overlay.themed.{pid}" android:versionCode="1" android:versionName="1.0">
    <overlay android:targetPackage="com.android.launcher3" android:category="my.cusrom.themed_icons" android:priority="5" />
    <application android:label="{label}" android:hasCode="false" />
</manifest>
""")
    print(f"[themed] {label}: {len(good)} ikon, {n} pakej, {len(bad)} dibuang, pathData terpanjang {maxlen}")
    for b in bad[:60]:
        print("   -", b)


if __name__ == "__main__":
    if len(sys.argv) != 6:
        sys.exit(__doc__)
    main(*sys.argv[1:])
