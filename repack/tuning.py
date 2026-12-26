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
# Lantai CPU besar semasa sentuh (profil laju). Kernel lancelot guna freq_qos
# (drivers/cpufreq/cpufreq.c): tulisan min/max tidak ditolak, dan bila min > max sasaran
# governor diklamp ke max (clamp_val) -> had LOW_POWER tetap menang semasa Penjimat bateri.
BIG_TOUCH_MIN = "1800000"
BIG_SAVER_MAX = "1443000"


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
    * INTERACTION: kunci min CPU kecil 1.5 GHz & CPU besar 1.8 GHz (asal vendor 1.443 GHz; data
      analisa: purata CPU besar duduk tepat pada lantai semasa skrol, thread UI launcher lambat),
      PLUS uclamp top-app 50 / foreground 25 (tiada lantai GPU: DVFS GED sahaja).
    * Kos: bateri lebih semasa skrin disentuh; tiada kesan semasa skrin mati/idle.
    """
    d = seimbang(d)
    nodes = {n["Name"] for n in d["Nodes"]}
    d["Actions"] = [a for a in d["Actions"] if not (a["PowerHint"] == "INTERACTION" and
                    a.get("Node") in ("CPULittleClusterMinFreq", "CPUBigClusterMinFreq", "GPUMinFreq"))]
    # tiada lantai GPU langsung pada sentuh/buka app, termasuk tindakan vendor (lihat nota di bawah)
    d["Actions"] = [a for a in d["Actions"] if not (a["PowerHint"] in ("INTERACTION", "LAUNCH", "EXPENSIVE_RENDERING")
                    and a.get("Node") == "GPUMinFreq")]
    d["Actions"] += [
        {"PowerHint": "INTERACTION", "Node": "CPULittleClusterMinFreq", "Duration": 0, "Value": "1500000"},
        {"PowerHint": "INTERACTION", "Node": "CPUBigClusterMinFreq", "Duration": 0, "Value": BIG_TOUCH_MIN},
    ]
    # GED: 0 = lantai frekuensi GPU tertinggi (drivers/gpu/mediatek/ged/src/ged_dvfs.c)
    # Sentuh/skrol: lantai GPU paras PERTENGAHAN (OPP 6), bukan maksimum — sentuhan selepas phone
    # lama tidur tak lagi membakar GPU penuh. Buka app: GPU maksimum hanya 1.5 s.
    # Lantai GPU sentuh/buka app DIBUANG (2026-12-12): kedua-dua beku yang dirakam (GPU Mali tersekat,
    # fence tidak diisyaratkan) berlaku kira-kira sesaat selepas app dibawa ke depan, iaitu ketika
    # lantai ini melompatkan GPU 299 MHz -> 1 GHz (setiap tukar frekuensi MT6768 menukar sumber jam
    # GPU semasa ia berjalan: FHCTL_READY tidak ditakrif). DVFS GED sahaja yang mengawal GPU sekarang.
    # EXPENSIVE_RENDERING juga (2026-12-26): nilai vendor '0' = frekuensi maksimum cip, jadi GED menolak semua
    # frekuensi lebih rendah selama SurfaceFlinger menukar ruang warna atau SystemUI menghantar
    # GPU_LOAD_UP. Indeks nod ini dikira dari g_segment_max_opp_idx: pada MT6769T (Helio G80) 0 = 950 MHz.
    # Boost CPU buka app: 3 s -> 1.5 s (app tetap terbuka laju; kurang lonjakan kuasa selepas bangun)
    for a in d["Actions"]:
        if a["PowerHint"] == "LAUNCH" and a.get("Node") in ("CPUBigClusterMinFreq", "CPULittleClusterMinFreq",
                                                             "TAUclampMin", "DRAMOppMin") and a.get("Duration") == 3000:
            a["Duration"] = 1500
    return d


def modes(d):
    """Mod power HAL yang dihantar sendiri oleh Android (libperfmgr: hint wujud = mod disokong):
    * GAME      - GameManagerService menghidupkannya bila app kategori game di depan.
                  Lantai CPU sederhana + uclamp top-app 75 + DRAM OPP tinggi -> frame stabil.
                  Tiada lantai GPU kekal (elak panas berterusan; DVFS GPU urus beban game).
    * LOW_POWER - PowerManager menghidupkannya bila Penjimat bateri aktif.
                  Had maksimum CPU besar 1.443 GHz & kecil 1.5 GHz (mengatasi boost sentuh:
                  freq_qos kernel, max menang bila min > max).
    """
    d["Actions"] = [a for a in d["Actions"] if a["PowerHint"] not in ("GAME", "LOW_POWER")]
    nodes = {n["Name"] for n in d["Nodes"]}
    want = [
        ("GAME", "CPULittleClusterMinFreq", "1275000"),
        ("GAME", "CPUBigClusterMinFreq", "1295000"),
        ("GAME", "TAUclampMin", "75"),
        ("GAME", "DRAMOppMin", "0"),
        ("LOW_POWER", "CPUBigClusterMaxFreq", BIG_SAVER_MAX),
        ("LOW_POWER", "CPULittleClusterMaxFreq", "1500000"),
    ]
    for hint, node, val in want:
        if node in nodes:
            d["Actions"].append({"PowerHint": hint, "Node": node, "Duration": 0, "Value": val})
    return d


def gpu_floor_fix(d):
    """BUG device tree lancelot: GPUMinFreq (GED custom_boost_gpu_freq) Values ['0','2'] tanpa
    DefaultIndex -> libperfmgr guna indeks TERAKHIR ('2') dan ResetOnInit menulisnya semasa boot.
    Dalam jadual MT6768 (mtk_gpufreq_core.h) OPP2 = 950 MHz, dan ged_dvfs.c tidak membenarkan
    GPU turun di bawah lantai ini -> GPU terkunci >= 950 MHz setiap kali aktif (kernel asal set
    lantai ke OPP terendah, 31 = 299 MHz). Betulkan: lalai 31 (tiada lantai), 6 = 850 MHz untuk
    sentuhan, 0 = 1 GHz untuk buka app/rendering berat."""
    for n in d["Nodes"]:
        if n["Name"] == "GPUMinFreq":
            n["Values"] = ["0", "6", "31"]
            n["DefaultIndex"] = 2
    return d


# ADPF (Android Dynamic Performance Framework): HWUI & SurfaceFlinger melaporkan masa kerja
# SETIAP frame kepada power HAL; pengawal PID menaikkan uclamp.min thread UI/RenderThread/SF
# tepat bila frame hampir terlepas tarikh akhir, dan menurunkannya bila ringan (jimat bateri).
# Power HAL lineage-libperfmgr menyokongnya (PowerHintSession) dan sepolicy mt6768 sudah
# membenarkan setsched, TETAPI powerhint.json vendor tiada 'AdpfConfig' -> ADPF mati.
# Nilai berdasarkan profil lalai Pixel (hardware/google/pixel libperfmgr); tiada GpuBoost
# (nod kapasiti GPU khusus Pixel). Skala uclamp 0-1024.
ADPF = {
    "Name": "REFRESH_60FPS",
    "PID_On": True, "PID_Po": 5.0, "PID_Pu": 3.0, "PID_I": 0.001,
    "PID_I_Init": 200, "PID_I_High": 512, "PID_I_Low": -30,
    "PID_Do": 500.0, "PID_Du": 0.0,
    "SamplingWindow_P": 1, "SamplingWindow_I": 0, "SamplingWindow_D": 1,
    "UclampMin_On": True, "UclampMin_Init": 200, "UclampMin_High": 640, "UclampMin_Low": 0,
    "ReportingRateLimitNs": 166666660, "TargetTimeFactor": 1.0, "StaleTimeFactor": 20.0,
}


def adpf(d):
    if not d.get("AdpfConfig"):
        d["AdpfConfig"] = [dict(ADPF)]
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
    for c in d.get("AdpfConfig", []):
        need = ["Name", "PID_On", "PID_Po", "PID_Pu", "PID_I", "PID_I_Init", "PID_I_High", "PID_I_Low",
                "PID_Do", "PID_Du", "SamplingWindow_P", "SamplingWindow_I", "SamplingWindow_D",
                "UclampMin_On", "UclampMin_Init", "UclampMin_High", "UclampMin_Low",
                "ReportingRateLimitNs", "TargetTimeFactor", "StaleTimeFactor"]
        miss = [k for k in need if k not in c]
        if miss:
            sys.exit(f"AdpfConfig tak lengkap: {miss}")
        for k in ("PID_Po", "PID_Pu", "PID_I", "PID_Do", "PID_Du", "TargetTimeFactor", "StaleTimeFactor"):
            if not isinstance(c[k], float):
                sys.exit(f"AdpfConfig {k} mesti nombor perpuluhan (jsoncpp isDouble)")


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
        d = gpu_floor_fix(d)
        d = modes(d)
        d = adpf(d)
    validate(d)
    json.dump(d, open(out, "w"), indent=2)
    print(f"[tuning] profil '{prof}' -> {out}")


if __name__ == "__main__":
    main()
