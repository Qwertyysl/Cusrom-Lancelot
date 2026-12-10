#!/usr/bin/env bash
# Bina Assistant.apk, Camera.apk dan Browser.apk tanpa Gradle (aapt2 + javac + d8 + apksigner dari Android SDK).
# Guna:  app/build.sh <folder-output>
# Perlu: ANDROID_HOME (runner GitHub ubuntu sudah ada), JDK 17+.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
OUT="$(mkdir -p "$1" && cd "$1" && pwd)"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[ -d "$SDK" ] || { echo "ANDROID_HOME tiada"; exit 1; }
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
PLAT="$(ls -d "$SDK"/platforms/android-* | sort -V | tail -1)"
JAR="$PLAT/android.jar"
echo "build-tools: $BT"; echo "platform: $PLAT"
W="$(mktemp -d)"

# Kunci tandatangan (sama untuk semua app CusRom): guna rahsia repo CUSROM_APP_KEYSTORE (base64)
# jika ada, jika tiada, jana kunci sementara (app sistem tetap berfungsi).
KS="$W/app.jks"
if [ -n "${CUSROM_APP_KEYSTORE:-}" ]; then
  echo "$CUSROM_APP_KEYSTORE" | base64 -d > "$KS"; PASS="${CUSROM_APP_KEYPASS:-cusrom}"
else
  PASS="cusrom-$RANDOM$RANDOM"
  keytool -genkeypair -keystore "$KS" -storepass "$PASS" -keypass "$PASS" -alias cusrom \
    -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=CusROM" >/dev/null 2>&1
fi

# build_apk <folder app> <nama apk> [folder stub compile-sahaja]
build_apk() {
  local APP="$1" NAME="$2" STUBS="${3:-}" B="$W/$2"
  mkdir -p "$B/classes" "$B/stubs"
  "$BT/aapt2" compile --dir "$APP/res" -o "$B/res.zip"
  "$BT/aapt2" link -I "$JAR" --manifest "$APP/AndroidManifest.xml" -o "$B/base.apk" \
    --java "$B/gen" --min-sdk-version 33 --target-sdk-version 36 "$B/res.zip"
  local CP="$JAR"
  if [ -n "$STUBS" ]; then
    # Stub @SystemApi — compile sahaja, TIDAK masuk APK
    javac --release 17 -cp "$JAR" -d "$B/stubs" $(find "$STUBS" -name '*.java')
    CP="$JAR:$B/stubs"
  fi
  javac --release 17 -Xlint:-options -cp "$CP" -d "$B/classes" $(find "$APP/src" "$B/gen" -name '*.java')
  "$BT/d8" --release --min-api 33 --lib "$JAR" --output "$B" $(find "$B/classes" -name '*.class')
  (cd "$B" && zip -q -j base.apk classes.dex)
  "$BT/zipalign" -f -p 4 "$B/base.apk" "$B/aligned.apk"
  "$BT/apksigner" sign --ks "$KS" --ks-pass "pass:$PASS" --out "$OUT/$NAME.apk" "$B/aligned.apk"
  "$BT/apksigner" verify "$OUT/$NAME.apk"
  ls -l "$OUT/$NAME.apk"
}

build_apk "$HERE/Assistant" Assistant "$HERE/stubs"
build_apk "$HERE/Camera" Camera
build_apk "$HERE/Browser" Browser

# Servis system_server (screenshot 3 jari): dex berasingan, disuntik ke services.jar oleh repack
mkdir -p "$W/ss" "$W/ssstub" "$W/ssdex"
javac --release 17 -cp "$JAR" -d "$W/ssstub" $(find "$HERE/sysservice/stubs" -name '*.java')
javac --release 17 -cp "$JAR:$W/ssstub" -d "$W/ss" $(find "$HERE/sysservice/src" -name '*.java')
"$BT/d8" --release --min-api 33 --lib "$JAR" --classpath "$W/ssstub" --output "$W/ssdex" $(find "$W/ss" -name '*.class')
cp "$W/ssdex/classes.dex" "$OUT/cusrom-services.dex"
ls -l "$OUT/cusrom-services.dex"
rm -rf "$W"
