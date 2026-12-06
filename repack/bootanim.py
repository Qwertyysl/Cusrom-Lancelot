#!/usr/bin/env python3
"""Jana bootanimation.zip CusRom (reka bentuk A: tulisan dilukis + tiga titik berdenyut).

Guna: bootanim.py <fon.ttf> <keluaran.zip> [lebar tinggi_kanvas]

Format bootanimation Android: desc.txt + folder part*/ berisi PNG, zip TANPA mampatan.
Kanvas lebih kecil daripada skrin (1080x640) — bootanimation meletakkannya di tengah atas latar
hitam, jadi fail kecil & laju dibaca semasa boot. Fon: Outfit (SIL OFL, sama seperti overlay fon).
"""
import io
import sys
import zipfile

from PIL import Image, ImageChops, ImageDraw, ImageFont

W, H = 1080, 640
FPS = 30
TEXT = "CusRom"
OUTLINE = (206, 203, 246)     # lilac muda
FILL = (238, 237, 254)
DOT = (175, 169, 236)
BG = (0, 0, 0)


def font(path, size):
    f = ImageFont.truetype(path, size)
    try:
        f.set_variation_by_axes([500])        # fon boleh ubah: berat 500
    except Exception:
        pass
    return f


def text_layers(fpath):
    f = font(fpath, 168)
    box = ImageDraw.Draw(Image.new("L", (1, 1))).textbbox((0, 0), TEXT, font=f)
    tw, th = box[2] - box[0], box[3] - box[1]
    x, y = (W - tw) // 2 - box[0], (H - th) // 2 - box[1] - 40
    outline = Image.new("L", (W, H), 0)
    ImageDraw.Draw(outline).text((x, y), TEXT, font=f, fill=0, stroke_width=3, stroke_fill=255)
    fill = Image.new("L", (W, H), 0)
    ImageDraw.Draw(fill).text((x, y), TEXT, font=f, fill=255)
    outline = ImageChops.subtract(outline, fill)      # garis luar sahaja
    return outline, fill, x, x + tw, y + th


def reveal_mask(x0, x1, p, edge=70):
    """Topeng kiri->kanan dengan hujung lembut (kesan 'dilukis')."""
    m = Image.new("L", (W, H), 0)
    d = ImageDraw.Draw(m)
    front = x0 + (x1 - x0 + edge) * p
    d.rectangle([0, 0, max(0, int(front - edge)), H], fill=255)
    for i in range(edge):
        v = int(255 * (1 - i / edge))
        xx = int(front - edge + i)
        if 0 <= xx < W:
            d.line([(xx, 0), (xx, H)], fill=v)
    return m


def compose(outline_a, fill_a, dots):
    img = Image.new("RGB", (W, H), BG)
    img.paste(Image.new("RGB", (W, H), OUTLINE), mask=outline_a)
    img.paste(Image.new("RGB", (W, H), FILL), mask=fill_a)
    d = ImageDraw.Draw(img)
    for (cx, cy, r, a) in dots:
        c = tuple(int(BG[i] + (DOT[i] - BG[i]) * a) for i in range(3))
        d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=c)
    return img


def ease(t):
    return t * t * (3 - 2 * t)


def png(img):
    b = io.BytesIO()
    img.save(b, "PNG", optimize=True)
    return b.getvalue()


def build(fpath, out):
    outline, fill, x0, x1, ybot = text_layers(fpath)
    dy = ybot + 110
    gap = 44
    frames0, frames1 = [], []
    # part0: lukis garis (1.0 s) lalu isi pudar masuk + titik muncul (0.6 s)
    n_draw, n_fill = 30, 18
    for i in range(n_draw):
        p = ease((i + 1) / n_draw)
        frames0.append(compose(ImageChops.multiply(outline, reveal_mask(x0, x1, p)),
                               Image.new("L", (W, H), 0), []))
    for i in range(n_fill):
        a = ease((i + 1) / n_fill)
        fa = fill.point(lambda v, a=a: int(v * a))
        oa = outline.point(lambda v, a=a: int(v * (1 - a)))
        dots = [(W // 2 + (k - 1) * gap, dy, 7, a * 0.4) for k in range(3)]
        frames0.append(compose(oa, fa, dots))
    # part1 (ulang sehingga boot siap): tiga titik berdenyut berselang
    import math
    n_loop = 36
    for i in range(n_loop):
        dots = []
        for k in range(3):
            ph = (i / n_loop - k * 0.17) % 1.0
            s = 0.5 - 0.5 * math.cos(2 * math.pi * ph)        # 0..1..0
            dots.append((W // 2 + (k - 1) * gap, dy, 6 + 4 * s, 0.4 + 0.6 * s))
        frames1.append(compose(Image.new("L", (W, H), 0), fill, dots))

    desc = f"{W} {H} {FPS}\np 1 0 part0\np 0 0 part1\n"
    with zipfile.ZipFile(out, "w", zipfile.ZIP_STORED) as z:
        z.writestr("desc.txt", desc)
        for part, frames in (("part0", frames0), ("part1", frames1)):
            for i, f in enumerate(frames):
                z.writestr(f"{part}/{i:05d}.png", png(f))
    print(f"[bootanim] {out}: {len(frames0)} + {len(frames1)} bingkai, {W}x{H}@{FPS}")


if __name__ == "__main__":
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    build(sys.argv[1], sys.argv[2])
