#!/usr/bin/env bash
# Pusat Kawalan tema kaca dalam emulator (CI sahaja): buka panel melalui kunci yang sama dengan servis sistem,
# gelap/cerah dan landskap. Gagal jika app ranap atau latar kaca tidak terhasil. Gambar dicetak sebagai
# base64 (blok GAMBAR) kerana artifact tidak dapat dibuka dari semua tempat.
# Guna: app/smoke-cc.sh <Assistant.apk>
set -uo pipefail
APK="$1"
PKG=my.cusrom.assistant
source "$(dirname "$0")/emulator.sh"
FAIL=0
sh() { timeout 30 "$ADB" shell "$@"; }
pip install --quiet --break-system-packages pillow || true

timeout 120 "$ADB" install -r -g "$APK" || exit 1
sh am start -W -n $PKG/.MainActivity >/dev/null 2>&1; sleep 3   # keluar daripada keadaan "stopped"
sh pm grant $PKG android.permission.WRITE_SECURE_SETTINGS
sh settings put global cusrom_cc 1
sh settings put global cusrom_cc_capable 1
sh settings put secure enabled_accessibility_services $PKG/$PKG.helper.SystemHelperService
sh settings put secure accessibility_enabled 1
sleep 8
"$ADB" logcat -d -s CusRomCC CusRomHelper AndroidRuntime | tail -30
sh dumpsys accessibility | grep -iE "Bound services|Enabled services|Crashed|Binding" | cut -c1-300

gambar() {
  "$ADB" exec-out screencap -p > /tmp/s.png
  python3 - "$1" <<'PY'
import base64, io, sys
from PIL import Image
im = Image.open('/tmp/s.png').convert('RGB'); im.thumbnail((760, 760)); b = io.BytesIO(); im.save(b, 'JPEG', quality=72)
print('GAMBAR', sys.argv[1], base64.b64encode(b.getvalue()).decode())
PY
}
buka() {
  "$ADB" logcat -c
  sh settings put global cusrom_cc_open "$(date +%s%N)"
  sleep 3
  local l; l=$("$ADB" logcat -d -s CusRomCC)
  echo "$l" | grep -E "kaca|dibuka" 
  echo "$l" | grep -q "dibuka" || { echo "GAGAL: $1 tidak dibuka"; FAIL=1; }
  echo "$l" | grep -q "kaca true" || { echo "GAGAL: $1 tanpa latar kaca"; FAIL=1; }
  gambar "$1"
  sh input keyevent BACK; sleep 2
}

sh cmd uimode night yes; sleep 2
sh am start -W -a android.settings.SETTINGS >/dev/null; sleep 4
buka gelap
sh cmd uimode night no; sleep 3
buka cerah
sh settings put system accelerometer_rotation 0
sh settings put system user_rotation 1; sleep 3
buka landskap
sh settings put system user_rotation 0
if "$ADB" logcat -d -b crash | grep -q "Process: $PKG"; then echo "RANAP"; "$ADB" logcat -d -b crash | tail -40; FAIL=1; fi
[ $FAIL = 0 ] || "$ADB" logcat -d -s CusRomCC CusRomHelper AndroidRuntime | tail -60
kill $EMU 2>/dev/null
exit $FAIL
