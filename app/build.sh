#!/usr/bin/env bash
# Bina Assistant.apk, Camera.apk, Browser.apk, Gallery.apk, Files.apk dan Launcher.apk tanpa Gradle (aapt2 + javac + d8 + apksigner dari Android SDK).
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
# ring (TLS enjin muat turun) ada bahagian C dan assembly
export CC_aarch64_linux_android="$NBIN/aarch64-linux-android33-clang" CC_x86_64_linux_android="$NBIN/x86_64-linux-android33-clang"
export AR_aarch64_linux_android="$NBIN/llvm-ar" AR_x86_64_linux_android="$NBIN/llvm-ar"
RT="${CARGO_TARGET_DIR:-$HERE/rust/target}"
for abi in ${ABIS:-arm64-v8a}; do
  case $abi in arm64-v8a) t=aarch64-linux-android ;; x86_64) t=x86_64-linux-android ;; *) echo "ABI $abi?"; exit 1 ;; esac
  # versi Rust dan sasarannya ditetapkan oleh rust/rust-toolchain.toml
  (cd "$HERE/rust" && { rustup show active-toolchain >/dev/null 2>&1 || rustup toolchain install; } && rustc -V && cargo build --release --locked --target "$t")
  for l in cusbrowser cuscamera cusassistant cusgallery cusfail cuslancar; do
    install -D "$RT/$t/release/lib$l.so" "$W/jni/$l/lib/$abi/lib$l.so"
  done
  # dimuat oleh system_server dari /system/lib64 (bukan pustaka app)
  install -D -m 644 "$RT/$t/release/libcusmuat.so" "$OUT/muat/$abi/libcusmuat.so"
done

# Power HAL Rust (vendor); ABI pertama sahaja diperlukan oleh ROM
P="$HERE/../powerhal"
rustup target add aarch64-linux-android
(cd "$P" && CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$NBIN/aarch64-linux-android35-clang" cargo build --release --locked --target aarch64-linux-android)
install -D -m 755 "${CARGO_TARGET_DIR:-$P/target}/aarch64-linux-android/release/cusrom-power-service" "$OUT/powerhal/cusrom-power-service"
# Modul HWC (75/90 Hz); nama mtk_common diberi oleh repack
P="$HERE/../hwc"
(cd "$P" && CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$NBIN/aarch64-linux-android35-clang" cargo build --release --locked --target aarch64-linux-android)
install -D -m 644 "${CARGO_TARGET_DIR:-$P/target}/aarch64-linux-android/release/libcushwc.so" "$OUT/hwc/libcushwc.so"
python3 -c 'import sys; sys.path.insert(0, sys.argv[1]); from kuasa import semak_hwc; semak_hwc(open(sys.argv[2], "rb").read())' "$HERE/../repack" "$OUT/hwc/libcushwc.so"

# build_apk <folder app> <nama apk> [folder stub compile-sahaja] [pustaka Rust] [folder aset] [source tambahan]
build_apk() {
  local APP="$1" NAME="$2" STUBS="${3:-}" JNI="${4:-}" ASET="${5:-}" MORE="${6:-}" B="$W/$2"
  mkdir -p "$B/classes" "$B/stubs"
  "$BT/aapt2" compile --dir "$APP/res" -o "$B/res.zip"
  "$BT/aapt2" link -I "$JAR" --manifest "$APP/AndroidManifest.xml" -o "$B/base.apk" \
    --java "$B/gen" --min-sdk-version 33 --target-sdk-version 36 ${ASET:+-A "$ASET"} "$B/res.zip"
  local CP="$JAR"
  if [ -n "$STUBS" ]; then
    # Stub @SystemApi — compile sahaja, TIDAK masuk APK
    javac --release 17 -cp "$JAR" -d "$B/stubs" $(find "$STUBS" -name '*.java')
    CP="$JAR:$B/stubs"
  fi
  javac --release 17 -Xlint:-options -cp "$CP" -d "$B/classes" $(find "$APP/src" $MORE "$B/gen" -name '*.java')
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

# Kertas dinding & gaya: fon jam dan model pengesan objek (satu salinan sahaja dalam repo)
mkdir -p "$W/aset/jam"
cp "$HERE"/../overlays/fonts/{Outfit,Nunito,Lexend}-VF.ttf "$W/aset/jam/"
cp "$HERE/Gallery/res/raw/subjek.bin" "$W/aset/"
build_apk "$HERE/Assistant" Assistant "$HERE/stubs" cusassistant "$W/aset" "$HERE/shared/src"
build_apk "$HERE/Camera" Camera "" cuscamera
build_apk "$HERE/Browser" Browser "" cusbrowser
build_apk "$HERE/Gallery" Gallery "" cusgallery
build_apk "$HERE/Files" Files "" cusfail
mkdir -p "$W/aset-lancar"; cp "$HERE/../overlays/fonts/Outfit-VF.ttf" "$W/aset-lancar/"
build_apk "$HERE/Launcher" Launcher "" cuslancar "$W/aset-lancar"

# Servis system_server (screenshot 3 jari): dex berasingan, disuntik ke services.jar oleh repack
mkdir -p "$W/ss" "$W/ssstub" "$W/ssdex"
javac --release 17 -cp "$JAR" -d "$W/ssstub" $(find "$HERE/sysservice/stubs" -name '*.java')
javac --release 17 -cp "$JAR:$W/ssstub" -d "$W/ss" $(find "$HERE/sysservice/src" -name '*.java')
"$BT/d8" --release --min-api 33 --lib "$JAR" --classpath "$W/ssstub" --output "$W/ssdex" $(find "$W/ss" -name '*.class')
cp "$W/ssdex/classes.dex" "$OUT/cusrom-services.dex"
ls -l "$OUT/cusrom-services.dex"
# ujian emulator sahaja, tidak masuk ROM
mkdir -p "$W/ujir" "$W/ujirdex"
javac --release 17 -cp "$JAR:$W/ssstub:$W/ss" -d "$W/ujir" "$HERE/sysservice/uji-android/com/android/server/cusrom/UjiRumah.java"
"$BT/d8" --release --min-api 33 --lib "$JAR" --classpath "$W/ss" --output "$W/ujirdex" $(find "$W/ujir" -name '*.class')
cp "$W/ujirdex/classes.dex" "$OUT/uji-rumah.dex"
build_apk "$HERE/uji-wijet" uji-wijet
for u in warna garis; do
  "$BT/aapt2" compile --dir "$HERE/uji-pek/$u/res" -o "$W/pek-$u.zip"
  "$BT/aapt2" link -I "$JAR" --manifest "$HERE/uji-pek/$u/AndroidManifest.xml" --min-sdk-version 33 --target-sdk-version 36 -o "$W/pek-$u.apk" "$W/pek-$u.zip"
  "$BT/zipalign" -f 4 "$W/pek-$u.apk" "$W/pek-$u-a.apk"
  "$BT/apksigner" sign --ks "$KS" --ks-pass "pass:$PASS" --out "$OUT/uji-pek-$u.apk" "$W/pek-$u-a.apk"
done

# Dex tambahan yang dipasang oleh repack/gantikelas.py: jam skrin kunci dalam SystemUI, gaya Recents dalam Launcher3
dex_tambahan() {   # <folder> <nama dex> [source tambahan]
  local d="$W/x-$1"; mkdir -p "$d/stub" "$d/cls" "$d/dex"
  javac --release 17 -cp "$JAR" -d "$d/stub" $(find "$HERE/$1/stubs" -name '*.java')
  javac --release 17 -cp "$JAR:$d/stub" -d "$d/cls" $(find "$HERE/$1/src" ${3:-} -name '*.java')
  "$BT/d8" --release --min-api 33 --lib "$JAR" --classpath "$d/stub" --output "$d/dex" $(find "$d/cls" -name '*.class')
  cp "$d/dex/classes.dex" "$OUT/$2"
}
dex_tambahan sysui cusrom-sysui.dex "$HERE/shared/src"
dex_tambahan recents cusrom-recents.dex
# Bila launcher lalai bukan Launcher3, ia memakai paparan Recents lain: kod yang sama atas dua kelas induk itu.
# Nama kelas mesti sama panjang dengan nama yang digantikan (gantikelas.py).
varian() {   # <kelas induk> <kelas kita> <nama dex>
  local d="$W/x-$2"; mkdir -p "$d/stub" "$d/src" "$d/cls" "$d/dex"
  sed -e "s/LauncherRecentsView/$1/g; s/CusRomLauncherRecent/$2/g; s/com\.android\.quickstep\.views\.$1/com.android.quickstep.fallback.$1/; s/^package .*/package my.cusrom.recents.sandaran;/" \
    "$HERE/recents/src/my/cusrom/recents/launcher/CusRomLauncherRecent.java" > "$d/src/$2.java"
  sed -e "s/LauncherRecentsView/$1/g; s/^package .*/package com.android.quickstep.fallback;\nimport com.android.quickstep.views.*;/" \
    "$HERE/recents/stubs/com/android/quickstep/views/LauncherRecentsView.java" > "$d/$1.java"
  javac --release 17 -cp "$JAR:$W/x-recents/stub" -d "$d/stub" "$d/$1.java"
  javac --release 17 -cp "$JAR:$W/x-recents/stub:$d/stub" -d "$d/cls" "$d/src/$2.java"
  "$BT/d8" --release --min-api 33 --lib "$JAR" --classpath "$W/x-recents/stub" --classpath "$d/stub" --output "$d/dex" $(find "$d/cls" -name '*.class')
  cp "$d/dex/classes.dex" "$OUT/$3"
}
varian FallbackWindowRecentsView CusRomSandaranTetingkapRecent cusrom-recents-w.dex
varian FallbackActivityRecentsView CusRomSandaranAktivitiKadRecent cusrom-recents-a.dex

rm -rf "$W"
