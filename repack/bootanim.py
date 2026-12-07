#!/usr/bin/env python3
"""Jana bootanimation.zip CusRom: kucing duduk (siluet asal) dengan ekor bergoyang, mata berkelip,
dan tulisan CusRom.

Guna: bootanim.py <fon.ttf> <keluaran.zip>

Kucing dilukis dalam SVG (vektor, tajam pada 1080 px) dan dirasterkan dengan rsvg-convert;
tulisan dilukis Pillow dengan fon Outfit (SIL OFL). Format bootanimation Android: desc.txt +
part*/ berisi PNG, zip TANPA mampatan. Kanvas 1080x1200 di tengah skrin atas latar hitam.
  part0 (sekali, 1.2 s): kucing pudar masuk, mata menyala, tulisan muncul
  part1 (ulang sehingga boot siap, 2 s): ekor bergoyang, kelip mata sekali
"""
import io
import math
import os
import subprocess
import sys
import tempfile
import zipfile

from PIL import Image, ImageDraw, ImageFont

W, H, FPS = 1080, 1200, 30
CAT_W = 560                     # lebar kucing (px)
BODY = "#CECBF6"
EYE = "#FAC775"
TEXT = (238, 237, 254)


def cat_svg(op, sway, eye_op, blink):
    """Siluet kucing duduk, viewBox 200x260. sway = anjakan hujung ekor; blink = skala-y mata."""
    s = sway
    return f'''<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 200 260" width="{CAT_W}" height="{int(CAT_W * 1.3)}">
<g opacity="{op:.3f}">
<g fill="{BODY}">
<ellipse cx="134" cy="216" rx="30" ry="34"/>
<path d="M88 122 C80 146 74 174 74 204 C74 228 80 244 92 250 L136 250 C150 250 158 240 156 226 C152 196 138 160 120 122 Z"/>
<path d="M70 94 L71 52 Q72 46 77 50 L96 68 Z"/>
<path d="M130 94 L129 52 Q128 46 123 50 L104 68 Z"/>
<ellipse cx="100" cy="97" rx="36" ry="31"/>
</g>
<path d="M156 238 C140 256 86 258 {66 + s:.2f} 248 C{58 + s:.2f} 244 {60 + s:.2f} 236 {68 + s:.2f} 238" fill="none" stroke="{BODY}" stroke-width="9" stroke-linecap="round"/>
<path d="M92 226 L92 246 M106 228 L106 246" stroke="#000" stroke-width="2.5" stroke-linecap="round" opacity="0.3"/>
<g opacity="{eye_op:.3f}" transform="translate(0,98) scale(1,{blink:.3f}) translate(0,-98)">
<g fill="{EYE}"><path d="M80 98 Q88 90 96 98 Q88 104 80 98 Z"/><path d="M104 98 Q112 90 120 98 Q112 104 104 98 Z"/></g>
<g fill="#000"><ellipse cx="88" cy="98" rx="1.6" ry="5"/><ellipse cx="112" cy="98" rx="1.6" ry="5"/></g>
</g></g></svg>'''


def raster(svg, tmp):
    p = os.path.join(tmp, "f.svg")
    with open(p, "w") as f:
        f.write(svg)
    out = subprocess.run(["rsvg-convert", p], capture_output=True, check=True).stdout
    return Image.open(io.BytesIO(out)).convert("RGBA")


def font(path, size):
    f = ImageFont.truetype(path, size)
    try:
        f.set_variation_by_axes([500])
    except Exception:
        pass
    return f


def frame(cat, fnt, text_op):
    img = Image.new("RGB", (W, H), (0, 0, 0))
    img.paste(cat, ((W - cat.width) // 2, 40), cat)
    if text_op > 0:
        layer = Image.new("RGBA", (W, H), (0, 0, 0, 0))
        d = ImageDraw.Draw(layer)
        box = d.textbbox((0, 0), "CusRom", font=fnt)
        x = (W - (box[2] - box[0])) // 2 - box[0]
        d.text((x, 40 + cat.height + 40), "CusRom", font=fnt, fill=TEXT + (int(255 * text_op),))
        img.paste(layer, (0, 0), layer)
    b = io.BytesIO()
    img.save(b, "PNG", optimize=True)
    return b.getvalue()


def ease(t):
    t = max(0.0, min(1.0, t))
    return t * t * (3 - 2 * t)


def build(fpath, out):
    fnt = font(fpath, 120)
    p0, p1 = [], []
    with tempfile.TemporaryDirectory() as tmp:
        n0 = 36
        for i in range(n0):
            t = i / (n0 - 1)
            cat = raster(cat_svg(ease(t / 0.5), 0, ease((t - 0.35) / 0.35), 1.0), tmp)
            p0.append(frame(cat, fnt, ease((t - 0.5) / 0.5)))
        n1 = 60
        for i in range(n1):
            t = i / n1
            sway = 6 * math.sin(2 * math.pi * t)
            blink = 0.12 if 0.48 <= t < 0.54 else 1.0
            cat = raster(cat_svg(1, sway, 1, blink), tmp)
            p1.append(frame(cat, fnt, 1))
    with zipfile.ZipFile(out, "w", zipfile.ZIP_STORED) as z:
        z.writestr("desc.txt", f"{W} {H} {FPS}\np 1 0 part0\np 0 0 part1\n")
        for name, frames in (("part0", p0), ("part1", p1)):
            for i, data in enumerate(frames):
                z.writestr(f"{name}/{i:05d}.png", data)
    print(f"[bootanim] {out}: {len(p0)} + {len(p1)} bingkai, {W}x{H}@{FPS}")


if __name__ == "__main__":
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    build(sys.argv[1], sys.argv[2])
