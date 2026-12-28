#!/usr/bin/env python3
"""
Jana sumber overlay RRO (fon & bentuk ikon) + serpihan fonts_customization.xml.
Guna:  gen.py <folder-keluaran>
Keluaran:
  <out>/src/<Nama>/AndroidManifest.xml, res/values/*.xml   (dibina oleh build.sh -> APK)
  <out>/fonts_families.xml                                   (disisip ke /product/etc/fonts_customization.xml)
"""
import os
import sys

# id, Nama paparan, fail fon
FONTS = [
    ("inter", "Inter", "Inter-VF.ttf"),
    ("manrope", "Manrope", "Manrope-VF.ttf"),
    ("lexend", "Lexend", "Lexend-VF.ttf"),
    ("nunito", "Nunito", "Nunito-VF.ttf"),
    ("outfit", "Outfit", "Outfit-VF.ttf"),
]
WEIGHTS = (300, 400, 500, 600, 700)

# id, Nama, laluan topeng ikon (viewport 100x100), config_useRoundIcon
SHAPES = [
    ("squircle", "Squircle",
     "M50,0 C10,0 0,10 0,50 0,90 10,100 50,100 90,100 100,90 100,50 100,10 90,0 50,0 Z", False),
    ("roundedrect", "Segi empat bucu bulat",
     "M50,0 L88,0 C94.6,0 100,5.4 100,12 L100,88 C100,94.6 94.6,100 88,100 L12,100 "
     "C5.4,100 0,94.6 0,88 L0,12 C0,5.4 5.4,0 12,0 L50,0 Z", False),
    ("teardrop", "Titisan air",
     "M50,0 A50,50,0,0,1,100,50 L100,85 A15,15,0,0,1,85,100 L50,100 A50,50,0,0,1,50,0 Z", False),
    ("pebble", "Batu kerikil",
     "M55,0 C25,0 0,25 0,50 0,78 28,100 55,100 85,100 100,85 100,58 100,30 86,0 55,0 Z", False),
    ("cylinder", "Silinder",
     "M50,0 A50,30,0,0,1,100,30 L100,70 A50,30,0,0,1,0,70 L0,30 A50,30,0,0,1,50,0 Z", False),
]

# folder iconpacks/<Gaya>/<Sasaran> -> (pakej sasaran, kategori tema SystemUI)
ICON_TARGETS = {
    "Android": ("android", "icon_pack.android"),
    "SystemUI": ("com.android.systemui", "icon_pack.systemui"),
    "Settings": ("com.android.settings", "icon_pack.settings"),
    "Launcher": ("com.android.launcher3", "icon_pack.launcher"),
}

MANIFEST = """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="{pkg}" android:versionCode="1" android:versionName="1.0">
    <overlay android:targetPackage="android" android:category="{cat}" android:priority="1" />
    <application android:label="@string/overlay_label" android:hasCode="false">{meta}
    </application>
</manifest>
"""


STATIC_MANIFEST = """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="{pkg}" android:versionCode="1" android:versionName="1.0">
    <overlay android:targetPackage="{target}" android:isStatic="true" android:priority="{prio}" />
    <application android:label="{label}" android:hasCode="false" />
</manifest>
"""

# Jenama CusRom: tukar label "LineageOS" yang nampak kepada pengguna (Settings > Tentang phone)
BRANDING = {
    "lineageos.platform": {
        # (English lalai, Bahasa Melayu values-ms): ikut bahasa sistem
        "lineage_version": ("CusRom version", "Versi CusRom"),
        "lineage_api_level": ("CusRom API level", "Tahap API CusRom"),
        "lineage_updates": ("CusRom updates", "Kemas kini CusRom"),
        "lineageos_system_label": ("CusRom system", "Sistem CusRom"),
    },
    # App Updater asli: kemas kini CusRom dari dalam ROM
    "org.lineageos.updater": {
        "brand_name": "CusRom",
        "header_build_version": "CusRom %1$s",
        "header_download_url": "github.com/Qwertyysl/Cusrom-Lancelot",
        "menu_changelog_url": "cusrom://update/changelog",   # buka Assistant > Kemas kini, bukan GitHub
        "updater_server_url": "https://raw.githubusercontent.com/Qwertyysl/Cusrom-Lancelot/ota/{device}.json",
        "export_path": "CusRom updates/",
    },
}


def write(path, text):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        f.write(text)


def esc(s):
    return s.replace("&", "&amp;").replace("<", "&lt;").replace("'", "\\'")


def main(out):
    src = os.path.join(out, "src")
    fams = []
    for fid, name, ttf in FONTS:
        d = os.path.join(src, f"CusRomFont{name}")
        meta = (f'\n        <meta-data android:name="android.theme.customization.REQUIRED_SYSTEM_FONTS"'
                f' android:value="{fid},{fid}-medium" />')
        write(os.path.join(d, "AndroidManifest.xml"), MANIFEST.format(
            pkg=f"my.cusrom.overlay.font.{fid}", cat="android.theme.customization.font", meta=meta))
        write(os.path.join(d, "res/values/config.xml"), f"""<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="overlay_label" translatable="false">{esc(name)}</string>
    <string name="config_bodyFontFamily" translatable="false">{fid}</string>
    <string name="config_bodyFontFamilyMedium" translatable="false">{fid}-medium</string>
    <string name="config_headlineFontFamily" translatable="false">{fid}</string>
    <string name="config_headlineFontFamilyMedium" translatable="false">{fid}-medium</string>
</resources>
""")
        fonts = "\n".join(
            f'        <font weight="{w}" style="normal">{ttf}\n'
            f'            <axis tag="wght" stylevalue="{w}"/>\n        </font>' for w in WEIGHTS)
        fams.append(f'    <family customizationType="new-named-family" name="{fid}">\n{fonts}\n    </family>\n'
                    f'    <alias name="{fid}-medium" to="{fid}" weight="500"/>')
    for sid, name, path, rnd in SHAPES:
        d = os.path.join(src, f"CusRomShape{sid.capitalize()}")
        write(os.path.join(d, "AndroidManifest.xml"), MANIFEST.format(
            pkg=f"my.cusrom.overlay.shape.{sid}", cat="android.theme.customization.adaptive_icon_shape",
            meta=""))
        write(os.path.join(d, "res/values/config.xml"), f"""<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="overlay_label" translatable="false">{esc(name)}</string>
    <string name="config_icon_mask" translatable="false">"{path}"</string>
    <bool name="config_useRoundIcon">{"true" if rnd else "false"}</bool>
</resources>
""")
    for i, (target, strings) in enumerate(BRANDING.items()):
        d = os.path.join(src, f"CusRomBranding{i}")
        write(os.path.join(d, "AndroidManifest.xml"), STATIC_MANIFEST.format(
            pkg=f"my.cusrom.overlay.branding{i}", target=target, prio=10 + i, label="CusRom"))
        # Nilai tuple = (English, Melayu); rentetan biasa = sama untuk semua bahasa
        for qual, idx in (("values", 0), ("values-ms", 1)):
            write(os.path.join(d, f"res/{qual}/strings.xml"),
                  '<?xml version="1.0" encoding="utf-8"?>\n<resources>\n' +
                  "".join(f'    <string name="{k}">{esc(v[idx] if isinstance(v, tuple) else v)}</string>\n'
                          for k, v in strings.items()) +
                  "</resources>\n")
    # Mulakan servis gerak isyarat CusRom dalam system_server (dex disuntik ke services.jar oleh
    # repack). build_rom.py hanya memasang overlay ini jika suntikan dex berjaya.
    d = os.path.join(src, "CusRomGesture")
    write(os.path.join(d, "AndroidManifest.xml"), STATIC_MANIFEST.format(
        pkg="my.cusrom.overlay.gesture", target="android", prio=30, label="CusRom"))
    write(os.path.join(d, "res/values/arrays.xml"), """<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string-array name="config_deviceSpecificSystemServices" translatable="false">
        <item>com.android.server.cusrom.CusRomGestureService</item>
    </string-array>
</resources>
""")
    # Tidur lebih dalam (Doze). Nilai lalai Lineage: Doze ringan selepas 4 min, maks rehat 30 min;
    # Doze penuh perlukan sensor gerakan — tanpanya DeviceIdleController tak menjadualkan Doze penuh
    # langsung. CusRom: Doze ringan selepas 1 min, rehat sehingga 1 jam, Doze penuh tanpa syarat
    # sensor gerakan (seperti 'aggressive doze'). Mesej FCM keutamaan tinggi & penggera jam tetap tiba.
    d = os.path.join(src, "CusRomPower")
    write(os.path.join(d, "AndroidManifest.xml"), STATIC_MANIFEST.format(
        pkg="my.cusrom.overlay.power", target="android", prio=31, label="CusRom"))
    write(os.path.join(d, "res/values/config.xml"), """<?xml version="1.0" encoding="utf-8"?>
<resources>
    <bool name="config_autoPowerModeUseMotionSensor">false</bool>
    <integer name="device_idle_light_after_inactive_to_ms">60000</integer>
    <integer name="device_idle_light_max_idle_to_ms">3600000</integer>
</resources>
""")
    # Pembantu lalai: Google Go (Gemini Go). RoleManager hanya memberi peranan jika pakej itu wujud
    # dan layak; tanpa Google Go dalam ROM, overlay ini tiada kesan.
    d = os.path.join(src, "CusRomAssist")
    write(os.path.join(d, "AndroidManifest.xml"), STATIC_MANIFEST.format(
        pkg="my.cusrom.overlay.assist", target="android", prio=33, label="CusRom"))
    write(os.path.join(d, "res/values/config.xml"), """<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="config_defaultAssistant" translatable="false">com.google.android.apps.searchlite</string>
</resources>
""")
    # Galeri lalai: peranan SYSTEM_GALLERY (ubah dan padam media tanpa dialog). Overlay Glimpse (prio 0)
    # masih menamakan org.lineageos.glimpse, yang tiada lagi dalam ROM.
    d = os.path.join(src, "CusRomGallery")
    write(os.path.join(d, "AndroidManifest.xml"), STATIC_MANIFEST.format(
        pkg="my.cusrom.overlay.gallery", target="android", prio=34, label="CusRom"))
    write(os.path.join(d, "res/values/config.xml"), """<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="config_systemGallery" translatable="false">my.cusrom.gallery</string>
</resources>
""")
    # Kertas dinding & gaya CusRom di tempat pemilih Android. Pemilih itu kekal (warna, ikon, fon) dan dibuka dari
    # butang Lagi dalam halaman kita. Tetapan menyorokkan entri ini jika kelasnya tiada.
    kelas = "my.cusrom.assistant.lock.KertasDinding"
    for n, target, isi in (
            ("CusRomWallSettings", "com.android.settings", {"config_wallpaper_picker_package": "my.cusrom.assistant",
             "config_wallpaper_picker_class": kelas, "config_styles_and_wallpaper_picker_class": kelas}),
            ("CusRomWallLauncher", "com.android.launcher3", {"wallpaper_picker_package": "my.cusrom.assistant"})):
        d = os.path.join(src, n)
        write(os.path.join(d, "AndroidManifest.xml"), STATIC_MANIFEST.format(
            pkg="my.cusrom.overlay." + n[6:].lower(), target=target, prio=60, label="CusRom"))
        write(os.path.join(d, "res/values/config.xml"), '<?xml version="1.0" encoding="utf-8"?>\n<resources>\n' + "".join(
            f'    <string name="{k}" translatable="false">{v}</string>\n' for k, v in isi.items()) + "</resources>\n")
    # Mod PC: paparan wayarles (Miracast) untuk pancar ke TV; tetingkap desktop dihidupkan oleh
    # Assistant (override_desktop_mode_features) — tidak dipaksa di sini supaya phone kekal biasa
    d = os.path.join(src, "CusRomDesktop")
    write(os.path.join(d, "AndroidManifest.xml"), STATIC_MANIFEST.format(
        pkg="my.cusrom.overlay.desktop", target="android", prio=32, label="CusRom"))
    write(os.path.join(d, "res/values/config.xml"), """<?xml version="1.0" encoding="utf-8"?>
<resources>
    <bool name="config_enableWifiDisplay">true</bool>
    <bool name="config_freeformWindowManagement">true</bool>
</resources>
""")
    # Dialer Lineage: rakaman panggilan hanya untuk negara tersenarai dalam xml/call_record_states
    # (CallRecorder.canRecordInCurrentCountry: tiada dalam senarai = disekat). Senarai upstream
    # (lineage-24.0) + Malaysia. Statik -> sentiasa aktif.
    import shutil
    d = os.path.join(src, "CusRomDialerRec")
    write(os.path.join(d, "AndroidManifest.xml"), STATIC_MANIFEST.format(
        pkg="my.cusrom.overlay.dialer.rec", target="com.android.dialer", prio=41, label="CusRom"))
    os.makedirs(os.path.join(d, "res/xml"), exist_ok=True)
    shutil.copy(os.path.join(os.path.dirname(os.path.abspath(__file__)), "dialer", "call_record_states.xml"),
                os.path.join(d, "res/xml/call_record_states.xml"))
    # Sumber audio rakaman = MIC (1) bila overlay ini dihidupkan oleh Assistant (OverlayManager).
    # Lalai Dialer = VOICE_CALL (4). Overlay boleh-tukar (bukan statik): mula dimatikan; Dialer
    # baca nilai setiap kali rakaman bermula (CallRecorderService.getAudioSource).
    d = os.path.join(src, "CusRomDialerMic")
    write(os.path.join(d, "AndroidManifest.xml"), """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="my.cusrom.overlay.dialer.mic" android:versionCode="1" android:versionName="1.0">
    <overlay android:targetPackage="com.android.dialer" android:priority="42" />
    <application android:label="CusRom" android:hasCode="false" />
</manifest>
""")
    write(os.path.join(d, "res/values/config.xml"), """<?xml version="1.0" encoding="utf-8"?>
<resources>
    <integer name="call_recording_audio_source">1</integer>
</resources>
""")
    # Updater asli: ikon kucing CusRom (pelancar & notifikasi) + teks jenama semua bahasa
    import shutil
    sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
    import cat
    d = os.path.join(src, "CusRomUpdaterUi")
    write(os.path.join(d, "AndroidManifest.xml"), STATIC_MANIFEST.format(
        pkg="my.cusrom.overlay.updaterui", target="org.lineageos.updater", prio=40, label="CusRom"))
    write(os.path.join(d, "res/drawable/ic_launcher_foreground.xml"), cat.launcher_foreground())
    write(os.path.join(d, "res/drawable/ic_launcher_background.xml"), cat.launcher_background())
    write(os.path.join(d, "res/drawable/ic_system_update.xml"), cat.notif_icon())
    here = sys.path[0]
    for loc in sorted(os.listdir(os.path.join(here, "updater_res"))):
        os.makedirs(os.path.join(d, "res", loc), exist_ok=True)
        shutil.copy(os.path.join(here, "updater_res", loc, "strings.xml"), os.path.join(d, "res", loc, "strings.xml"))
    # Pek ikon sistem AOSP (Circular/Filled/Rounded) — lihat iconpacks/README.md. Kategori sama
    # seperti AOSP; dihidupkan oleh enjin tema SystemUI melalui theme_customization_overlay_packages.
    ip = os.path.join(here, "iconpacks")
    for pack in sorted(os.listdir(ip)):
        if not os.path.isdir(os.path.join(ip, pack)):
            continue
        for tgt in sorted(os.listdir(os.path.join(ip, pack))):
            target, cat_ = ICON_TARGETS[tgt]
            d = os.path.join(src, f"CusRomIcon{pack}{tgt}")
            write(os.path.join(d, "AndroidManifest.xml"), f"""<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="my.cusrom.overlay.iconpack.{pack.lower()}.{tgt.lower()}" android:versionCode="1" android:versionName="1.0">
    <overlay android:targetPackage="{target}" android:category="android.theme.customization.{cat_}" android:priority="1" />
    <application android:label="{pack}" android:hasCode="false" />
</manifest>
""")
            shutil.copytree(os.path.join(ip, pack, tgt, "res"), os.path.join(d, "res"))
    write(os.path.join(out, "fonts_families.xml"),
          "    <!-- CusROM: fon tambahan (SIL OFL) -->\n" + "\n".join(fams) + "\n")
    print(f"[overlays] {len(FONTS)} fon, {len(SHAPES)} bentuk -> {src}")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    main(sys.argv[1])
