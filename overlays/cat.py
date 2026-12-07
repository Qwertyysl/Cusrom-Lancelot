"""Kucing duduk CusRom (sama seperti animasi but) sebagai VectorDrawable Android.

Bentuk asal: repack/bootanim.py cat_svg(), viewBox 200x260.
"""


def _ell(cx, cy, rx, ry):
    return (f"M{cx - rx},{cy} a{rx},{ry} 0 1,0 {2 * rx},0 a{rx},{ry} 0 1,0 {-2 * rx},0 Z")


BODY_PARTS = ([
    _ell(134, 216, 30, 34),
    "M88,122 C80,146 74,174 74,204 C74,228 80,244 92,250 L136,250 C150,250 158,240 156,226 C152,196 138,160 120,122 Z",
    "M70,94 L71,52 Q72,46 77,50 L96,68 Z",
    "M130,94 L129,52 Q128,46 123,50 L104,68 Z",
    _ell(100, 97, 36, 31),
])
TAIL = "M156,238 C140,256 86,258 66,248 C58,244 60,236 68,238"
EYES = "M80,98 Q88,90 96,98 Q88,104 80,98 Z M104,98 Q112,90 120,98 Q112,104 104,98 Z"
PUPILS = _ell(88, 98, 1.6, 5) + " " + _ell(112, 98, 1.6, 5)


def cat_group(scale, tx, ty, body, eye, pupil, tail_w=9):
    eyes = "" if eye is None else (
        f'        <path android:fillColor="{eye}" android:pathData="{EYES}"/>\n'
        f'        <path android:fillColor="{pupil}" android:pathData="{PUPILS}"/>\n')
    return (f'    <group android:scaleX="{scale}" android:scaleY="{scale}" '
            f'android:translateX="{tx:.2f}" android:translateY="{ty:.2f}">\n'
            + "".join(f'        <path android:fillColor="{body}" android:pathData="{b}"/>\n' for b in BODY_PARTS) +
            f'        <path android:strokeColor="{body}" android:strokeWidth="{tail_w}" '
            f'android:strokeLineCap="round" android:pathData="{TAIL}"/>\n'
            f'{eyes}    </group>\n')


def vector(size_dp, viewport, scale, body, eye=None, pupil="#FF101218", tint=None):
    # pusat kucing ~ (111,152) dalam viewBox asal
    tx = viewport / 2 - 111 * scale
    ty = viewport / 2 - 152 * scale
    t = f' android:tint="{tint}"' if tint else ""
    return ('<?xml version="1.0" encoding="utf-8"?>\n'
            '<vector xmlns:android="http://schemas.android.com/apk/res/android" '
            f'android:width="{size_dp}dp" android:height="{size_dp}dp" '
            f'android:viewportWidth="{viewport}" android:viewportHeight="{viewport}"{t}>\n'
            + cat_group(scale, tx, ty, body, eye, pupil) + '</vector>\n')


def launcher_foreground():
    return vector(108, 108, 0.27, "#FFECE8F4", "#FFF2B84B")


def launcher_background():
    return ('<?xml version="1.0" encoding="utf-8"?>\n'
            '<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="108dp" '
            'android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">\n'
            '    <path android:fillColor="#FF1B1E2B" android:pathData="M0,0h108v108h-108z"/>\n'
            '    <path android:fillColor="#FF262A3C" android:pathData="M0,78 C24,70 40,86 64,80 C84,75 96,70 108,74 L108,108 L0,108 Z"/>\n'
            '</vector>\n')


def notif_icon():
    # ikon status bar: siluet sahaja (sistem mewarnakan putih)
    return vector(24, 24, 0.095, "#FFFFFFFF")


def illustration():
    # ilustrasi skrin kemas kini Assistant (mata kuning, badan warna tema via tint dalam kod)
    return vector(160, 160, 0.62, "#FFECE8F4", "#FFF2B84B")
