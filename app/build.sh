#!/usr/bin/env bash
# Bina Assistant.apk, Camera.apk, Browser.apk dan Gallery.apk tanpa Gradle (aapt2 + javac + d8 + apksigner dari Android SDK).
# Guna:  app/build.sh <folder-output>
# Perlu: ANDROID_HOME (runner GitHub ubuntu sudah ada), JDK 17+, Rust + NDK (app/rust).
# ABIS: ABI pustaka Rust (lalai arm64-v8a sahaja; CI menambah x86_64 untuk emulator).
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

# Pustaka Rust (Browser: penapis iklan, Kamera: HDR+/malam/gaya, Assistant: imbasan muka, Galeri: suntingan) -> $W/jni/<crate>/lib/<abi>/*.so
NDK="${ANDROID_NDK_LATEST_HOME:-${ANDROID_NDK_HOME:-}}"
NBIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
[ -x "$NBIN/aarch64-linux-android33-clang" ] || { echo "NDK tiada ($NBIN)"; exit 1; }
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$NBIN/aarch64-linux-android33-clang"
export CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER="$NBIN/x86_64-linux-android33-clang"
RT="${CARGO_TARGET_DIR:-$HERE/rust/target}"
for abi in ${ABIS:-arm64-v8a}; do
  case $abi in arm64-v8a) t=aarch64-linux-android ;; x86_64) t=x86_64-linux-android ;; *) echo "ABI $abi?"; exit 1 ;; esac
  rustup target add "$t"
  (cd "$HERE/rust" && cargo build --release --locked --target "$t")
  for l in cusbrowser cuscamera cusassistant cusgallery; do
    install -D "$RT/$t/release/lib$l.so" "$W/jni/$l/lib/$abi/lib$l.so"
  done
done

# build_apk <folder app> <nama apk> [folder stub compile-sahaja] [pustaka Rust] [folder res tambahan]
build_apk() {
  local APP="$1" NAME="$2" STUBS="${3:-}" JNI="${4:-}" MORE="${5:-}" B="$W/$2"
  mkdir -p "$B/classes" "$B/stubs"
  "$BT/aapt2" compile --dir "$APP/res" -o "$B/res.zip"
  [ -z "$MORE" ] || "$BT/aapt2" compile --dir "$MORE" -o "$B/res2.zip"
  "$BT/aapt2" link -I "$JAR" --manifest "$APP/AndroidManifest.xml" -o "$B/base.apk" \
    --java "$B/gen" --min-sdk-version 33 --target-sdk-version 36 "$B"/res*.zip
  local CP="$JAR"
  if [ -n "$STUBS" ]; then
    # Stub @SystemApi — compile sahaja, TIDAK masuk APK
    javac --release 17 -cp "$JAR" -d "$B/stubs" $(find "$STUBS" -name '*.java')
    CP="$JAR:$B/stubs"
  fi
  javac --release 17 -Xlint:-options -cp "$CP" -d "$B/classes" $(find "$APP/src" "$HERE/shared/src" "$B/gen" -name '*.java')
  "$BT/d8" --release --min-api 33 --lib "$JAR" --output "$B" $(find "$B/classes" -name '*.class')
  (cd "$B" && zip -q -j base.apk classes.dex)
  if [ -n "$JNI" ]; then
    # .so tidak dimampat dan dijajar halaman: app sistem memuatkannya terus dari APK
    # (extractNativeLibs=false); PackageManager tidak mengekstrak pustaka app dalam /product
    (cd "$W/jni/$JNI" && zip -q -0 -r "$B/base.apk" lib)
  fi
  "$BT/zipalign" -f -P 16 4 "$B/base.apk" "$B/aligned.apk"
  "$BT/apksigner" sign --ks "$KS" --ks-pass "pass:$PASS" --out "$OUT/$NAME.apk" "$B/aligned.apk"
  "$BT/apksigner" verify "$OUT/$NAME.apk"
  "$BT/zipalign" -c -P 16 4 "$OUT/$NAME.apk"
  ls -l "$OUT/$NAME.apk"
}

build_apk "$HERE/Assistant" Assistant "$HERE/stubs" cusassistant
build_apk "$HERE/Camera" Camera "" cuscamera
build_apk "$HERE/Browser" Browser "" cusbrowser
# model pengesan objek dikongsi dengan Assistant (satu fail dalam repo)
install -D "$HERE/Assistant/res/raw/subjek.bin" "$W/gres/raw/subjek.bin"
build_apk "$HERE/Gallery" Gallery "" cusgallery "$W/gres"

# Servis system_server (screenshot 3 jari): dex berasingan, disuntik ke services.jar oleh repack
mkdir -p "$W/ss" "$W/ssstub" "$W/ssdex"
javac --release 17 -cp "$JAR" -d "$W/ssstub" $(find "$HERE/sysservice/stubs" -name '*.java')
javac --release 17 -cp "$JAR:$W/ssstub" -d "$W/ss" $(find "$HERE/sysservice/src" -name '*.java')
"$BT/d8" --release --min-api 33 --lib "$JAR" --classpath "$W/ssstub" --output "$W/ssdex" $(find "$W/ss" -name '*.class')
cp "$W/ssdex/classes.dex" "$OUT/cusrom-services.dex"
ls -l "$OUT/cusrom-services.dex"

# Latar kaca app LineageOS: dex tambahan yang dipasang oleh repack/apkglass.py
#   launcher -> laci app dan Recents; appglass -> galeri (Glimpse);
#   sysui -> jam kaca skrin kunci dalam SystemUI
for g in launcher appglass sysui; do
  mkdir -p "$W/$g/stub" "$W/$g/cls" "$W/$g/dex"
  javac --release 17 -cp "$JAR" -d "$W/$g/stub" $(find "$HERE/$g/stubs" -name '*.java')
  javac --release 17 -cp "$JAR:$W/$g/stub" -d "$W/$g/cls" $(find "$HERE/$g/src" "$HERE/shared/src" -name '*.java')
  "$BT/d8" --release --min-api 33 --lib "$JAR" --classpath "$W/$g/stub" --output "$W/$g/dex" $(find "$W/$g/cls" -name '*.class')
  cp "$W/$g/dex/classes.dex" "$OUT/cusrom-$g.dex"
  ls -l "$OUT/cusrom-$g.dex"
done
rm -rf "$W"
