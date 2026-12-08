#!/usr/bin/env python3
"""SVG monokrom (Lawnicons/Arcticons) -> Android VectorDrawable.

Semua transform & CSS diratakan oleh svgelements (reify), setiap bentuk jadi satu <path>.
Warna diabaikan (ikon bertema diwarnakan oleh pelancar): isi/garis yang wujud jadi putih,
alpha/legap dikekalkan. Ciri yang VectorDrawable tak sokong (stroke-dasharray, gradien,
imej, teks, mask) -> ikon ditolak (SvgError) supaya hasil tak pernah salah secara senyap.
"""
import math
import sys
from xml.sax.saxutils import quoteattr

import svgelements as se


class SvgError(Exception):
    pass


CAPS = {"butt": "butt", "round": "round", "square": "square"}
JOINS = {"miter": "miter", "miter-clip": "miter", "arcs": "miter", "round": "round", "bevel": "bevel"}


def _num(v):
    s = f"{v:.2f}".rstrip("0").rstrip(".")
    return "0" if s in ("-0", "") else s


def _d(path):
    """Data laluan ringkas, koordinat 2 titik perpuluhan, hanya M/L/C/Q/Z (lengkok -> kubik)."""
    out = []
    for seg in path.segments():
        if isinstance(seg, se.Move):
            out.append(f"M{_num(seg.end.x)},{_num(seg.end.y)}")
        elif isinstance(seg, se.Close):
            out.append("Z")
        elif isinstance(seg, se.Line):
            out.append(f"L{_num(seg.end.x)},{_num(seg.end.y)}")
        elif isinstance(seg, se.CubicBezier):
            out.append("C" + " ".join(f"{_num(p.x)},{_num(p.y)}" for p in (seg.control1, seg.control2, seg.end)))
        elif isinstance(seg, se.QuadraticBezier):
            out.append("Q" + " ".join(f"{_num(p.x)},{_num(p.y)}" for p in (seg.control, seg.end)))
        elif isinstance(seg, se.Arc):
            for c in seg.as_cubic_curves():
                out.append("C" + " ".join(f"{_num(p.x)},{_num(p.y)}" for p in (c.control1, c.control2, c.end)))
        else:
            raise SvgError(f"segmen tak disokong {type(seg).__name__}")
    return "".join(out)


def _paint(c):
    """Color svgelements -> alpha 0..1, atau None jika tiada cat."""
    if c is None or c.value is None:
        return None
    a = c.alpha / 255.0
    return a if a > 0 else None


def convert(src):
    """Pulangkan teks XML VectorDrawable. src = laluan fail atau objek fail."""
    try:
        svg = se.SVG.parse(src, reify=True, color="#000")
    except Exception as e:  # SVG rosak
        raise SvgError(f"parse: {e}")
    # reify memetakan viewBox ke ruang width/height -> koordinat keluaran dalam unit width/height
    vb = svg.viewbox
    vw, vh = svg.width, svg.height
    if vb is not None and (not isinstance(vw, (int, float)) or not isinstance(vh, (int, float))):
        vw, vh = vb.width, vb.height
    if not vw or not vh or vw <= 0 or vh <= 0:
        raise SvgError("saiz tiada")
    paths = []
    for el in svg.elements():
        if isinstance(el, (se.Text, se.Image)):
            raise SvgError(type(el).__name__.lower())
        if not isinstance(el, se.Shape):
            if isinstance(el, se.SVGElement) and getattr(el, "values", {}).get("tag") in ("mask", "clipPath", "linearGradient", "radialGradient", "pattern", "use"):
                raise SvgError(el.values["tag"])
            continue
        v = el.values
        if v.get("visibility") == "hidden" or v.get("display") == "none":
            continue
        if v.get("stroke-dasharray") not in (None, "", "none"):
            raise SvgError("stroke-dasharray")
        for k in ("fill", "stroke"):
            if str(v.get(k, "")).startswith("url("):
                raise SvgError("gradien/corak")
        op = float(v.get("opacity", 1) or 1)
        fill = _paint(el.fill)
        stroke = _paint(el.stroke)
        sw = el.implicit_stroke_width if stroke is not None else 0
        if stroke is not None and (sw is None or sw <= 0):
            stroke = None
        if fill is None and stroke is None:
            continue
        d = _d(se.Path(el))
        if not d or d.count("M") == 0:
            continue
        a = [f'android:pathData={quoteattr(d)}']
        if fill is not None:
            a.append('android:fillColor="#FFFFFFFF"')
            if fill * op < 0.999:
                a.append(f'android:fillAlpha="{_num(fill * op)}"')
            if v.get("fill-rule") == "evenodd":
                a.append('android:fillType="evenOdd"')
        if stroke is not None:
            a.append('android:strokeColor="#FFFFFFFF"')
            a.append(f'android:strokeWidth="{_num(sw)}"')
            if stroke * op < 0.999:
                a.append(f'android:strokeAlpha="{_num(stroke * op)}"')
            cap = CAPS.get(str(v.get("stroke-linecap", "butt")).strip(), "butt")
            join = JOINS.get(str(v.get("stroke-linejoin", "miter")).strip(), "miter")
            if cap != "butt":
                a.append(f'android:strokeLineCap="{cap}"')
            if join != "miter":
                a.append(f'android:strokeLineJoin="{join}"')
            ml = v.get("stroke-miterlimit")
            if ml not in (None, ""):
                a.append(f'android:strokeMiterLimit="{_num(float(ml))}"')
        paths.append("    <path " + " ".join(a) + " />")
    if not paths:
        raise SvgError("kosong")
    return ('<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            '    android:width="48dp" android:height="48dp"\n'
            f'    android:viewportWidth="{_num(vw)}" android:viewportHeight="{_num(vh)}">\n'
            + "\n".join(paths) + "\n</vector>\n")


if __name__ == "__main__":
    sys.stdout.write(convert(sys.argv[1]))
