#!/usr/bin/env bash
# Gaya Recents CusRom dalam Launcher3 emulator yang ditampal oleh repack/gantikelas.py, sama seperti dalam ROM (CI sahaja).
# Guna: app/smoke-recents.sh <folder apk>
set -uo pipefail
D="$1"; FAIL=0; H="$(cd "$(dirname "$0")" && pwd)"
ARG17=("$@"); source "$H/imej17.sh"
source "$H/emulator.sh"
gagal() { echo "GAGAL: $*"; FAIL=1; }
hidup() {
  "$ADB" reboot; sleep 10; "$ADB" wait-for-device
  local i; for i in $(seq 60); do [ "$(timeout 8 "$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 3; done
  "$ADB" root >/dev/null; sleep 4; "$ADB" wait-for-device; sleep 8
}
log() { adb logcat -d -s CusRomRecents; }
"$ADB" root >/dev/null; sleep 4; "$ADB" wait-for-device
timeout 90 "$ADB" remount; hidup; timeout 90 "$ADB" remount || exit 1
L=$(sh "cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN" | tail -1 | cut -d/ -f1 | tr -d '\r')
U=$(sh pm path "$L" | tr -d '\r' | sed 's/package://' | head -1); echo "launcher: $L $U"
"$ADB" pull "$U" /tmp/l3.apk >/dev/null
python3 "$H/../repack/gantikelas.py" recents /tmp/l3.apk "$D/cusrom-recents.dex" /tmp/l32.apk || { kelas_ada /tmp/l3.apk "RecentsView|QuickstepLauncher"; imej_lain; } || { gagal "launcher emulator tidak sepadan, gaya tidak diuji"; exit 1; }
timeout 90 "$ADB" push /tmp/l32.apk "$U" >/dev/null; sh "rm -rf $(dirname "$U")/oat; chmod 644 $U; restorecon $U"
hidup
sh settings put system accelerometer_rotation 0; sh settings put system screen_off_timeout 600000
read -r W T < <(sh wm size | tail -1 | grep -oE "[0-9]+x[0-9]+" | tr x ' ')
log | tail -3; log | grep -q "gaya 1" || gagal "gaya lalai bukan tindanan"
pl() { sh pidof "$L" | tr -d '\r'; }
P=$(pl)
isi() {
  for a in android.settings.SETTINGS android.settings.WIFI_SETTINGS android.intent.action.DIAL android.settings.DISPLAY_SETTINGS android.settings.SOUND_SETTINGS; do sh am start -W -a $a -f 0x18000000 >/dev/null; sleep 1.5; done
  sh am start -W -a android.intent.action.SHOW_ALARMS -f 0x10000000 >/dev/null; sleep 1.5
  sh am start -W -a android.intent.action.VIEW -t "vnd.android.cursor.dir/contact" -f 0x10000000 >/dev/null; sleep 1.5
}
atas() { sh dumpsys activity activities | grep -m1 -E "topResumedActivity|mResumedActivity" | tr -d '\r'; }
isyarat() { sh input swipe $((W/2)) $((T-8)) $((W/2)) $((T*55/100)) 900; sleep 2.5; }    # leret perlahan dari bawah
isi
for g in 1 2 3; do
  echo "== gaya $g"; sh settings put global cusrom_recents $g; sleep 1; adb logcat -c
  sh input keyevent KEYCODE_APP_SWITCH; sleep 3; gambar "gaya$g"
  log | grep "masuk gaya $g" || { [ $g = 2 ] || gagal "gaya $g tidak masuk"; }
  sh input swipe $((W/2)) $((T/2)) $((W/2)) $((T/2)) 900; sleep 1.5; gambar "gaya${g}_menu"; sh input keyevent 4; sleep 1
  log | grep -q "menu " || gagal "menu gaya $g tidak keluar"
  if [ $g = 3 ]; then sh input swipe $((W/2)) $((T*70/100)) $((W/2)) $((T*35/100)) 300; else sh input swipe $((W*35/100)) $((T/2)) $((W*75/100)) $((T/2)) 250; fi
  sleep 1.5; gambar "gaya${g}_tatal"
  A="$(atas)"; [ $g = 1 ] && sh input tap $((W*4/100)) $((T/2)) || sh input tap $((W/3)) $((T/2)); sleep 3; gambar "gaya${g}_buka"
  B="$(atas)"; echo "sebelum: $A"; echo "selepas: $B"; grep -q "$L" <<<"$B" && gagal "gaya $g: ketik kad tidak membuka app"
  isyarat; gambar "gaya${g}_isyarat"; log | grep -q "masuk gaya $g" || gagal "gaya $g tidak masuk selepas isyarat"
  sh input keyevent 3; sleep 2
done
sh settings put global cusrom_recents 1; sleep 1
sh cmd uimode night yes; sleep 3; sh input keyevent KEYCODE_APP_SWITCH; sleep 3; gambar gelap1; sh input keyevent 3; sleep 1
sh settings put global cusrom_recents 3; sleep 1; sh input keyevent KEYCODE_APP_SWITCH; sleep 3; gambar gelap3; sh input keyevent 3; sleep 1; sh cmd uimode night no; sleep 3
echo "== landskap"
sh am start -W -a android.settings.SETTINGS >/dev/null; sh settings put system user_rotation 1; sleep 4
for g in 1 3; do sh settings put global cusrom_recents $g; sleep 1; sh input keyevent KEYCODE_APP_SWITCH; sleep 3; gambar "landskap$g"; sh am start -W -a android.settings.SETTINGS >/dev/null; sleep 2; done
sh settings put system user_rotation 0; sleep 3
echo "== leret tutup dan buang semua"
n() { sh dumpsys activity recents | grep -c "Recent #"; }
sh settings put global cusrom_recents 1; sleep 1; sh input keyevent 3; sleep 1; X=$(n); sh input keyevent KEYCODE_APP_SWITCH; sleep 3
sh input swipe $((W/2)) $((T/2)) $((W/2)) $((T/12)) 200; sleep 2; gambar tutup_satu; Y=$(n); echo "app: $X -> $Y"; [ "$Y" -lt "$X" ] || gagal "leret atas tidak menutup app"
K=$(sh dumpsys activity top | wc -l); sh input tap $((W*70/100)) $((T*90/100)); sleep 3; gambar buang_semua; Z=$(n); echo "app: $Y -> $Z"
log | grep -q "buang semua" || gagal "butang buang semua tidak ditekan"; [ "$Z" -lt "$Y" ] || gagal "app tidak dibuang"
sh input keyevent 3; sleep 1
echo "== Android asal"; isi; sh settings put global cusrom_recents 0; sleep 1; sh input keyevent KEYCODE_APP_SWITCH; sleep 3; gambar asal; sh input keyevent 3
[ "$(pl)" = "$P" ] || gagal "launcher dimulakan semula ($P -> $(pl))"
adb logcat -d -s CusRomRecents:W | grep -v "beginning of" | tail -30; adb logcat -d -s CusRomRecents:W | grep -q " W CusRomRecents" && FAIL=1
adb logcat -d -b crash -s AndroidRuntime:E | grep -A14 FATAL | head -60 && FAIL=1
exit $FAIL
