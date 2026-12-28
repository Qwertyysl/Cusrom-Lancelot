#!/usr/bin/env bash
# Pertukaran HAL Rust <-> HAL asal oleh init sebenar (CI sahaja), guna rc yang dijana repack/kuasa.py daripada rc lancelot.
# HAL "asal" di sini ialah salinan binari yang sama dengan nama HAL C++: yang diuji ialah logik init, bukan HAL C++.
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
FAIL=0; R=vendor.power-hal-aidl; A=vendor.power-hal-asal; NAMA=android.hardware.power-service.lineage-libperfmgr
svc() { sh getprop init.svc.$1; }
# jangka <keadaan Rust> <keadaan asal> <huraian>: beri init masa sehingga 12 s
jangka() {
  local i r a
  for i in $(seq 24); do r=$(svc $R); a=$(svc $A); [ "${r:-stopped}/${a:-stopped}" = "$1/$2" ] && { echo "OK: $3 (rust $(sh pidof cusrom-power-service) asal $(sh pidof $NAMA))"; return; }; sleep 0.5; done
  echo "GAGAL: $3 (rust '$r', asal '$a')"; FAIL=1; sh "dmesg | grep -E 'init:.*power' | tail -12"
}
boot "boot asal"
timeout 90 "$ADB" remount; "$ADB" reboot; sleep 8; "$ADB" wait-for-device; boot "boot selepas remount"
timeout 90 "$ADB" remount || { echo "GAGAL: remount"; exit 1; }
python3 "$HERE/../repack/kuasa.py" "$HERE/rujukan/init/asal.rc" /tmp/k.rc /vendor/bin/hw/cusrom-power-service --config /vendor/etc/cusrom-uji.json --no-wait || exit 1
sed -i "s|^\(service $A .*\)|\1 --config /vendor/etc/cusrom-uji.json --no-wait|" /tmp/k.rc
"$ADB" push "$HERE/powerhint-lancelot.json" /vendor/etc/cusrom-uji.json
"$ADB" push /tmp/k.rc /vendor/etc/init/cusrom-power.rc
"$ADB" push "$BIN/cusrom-power-service" /vendor/bin/hw/cusrom-power-service
"$ADB" push "$BIN/cusrom-power-service" /vendor/bin/hw/$NAMA
sh "chmod 755 /vendor/bin/hw/cusrom-power-service /vendor/bin/hw/$NAMA; chmod 644 /vendor/etc/cusrom-uji.json /vendor/etc/init/cusrom-power.rc; chcon u:object_r:hal_power_default_exec:s0 /vendor/bin/hw/cusrom-power-service /vendor/bin/hw/$NAMA; ls -lZ /vendor/bin/hw | grep power"
"$ADB" reboot; sleep 8; "$ADB" wait-for-device; boot "boot dengan rc baharu"
echo "SELinux: $(sh getenforce)"; sh "ps -AZ | grep -E 'power-service'"
jangka running stopped "Rust hidup semasa boot"
P=$(sh pidof cusrom-power-service)
sh setprop vendor.powerhal.config.debug x; sleep 2; jangka running stopped "mula semula kekal pada Rust"
[ "$(sh pidof cusrom-power-service)" != "$P" ] || { echo "GAGAL: tidak dimulakan semula"; FAIL=1; }
sh kill -9 "$(sh pidof cusrom-power-service)"; jangka stopped running "ranap: HAL asal mengambil alih"
P=$(sh pidof $NAMA)
sh setprop vendor.powerhal.config.debug y; sleep 2; jangka stopped running "mula semula tidak menghidupkan Rust yang ranap"
[ "$(sh pidof $NAMA)" != "$P" ] || { echo "GAGAL: asal tidak dimulakan semula"; FAIL=1; }
sh setprop persist.vendor.powerhal.enjin rust; jangka running stopped "suis ke Rust"
sh setprop persist.vendor.powerhal.enjin asal; jangka stopped running "suis ke asal"
"$ADB" reboot; sleep 8; "$ADB" wait-for-device; boot "boot dengan suis asal"
jangka stopped running "suis asal kekal selepas boot"
sh setprop persist.vendor.powerhal.enjin rust; jangka running stopped "kembali ke Rust"
sh stop; sleep 2; sh start; boot "framework dimulakan semula"; jangka running stopped "Rust hidup selepas framework dimulakan semula"
timeout 90 "$ADB" remount >/dev/null; sh mv /vendor/etc/cusrom-uji.json /vendor/etc/cusrom-uji.x
sh setprop vendor.powerhal.config.debug z; sleep 2
[ "$(svc $R)" = running ] && { echo "GAGAL: Rust hidup tanpa konfigurasi"; FAIL=1; } || echo "OK: konfigurasi rosak menghentikan Rust"
"$ADB" emu kill >/dev/null 2>&1
exit $FAIL
