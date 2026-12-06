#!/usr/bin/env python3
"""
Tuning fasa 2 untuk power HAL (libperfmgr) lancelot: /vendor/etc/powerhint.json

  tuning.py <powerhint.json asal> <output.json> <profil>

Profil:
  asal      - tiada perubahan
  laju      - (lalai CusROM) seimbang + boost CPU penuh & GPU semasa sentuh/buka app
  seimbang  - smooth + jimat bateri:
      * Betulkan susunan nilai uclamp (tinggi -> rendah). Dalam libperfmgr nilai
        berindeks paling rendah menang; susunan asal menyebabkan boost KECIL
        mengalahkan boost BESAR bila dua hint aktif serentak (contoh LAUNCH + INTERACTION).
      * INTERACTION (sentuh/skrol): boost dipindah ke kumpulan 'top-app' (app yang
        sedang dilihat) melalui uclamp 50, bukannya kunci frekuensi minimum kluster BESAR.
        Kluster kecil min 1.275 GHz (asal 1.5 GHz). UI kekal responsif kerana thread UI
        di-boost terus, tetapi teras besar tidak dipaksa laju pada setiap sentuhan.
      * LAUNCH (buka app): kekal agresif 3 saat (app terbuka cepat).
"""
import json
import sys

UCLAMP = ["100", "75", "50", "25", "0"]


def seimbang(d):
    for n in d["Nodes"]:
        if n["Name"] in ("TAUclampMin", "FGUclampMin"):
            n["Values"] = UCLAMP
            n["DefaultIndex"] = len(UCLAMP) - 1
    acts = [a for a in d["Actions"] if not (a["PowerHint"] == "INTERACTION" and
            a.get("Node") in ("CPUBigClusterMinFreq", "CPULittleClusterMinFreq", "FGUclampMin", "TAUclampMin"))]
    acts += [
        {"PowerHint": "INTERACTION", "Node": "CPULittleClusterMinFreq", "Duration": 0, "Value": "1275000"},
        {"PowerHint": "INTERACTION", "Node": "TAUclampMin", "Duration": 0, "Value": "50"},
        {"PowerHint": "INTERACTION", "Node": "FGUclampMin", "Duration": 0, "Value": "25"},
    ]
    d["Actions"] = acts
    return d


def laju(d):
    """Profil 'laju' (override prestasi): seimbang + boost penuh semasa sentuh.
    * INTERACTION: kunci min CPU kecil 1.5 GHz & CPU besar 1.443 GHz (nilai asal vendor),
      PLUS uclamp top-app 50 / foreground 25, PLUS lantai GPU ke OPP tertinggi.
    * Kos: bateri lebih semasa skrin disentuh; tiada kesan semasa skrin mati/idle.
    """
    d = seimbang(d)
    nodes = {n["Name"] for n in d["Nodes"]}
    d["Actions"] = [a for a in d["Actions"] if not (a["PowerHint"] == "INTERACTION" and
                    a.get("Node") in ("CPULittleClusterMinFreq", "CPUBigClusterMinFreq", "GPUMinFreq"))]
    d["Actions"] += [
        {"PowerHint": "INTERACTION", "Node": "CPULittleClusterMinFreq", "Duration": 0, "Value": "1500000"},
        {"PowerHint": "INTERACTION", "Node": "CPUBigClusterMinFreq", "Duration": 0, "Value": "1443000"},
    ]
    # GED: 0 = lantai frekuensi GPU tertinggi (drivers/gpu/mediatek/ged/src/ged_dvfs.c)
    if "GPUMinFreq" in nodes:
        d["Actions"].append({"PowerHint": "INTERACTION", "Node": "GPUMinFreq", "Duration": 0, "Value": "0"})
        d["Actions"].append({"PowerHint": "LAUNCH", "Node": "GPUMinFreq", "Duration": 3000, "Value": "0"})
    return d


def modes(d):
    """Mod power HAL yang dihantar sendiri oleh Android (libperfmgr: hint wujud = mod disokong):
    * GAME      - GameManagerService menghidupkannya bila app kategori game di depan.
                  Lantai CPU sederhana + uclamp top-app 75 + DRAM OPP tinggi -> frame stabil.
                  Tiada lantai GPU kekal (elak panas berterusan; DVFS GPU urus beban game).
    * LOW_POWER - PowerManager menghidupkannya bila Penjimat bateri aktif.
                  Had maksimum CPU besar 1.443 GHz & kecil 1.5 GHz (mengatasi boost sentuh).
    """
    d["Actions"] = [a for a in d["Actions"] if a["PowerHint"] not in ("GAME", "LOW_POWER")]
    nodes = {n["Name"] for n in d["Nodes"]}
    want = [
        ("GAME", "CPULittleClusterMinFreq", "1275000"),
        ("GAME", "CPUBigClusterMinFreq", "1295000"),
        ("GAME", "TAUclampMin", "75"),
        ("GAME", "DRAMOppMin", "0"),
        ("LOW_POWER", "CPUBigClusterMaxFreq", "1443000"),
        ("LOW_POWER", "CPULittleClusterMaxFreq", "1500000"),
    ]
    for hint, node, val in want:
        if node in nodes:
            d["Actions"].append({"PowerHint": hint, "Node": node, "Duration": 0, "Value": val})
    return d


def validate(d):
    nodes = {n["Name"]: n for n in d["Nodes"]}
    for a in d["Actions"]:
        if "Node" not in a:
            continue
        n = nodes.get(a["Node"])
        if n is None:
            sys.exit(f"Action rujuk node tiada: {a['Node']}")
        if a["Value"] not in n["Values"]:
            sys.exit(f"Nilai {a['Value']} tiada dalam Values {a['Node']}")
        if "DefaultIndex" in n and n["DefaultIndex"] >= len(n["Values"]):
            sys.exit(f"DefaultIndex luar julat: {a['Node']}")


def main():
    if len(sys.argv) != 4:
        sys.exit(__doc__)
    src, out, prof = sys.argv[1:]
    d = json.load(open(src))
    if prof == "seimbang":
        d = seimbang(d)
    elif prof == "laju":
        d = laju(d)
    elif prof != "asal":
        sys.exit(f"profil tak dikenali: {prof}")
    if prof != "asal":
        d = modes(d)
    validate(d)
    json.dump(d, open(out, "w"), indent=2)
    print(f"[tuning] profil '{prof}' -> {out}")


if __name__ == "__main__":
    main()
