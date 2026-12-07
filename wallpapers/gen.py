"""Wallpaper gelap CusRom, dilukis dengan kod (SVG -> PNG 1080x2340). Tiada imej AI.
Guna: python3 wallpapers/gen.py  (perlu rsvg-convert & Pillow)"""
import math, random, subprocess
W,H=1080,2340
def svg(body, bg_defs=""): return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {W} {H}" width="{W}" height="{H}"><defs>{bg_defs}</defs>{body}</svg>'
def wave(base, amp, k, ph, color):
    pts=[]
    for x in range(0,W+20,20):
        y=base+amp*math.sin(x/k+ph)+amp*0.35*math.sin(x/(k*0.37)+ph*2)
        pts.append(f"{x},{y:.1f}")
    return f'<polygon points="{" ".join(pts)} {W},{H} 0,{H}" fill="{color}"/>'
def stars(n, seed, ymax, op=0.8):
    r=random.Random(seed); s=""
    for _ in range(n):
        x=r.uniform(0,W); y=r.uniform(0,ymax); rad=r.choice([1.6,2,2.4,3.2])
        s+=f'<circle cx="{x:.0f}" cy="{y:.0f}" r="{rad}" fill="#EEEDFE" opacity="{r.uniform(0.3,op):.2f}"/>'
    return s
CAT='''<g fill="{c}" transform="translate({x},{y}) scale({s})">
<ellipse cx="134" cy="216" rx="30" ry="34"/>
<path d="M88 122 C80 146 74 174 74 204 C74 228 80 244 92 250 L136 250 C150 250 158 240 156 226 C152 196 138 160 120 122 Z"/>
<path d="M70 94 L71 52 Q72 46 77 50 L96 68 Z"/><path d="M130 94 L129 52 Q128 46 123 50 L104 68 Z"/>
<ellipse cx="100" cy="97" rx="36" ry="31"/>
<path d="M156 238 C140 256 86 258 66 248 C58 244 60 236 68 238" fill="none" stroke="{c}" stroke-width="9" stroke-linecap="round"/></g>'''
grad=lambda i,a,b: f'<linearGradient id="{i}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="{a}"/><stop offset="1" stop-color="{b}"/></linearGradient>'
walls={}
walls["ombak-malam"]=svg(f'<rect width="{W}" height="{H}" fill="url(#g)"/>'+"".join(
    wave(H*0.5+k*240,70+k*12,180+k*20,k*1.4,c) for k,c in enumerate(["#1d1a3a","#252052","#2e2869","#3C3489","#534AB7"])), grad("g","#07060f","#151229"))
walls["bentuk-gelap"]=svg(f'''<rect width="{W}" height="{H}" fill="#121116"/>
<circle cx="180" cy="620" r="440" fill="#0F6E56"/>
<rect x="520" y="820" width="720" height="720" rx="240" fill="#993C1D"/>
<g fill="#3C3489">{"".join(f'<circle cx="{330+math.cos(a*math.pi/2)*120:.0f}" cy="{1720+math.sin(a*math.pi/2)*120:.0f}" r="210"/>' for a in range(4))}<circle cx="330" cy="1720" r="210"/></g>
<polygon points="{" ".join(f"{820+math.cos(2*math.pi*k/96)*200*(0.88+0.12*math.cos(16*math.pi*k/96)):.1f},{2080+math.sin(2*math.pi*k/96)*200*(0.88+0.12*math.cos(16*math.pi*k/96)):.1f}" for k in range(96))}" fill="#854F0B"/>
<rect x="700" y="330" width="280" height="120" rx="60" fill="#72243E"/>''')
hills="".join(wave(H*0.62+k*230,90+k*10,260+k*40,k*1.7,c) for k,c in enumerate(["#1a1830","#15132a","#100f20","#0b0a16"]))
walls["bukit-malam"]=svg(f'<rect width="{W}" height="{H}" fill="url(#g)"/>{stars(140,3,H*0.6)}<circle cx="{W*0.68:.0f}" cy="{H*0.3:.0f}" r="120" fill="#FAEEDA"/><circle cx="{W*0.68+40:.0f}" cy="{H*0.3-25:.0f}" r="110" fill="#1b1838"/>{hills}', grad("g","#05040b","#241f45"))
moon=f'<circle cx="{W/2:.0f}" cy="{H*0.44:.0f}" r="330" fill="#EEEDFE" opacity="0.92"/>'
ridge=wave(H*0.6,30,420,0.4,"#0d0b18")
walls["kucing-bulan"]=svg(f'<rect width="{W}" height="{H}" fill="url(#g)"/>{stars(110,9,H*0.55)}{moon}{ridge}'+CAT.format(c="#0d0b18",x=W/2-100*2.6,y=H*0.6-250*2.6+38,s=2.6), grad("g","#05040b","#1d1938"))
import os
from PIL import Image
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "res", "drawable-nodpi")
os.makedirs(OUT, exist_ok=True)
for n,s in walls.items():
    key = "cusrom_" + n.replace("-", "_")
    svgp = os.path.join(os.path.dirname(os.path.abspath(__file__)), "svg", n + ".svg")
    os.makedirs(os.path.dirname(svgp), exist_ok=True)
    open(svgp, "w").write(s)
    full = os.path.join(OUT, key + ".png")
    subprocess.run(["rsvg-convert", svgp, "-o", full], check=True)
    im = Image.open(full).convert("RGB")
    im.save(full, optimize=True)
    im.resize((270, 585), Image.LANCZOS).save(os.path.join(OUT, key + "_small.png"), optimize=True)
    print(key)
