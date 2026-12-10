#!/usr/bin/env bash
# Builds the optional PanVK (Mesa) Vulkan driver for CusRom from source and packages it as an
# Android "updatable graphics driver" APK (my.cusrom.gpudriver). Nothing prebuilt is used:
# zenithblue-oss/panvk-kbase-android (patch series, MIT scaffolding) and upstream Mesa are both
# pinned to exact commits below.
#
# Usage: gpu/panvk/build.sh <out-dir>
# Needs: ANDROID_HOME with ndk + build-tools + platforms (GitHub ubuntu runner), JDK, host packages
#        listed in .github/workflows (meson, ninja, llvm/clang/libclc/spirv dev packages).
# Output: <out-dir>/CusRomGpuDriver.apk and <out-dir>/panvk-build.txt (provenance)
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
OUT="$(mkdir -p "$1" && cd "$1" && pwd)"
W="${PANVK_WORK:-$HERE/work}"
ZB_REPO="https://github.com/zenithblue-oss/panvk-kbase-android"
ZB_COMMIT="cf70e02b918e1864cbcd746a7fefa57b96c673ce"     # 2026-10-31, Mesa PanVK 26.3.1 (build 122i)
MESA_REPO="https://gitlab.freedesktop.org/mesa/mesa.git"
MESA_COMMIT="5a07217f034b3e50d8c7c7794f97a2df1742613b"   # sources.lock of ZB_COMMIT
# Android libvulkan loads "vulkan.<ro.hardware.vulkan | ro.board.platform>.so" from the driver
# package; lancelot's vendor driver is vulkan.mt6768.so (ro.board.platform=mt6768).
LIBNAME="vulkan.mt6768.so"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[ -d "$SDK" ] || { echo "ANDROID_HOME missing"; exit 1; }
NDK="${ANDROID_NDK_ROOT:-${ANDROID_NDK_LATEST_HOME:-$(ls -d "$SDK"/ndk/* | sort -V | tail -1)}}"
echo "NDK: $NDK"
mkdir -p "$W"
export GIT_AUTHOR_NAME=cusrom GIT_AUTHOR_EMAIL=cusrom@localhost GIT_COMMITTER_NAME=cusrom GIT_COMMITTER_EMAIL=cusrom@localhost

# 1. sources, exact commits only
if [ ! -d "$W/zb/.git" ]; then
  git init -q "$W/zb" && git -C "$W/zb" remote add origin "$ZB_REPO"
fi
git -C "$W/zb" fetch -q --depth 1 origin "$ZB_COMMIT"
git -C "$W/zb" checkout -q --detach "$ZB_COMMIT"
chmod +x "$W/zb"/scripts/*.sh   # committed without the executable bit
grep -q "$MESA_COMMIT" "$W/zb/sources.lock" || { echo "sources.lock does not pin $MESA_COMMIT"; exit 1; }
rm -rf "$W/mesa"
git init -q "$W/mesa" && git -C "$W/mesa" remote add origin "$MESA_REPO"
git -C "$W/mesa" fetch -q --depth 1 origin "$MESA_COMMIT"
git -C "$W/mesa" checkout -q --detach "$MESA_COMMIT"

# 2. patch series (strict: any drift stops the build)
"$W/zb/scripts/prepare-rc5-tree.sh" --mesa "$W/mesa"

# 3. target deps; zlib linked statically so the driver needs only LLNDK/VNDK-SP libraries
ANDROID_NDK_ROOT="$NDK" "$W/zb/scripts/build-android-deps.sh" --api 29 --ndk "$NDK"
sed -i 's|^Libs: -lz$|Libs: -l:libz.a|' "$W/zb/work/android-deps/lib/pkgconfig/zlib.pc"

# 4. build (host codegen tools first, then the Bionic arm64 ICD)
MESA="$W/mesa" ANDROID_NDK_ROOT="$NDK" "$W/zb/scripts/build-android.sh" --profile g52-v7-jm --api 29 --ndk "$NDK"
SO="$W/zb/dist/android-g52-v7-jm/libvulkan_panfrost.so"
NDK_BIN="$(ls -d "$NDK"/toolchains/llvm/prebuilt/linux-x86_64/bin)"

# 5. checks: Android HAL entry point + only libraries the updatable driver namespace can reach
"$NDK_BIN/llvm-nm" -D --defined-only "$SO" | grep -qw HMI || { echo "FAIL: no HMI (hwvulkan HAL) symbol"; exit 1; }
NEEDED="$("$NDK_BIN/llvm-readelf" -d "$SO" | sed -n 's/.*(NEEDED).*\[\(.*\)\]/\1/p' | sort | tr '\n' ' ')"
echo "NEEDED: $NEEDED"
for n in $NEEDED; do
  case "$n" in
    libc.so|libm.so|libdl.so|liblog.so|libnativewindow.so|libsync.so|libvndksupport.so) ;;
    libcutils.so|libhardware.so|libutils.so|libc++.so|libz.so) ;;   # VNDK-SP
    *) echo "FAIL: $n is not reachable from the updatable driver namespace"; exit 1 ;;
  esac
done

# 6. APK: lib stored uncompressed + page aligned so it is loaded straight from the APK
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
JAR="$(ls -d "$SDK"/platforms/android-* | sort -V | tail -1)/android.jar"
P="$W/pkg"; rm -rf "$P"; mkdir -p "$P/lib/arm64-v8a"
cp "$SO" "$P/lib/arm64-v8a/$LIBNAME"
cp -r "$HERE/driver/res" "$P/res"
sed -i "s|>L0<|>L$(date +%s)<|" "$P/res/values/strings.xml"   # com.android.graphics.driver.build_time
"$BT/aapt2" compile --dir "$P/res" -o "$P/res.zip"
"$BT/aapt2" link -I "$JAR" --manifest "$HERE/driver/AndroidManifest.xml" -A "$HERE/driver/assets" \
  --min-sdk-version 33 --target-sdk-version 36 -o "$P/base.apk" "$P/res.zip"
(cd "$P" && zip -q -0 base.apk "lib/arm64-v8a/$LIBNAME")
"$BT/zipalign" -f -p 4 "$P/base.apk" "$P/aligned.apk"
KS="$P/k.jks"
if [ -n "${CUSROM_APP_KEYSTORE:-}" ]; then
  echo "$CUSROM_APP_KEYSTORE" | base64 -d > "$KS"; PASS="${CUSROM_APP_KEYPASS:-cusrom}"
else
  PASS="cusrom-$RANDOM$RANDOM"
  keytool -genkeypair -keystore "$KS" -storepass "$PASS" -keypass "$PASS" -alias cusrom \
    -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=CusROM" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KS" --ks-pass "pass:$PASS" --out "$OUT/CusRomGpuDriver.apk" "$P/aligned.apk"
"$BT/apksigner" verify "$OUT/CusRomGpuDriver.apk"
"$BT/zipalign" -c -p 4 "$OUT/CusRomGpuDriver.apk"
# 7. print what the ROM will ship, and fail on anything the loader would reject
A="$OUT/CusRomGpuDriver.apk"
"$NDK_BIN/llvm-nm" -D --defined-only "$SO" | grep -w HMI
"$BT/aapt2" dump badging "$A" | grep -iE "^package:|sdkversion|native-code"
TSDK="$("$BT/aapt2" dump badging "$A" | sed -n "s/^targetSdkVersion:'\([0-9]*\)'.*/\1/p")"
echo "targetSdk: ${TSDK:-missing}"
[ "${TSDK:-0}" -ge 26 ] || { echo "FAIL: targetSdk missing or below O (driver would be ignored)"; exit 1; }
"$BT/aapt2" dump xmltree --file AndroidManifest.xml "$A" | grep -E "forceQueryable|build_time|hasCode|extractNativeLibs" -A1
BTIME="$("$BT/aapt2" dump resources "$A" | grep -A2 "string/build_time" | grep -oE 'L[0-9]{10}' | head -1)"
echo "build_time: ${BTIME:-missing}"
[ -n "$BTIME" ] || { echo "FAIL: build_time not L<epoch>"; exit 1; }
unzip -v "$A" | grep -E "lib/|assets/"
unzip -v "$A" "lib/arm64-v8a/$LIBNAME" | grep -q " Stored " || { echo "FAIL: $LIBNAME is compressed"; exit 1; }
unzip -p "$A" assets/sphal_libraries.txt
"$BT/apksigner" verify --print-certs "$A" | grep -E "DN|SHA-256"
{
  echo "panvk-kbase-android $ZB_COMMIT"
  echo "mesa $MESA_COMMIT + $(git -C "$W/mesa" rev-list --count "$MESA_COMMIT"..HEAD) patches"
  echo "lib $LIBNAME sha256 $(sha256sum "$SO" | cut -d' ' -f1)"
  echo "needed $NEEDED"
} | tee "$OUT/panvk-build.txt"
ls -l "$OUT"
