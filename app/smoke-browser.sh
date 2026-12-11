#!/usr/bin/env bash
# Ujian asap CusRom Browser dalam emulator (CI sahaja): pasang, buka, tunggu senarai penapis
# dimuat turun dan dibina, buka semula, buka URL. Gagal jika proses mati; log ranap dicetak.
# Guna: app/smoke-browser.sh <Browser.apk>
set -uo pipefail
APK="$1"
SDK="${ANDROID_HOME:?}"
BIN="$SDK/cmdline-tools/latest/bin"
IMG="system-images;android-35;google_apis;x86_64"
PKG=my.cusrom.browser
ADB="$SDK/platform-tools/adb"
export ANDROID_AVD_HOME="$HOME/avd"
mkdir -p "$ANDROID_AVD_HOME"

yes | "$BIN/sdkmanager" --licenses >/dev/null 2>&1
"$BIN/sdkmanager" emulator platform-tools "$IMG" >/dev/null || exit 1
ls -l /dev/kvm
"$SDK/emulator/emulator" -accel-check || true
echo no | "$BIN/avdmanager" create avd -n smoke -k "$IMG" -d pixel_5 --force || exit 1
"$SDK/emulator/emulator" -avd smoke -no-window -no-audio -no-boot-anim -no-snapshot \
    -gpu swiftshader_indirect -camera-back none -camera-front none -accel on >/tmp/emu.log 2>&1 &
EMU=$!
booted=0
for i in $(seq 100); do
  kill -0 $EMU 2>/dev/null || break
  [ "$(timeout 10 "$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && { booted=1; break; }
  sleep 5
done
if [ $booted != 1 ]; then echo "emulator tidak boot"; tail -60 /tmp/emu.log; exit 1; fi
echo "boot selepas ~$((i * 5)) s"
"$ADB" shell getprop ro.build.version.sdk
"$ADB" shell dumpsys package com.google.android.webview | grep -m1 versionName
timeout 120 "$ADB" install -r -g "$APK" || exit 1
"$ADB" logcat -c

FAIL=0
alive() { timeout 15 "$ADB" shell pidof "$PKG" >/dev/null 2>&1; }
check() {
  # pidof sahaja tidak cukup: sistem boleh memulakan semula proses selepas ranap.
  if timeout 15 "$ADB" logcat -d -b crash 2>/dev/null | grep -q "Process: $PKG"; then
    echo "RANAP: $1"; FAIL=1
  elif alive; then echo "OK: $1"; else echo "RANAP: $1"; FAIL=1; fi
}

echo "== buka pertama"
timeout 60 "$ADB" shell am start -W -n "$PKG/.BrowserActivity"
# Tunggu muat turun senarai dan binaan penapis selepasnya (had ~150 s).
for i in $(seq 30); do
  sleep 5
  alive || break
  L="$("$ADB" logcat -d -s CusBrowser 2>/dev/null)"
  if echo "$L" | grep -q "muat turun senarai"; then
    n=$(echo "$L" | grep -c "penapis:")
    [ "$n" -ge 2 ] && { sleep 5; break; }
  fi
done
check "buka pertama + muat turun senarai"

echo "== buka semula (keadaan tersimpan)"
"$ADB" shell am force-stop "$PKG"
timeout 60 "$ADB" shell am start -W -n "$PKG/.BrowserActivity"
sleep 20
check "buka semula"

echo "== buka URL"
timeout 60 "$ADB" shell am start -W -a android.intent.action.VIEW -d https://example.com "$PKG"
sleep 25
check "buka URL"

echo "== log CusBrowser"
"$ADB" logcat -d -s CusBrowser:V AndroidRuntime:V | tail -200
echo "== log ranap"
"$ADB" logcat -d -b crash | tail -200
"$ADB" emu kill >/dev/null 2>&1 || true
exit $FAIL
