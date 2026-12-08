#!/usr/bin/env bash
# Bina APK overlay RRO (fon, bentuk ikon, pek ikon sistem, ikon bertema) dengan aapt2 + apksigner.
# Guna: overlays/build.sh <folder-output>
# Keluaran: <out>/overlay/<Nama>/<Nama>.apk, <out>/fonts/*.ttf, <out>/fonts_families.xml
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
OUT="$(mkdir -p "$1" && cd "$1" && pwd)"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
JAR="$(ls -d "$SDK"/platforms/android-* | sort -V | tail -1)/android.jar"
W="$(mktemp -d)"
python3 -I "$HERE/gen.py" "$W/gen"
# Ikon bertema Trebuchet (Lawnicons, Arcticons): fail-soft, CUSROM_THEMED=0 untuk langkau
[ "${CUSROM_THEMED:-1}" = 0 ] || bash "$HERE/themedicons/fetch_build.sh" "$W/gen/src"

KS="$W/ov.jks"; PASS="ov-$RANDOM$RANDOM"
keytool -genkeypair -keystore "$KS" -storepass "$PASS" -keypass "$PASS" -alias ov \
  -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=CusROM Overlay" >/dev/null 2>&1

for d in "$W"/gen/src/*/; do
  n="$(basename "$d")"
  if ! "$BT/aapt2" compile --dir "$d/res" -o "$W/$n.zip"; then
    case "$n" in CusRomThemed*) echo "AMARAN: $n gagal dikompil -> dilangkau"; continue;; esac
    exit 1
  fi
  if ! "$BT/aapt2" link -I "$JAR" --manifest "$d/AndroidManifest.xml" -o "$W/$n.u.apk" \
      --min-sdk-version 33 --target-sdk-version 36 "$W/$n.zip"; then
    case "$n" in CusRomThemed*) echo "AMARAN: $n gagal dipaut -> dilangkau"; continue;; esac
    exit 1
  fi
  "$BT/zipalign" -f -p 4 "$W/$n.u.apk" "$W/$n.a.apk"
  mkdir -p "$OUT/overlay/$n"
  "$BT/apksigner" sign --ks "$KS" --ks-pass "pass:$PASS" --out "$OUT/overlay/$n/$n.apk" "$W/$n.a.apk"
  rm -f "$OUT/overlay/$n/$n.apk.idsig"
done
# Pakej wallpaper CusRom (APK tanpa kod) + wallpaper lalai
WP="$HERE/../wallpapers"
"$BT/aapt2" compile --dir "$WP/res" -o "$W/wp.zip"
"$BT/aapt2" link -I "$JAR" --manifest "$WP/AndroidManifest.xml" -o "$W/wp.u.apk" \
  --min-sdk-version 33 --target-sdk-version 36 "$W/wp.zip"
"$BT/zipalign" -f -p 4 "$W/wp.u.apk" "$W/wp.a.apk"
mkdir -p "$OUT/app/CusRomWallpapers" "$OUT/wallpaper"
"$BT/apksigner" sign --ks "$KS" --ks-pass "pass:$PASS" --out "$OUT/app/CusRomWallpapers/CusRomWallpapers.apk" "$W/wp.a.apk"
rm -f "$OUT/app/CusRomWallpapers/CusRomWallpapers.apk.idsig"
cp "$WP/res/drawable-nodpi/cusrom_ombak_malam.png" "$OUT/wallpaper/default.png"
mkdir -p "$OUT/fonts"
cp "$HERE"/fonts/*.ttf "$OUT/fonts/"
cp "$W/gen/fonts_families.xml" "$OUT/"
rm -rf "$W"
find "$OUT" -type f | sort
