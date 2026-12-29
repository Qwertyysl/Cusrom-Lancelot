#!/usr/bin/env bash
# HAL Rust di bawah init sebenar (CI sahaja), guna rc yang dijana repack/kuasa.py daripada rc lancelot: hidup semasa boot dan
# sentiasa dimulakan semula oleh init. Tiada HAL lain sebagai sandaran.
# Guna: powerhal/init-emulator.sh <folder binari x86_64>
set -uo pipefail
BIN="$(cd "$1" && pwd)"; HERE="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_HOME:?}"; TOOLS="$SDK/cmdline-tools/latest/bin"; ADB="$SDK/platform-tools/adb"
export ANDROID_AVD_HOME="$HOME/avd"; mkdir -p "$ANDROID_AVD_HOME"
IMG="system-images;android-35;google_apis;x86_64"
yes | "$TOOLS/sdkmanager" --licenses >/dev/null 2>&1
"$TOOLS/sdkmanager" emulator platform-tools "$IMG" >/tmp/sdk.log 2>&1 || { tail -5 /tmp/sdk.log; exit 1; }
echo no | "$TOOLS/avdmanager" create avd -n init -k "$IMG" -d pixel_5 --force || exit 1
"$SDK/emulator/emulator" -avd init -no-window -no-audio -no-boot-anim -no-snapshot -writable-system \
    -gpu swiftshader_indirect -camera-back none -camera-front none -accel on >/tmp/emu.log 2>&1 &
sh() { timeout "${W:-30}" "$ADB" shell "$@" 2>&1 | tr -d '\r'; }
boot() { local i; for i in $(seq 80); do [ "$(W=8 sh getprop sys.boot_completed)" = 1 ] && { echo "$1 siap"; "$ADB" root >/dev/null; sleep 3; "$ADB" wait-for-device; return 0; }; sleep 3; done; echo "GAGAL: $1"; tail -30 /tmp/emu.log; exit 1; }
FAIL=0; R=vendor.power-hal-aidl
svc() { sh getprop init.svc.$1; }
pid() { sh pidof cusrom-power-service; }
# hidup <pid lama> <huraian>: servis berjalan dengan proses baharu; init menunggu 5 s sebelum menghidupkan semula
hidup() {
  local i p
  for i in $(seq 30); do p=$(pid); [ "$(svc $R)" = running ] && [ -n "$p" ] && [ "$p" != "$1" ] && { echo "OK: $2 (pid $p)"; return; }; sleep 0.5; done
  echo "GAGAL: $2 ($(svc $R), pid '$p')"; FAIL=1; sh "dmesg | grep -E 'init:.*power' | tail -12"
}
boot "boot asal"
timeout 90 "$ADB" remount; "$ADB" reboot; sleep 8; "$ADB" wait-for-device; boot "boot selepas remount"
timeout 90 "$ADB" remount || { echo "GAGAL: remount"; exit 1; }
python3 "$HERE/../repack/kuasa.py" "$HERE/rujukan/init/asal.rc" /tmp/k.rc /vendor/bin/hw/cusrom-power-service --config /vendor/etc/cusrom-uji.json --no-wait || exit 1
# HAL contoh emulator dibuang: hanya satu HAL, seperti dalam ROM
sh "grep -l 'android.hardware.power-service.example' /vendor/etc/init/*.rc | xargs rm -f"
"$ADB" push "$HERE/powerhint-lancelot.json" /vendor/etc/cusrom-uji.json
"$ADB" push /tmp/k.rc /vendor/etc/init/cusrom-power.rc
"$ADB" push "$BIN/cusrom-power-service" /vendor/bin/hw/cusrom-power-service
sh "chmod 755 /vendor/bin/hw/cusrom-power-service; chmod 644 /vendor/etc/cusrom-uji.json /vendor/etc/init/cusrom-power.rc; chcon u:object_r:hal_power_default_exec:s0 /vendor/bin/hw/cusrom-power-service; ls -lZ /vendor/bin/hw | grep power"
"$ADB" reboot; sleep 8; "$ADB" wait-for-device; boot "boot dengan rc baharu"
echo "SELinux: $(sh getenforce)"; sh "ps -AZ | grep -E 'power-service'"
hidup "" "hidup semasa boot"
P=$(pid); sh setprop vendor.powerhal.config.debug x; hidup "$P" "dimulakan semula oleh arahan restart"
for n in 1 2 3; do P=$(pid); sh kill -9 "$P"; hidup "$P" "ranap $n: init menghidupkannya semula"; done
# IPower/default mesti milik proses kita (dumpsys --pid), bukan sekadar wujud
daftar() {
  local i d
  for i in $(seq 20); do d=$(sh dumpsys --pid android.hardware.power.IPower/default | grep -oE '[0-9]+' | tail -1); [ -n "$d" ] && [ "$d" = "$(pid)" ] && { echo "OK: IPower berdaftar $1 (pid $d)"; return; }; sleep 0.5; done
  echo "GAGAL: IPower bukan milik kita $1 (pemilik '$d', kita '$(pid)')"; FAIL=1
}
daftar "selepas ranap"
P=$(pid); sh stop; sleep 2; sh start; boot "framework dimulakan semula"; hidup "" "hidup selepas framework dimulakan semula"; daftar "selepas framework dimulakan semula"
"$ADB" emu kill >/dev/null 2>&1
exit $FAIL
