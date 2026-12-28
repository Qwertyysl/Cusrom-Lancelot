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
  "$ADB" root >/dev/null; sleep 4; "$ADB" wait-for-device; sleep 8; sh svc power stayon true; sh input keyevent KEYCODE_WAKEUP; sh wm dismiss-keyguard
}
log() { adb logcat -d -s CusRomRecents; }
"$ADB" root >/dev/null; sleep 4; "$ADB" wait-for-device
timeout 90 "$ADB" remount; hidup; timeout 90 "$ADB" remount || exit 1
L=$(sh "cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN" | tail -1 | cut -d/ -f1 | tr -d '\r')
U=$(sh pm path "$L" | tr -d '\r' | sed 's/package://' | head -1); echo "launcher: $L $U"
"$ADB" pull "$U" /tmp/l3.apk >/dev/null
python3 "$H/../repack/gantikelas.py" recents /tmp/l3.apk "$D/cusrom-recents.dex" /tmp/l32.apk || { kelas_ada /tmp/l3.apk "RecentsView|QuickstepLauncher"; imej_lain; } || { gagal "launcher emulator tidak sepadan, gaya tidak diuji"; exit 1; }
uji_grafik
timeout 90 "$ADB" push /tmp/l32.apk "$U" >/dev/null; sh "rm -rf $(dirname "$U")/oat; chmod 644 $U; restorecon $U"
hidup
sh settings put system accelerometer_rotation 0; sh settings put system screen_off_timeout 600000
read -r W T < <(sh wm size | tail -1 | grep -oE "[0-9]+x[0-9]+" | tr x ' ')
log | tail -3; log | grep -q "gaya 1" || gagal "gaya lalai bukan tindanan"
pl() { sh pidof "$L" | tr -d '\r'; }
isi() {
  for a in android.settings.SETTINGS android.settings.WIFI_SETTINGS android.intent.action.DIAL android.settings.DISPLAY_SETTINGS android.settings.SOUND_SETTINGS; do sh am start -W -a $a -f 0x18000000 >/dev/null; sleep 1.5; done
  sh am start -W -a android.intent.action.SHOW_ALARMS -f 0x10000000 >/dev/null; sleep 1.5
  sh am start -W -a android.intent.action.VIEW -t "vnd.android.cursor.dir/contact" -f 0x10000000 >/dev/null; sleep 1.5
}
atas() { sh dumpsys activity activities | grep -m1 -E "topResumedActivity|mResumedActivity" | tr -d '\r'; }
isyarat() { sh input swipe $((W/2)) $((T-8)) $((W/2)) $((T*55/100)) 900; sleep 2.5; }    # leret perlahan dari bawah
sihat() { sh pidof system_server | tr -d '\r'; }
# tunggu sistem pulih selepas ranap grafik emulator
pulih() { local i; for i in $(seq 40); do sh dumpsys activity activities 2>/dev/null | grep -q "topResumedActivity.*$L" && break; sh input keyevent 82 >/dev/null 2>&1; sh input keyevent 3 >/dev/null 2>&1; sleep 3; done; sleep 4; }
# cuba <nama> <fungsi> [hujah]: jika system_server berganti semasa bahagian itu, keputusannya dibuang dan ia diulang
cuba() {
  local n="$1" i s f; shift
  for i in 1 2 3 4; do
    s=$(sihat); f=$FAIL; echo "== $n (cubaan $i)"; "$@"
    [ "$(sihat)" = "$s" ] && return
    echo "system_server berganti, keputusan $n di atas tidak dikira"; FAIL=$f; pulih
  done
  gagal "$n: sistem emulator ranap setiap kali"
}
asal() { sh settings put global cusrom_recents 0; sleep 1; isi; sh input keyevent KEYCODE_APP_SWITCH; sleep 3; gambar asal; sh input keyevent 3; sleep 1; isyarat; gambar asal_isyarat; sh input keyevent 3; sleep 1; }
gaya() {
  local g=$1 A B
  sh settings put global cusrom_recents $g; sleep 1; isi; adb logcat -c
  sh input keyevent KEYCODE_APP_SWITCH; sleep 3; gambar "gaya$g"
  log | grep "masuk gaya $g" || gagal "gaya $g tidak masuk"
  sh input swipe $((W/2)) $((T/2)) $((W/2)) $((T/2)) 900; sleep 1.5; gambar "gaya${g}_menu"; sh input keyevent 4; sleep 1
  log | grep -q "menu " || gagal "menu gaya $g tidak keluar"
  if [ $g = 3 ]; then sh input swipe $((W/2)) $((T*70/100)) $((W/2)) $((T*35/100)) 300; else sh input swipe $((W*35/100)) $((T/2)) $((W*75/100)) $((T/2)) 250; fi
  sleep 1.5; gambar "gaya${g}_tatal"
  A="$(atas)"; if [ $g = 1 ]; then sh input tap $((W*4/100)) $((T/2)); else sh input tap $((W/3)) $((T/2)); fi; sleep 3; gambar "gaya${g}_buka"
  B="$(atas)"; echo "sebelum: $A"; echo "selepas: $B"; grep -q "$L" <<<"$B" && gagal "gaya $g: ketik kad tidak membuka app"
  adb logcat -c; isyarat; gambar "gaya${g}_isyarat"; log | grep -q "masuk gaya $g" || gagal "gaya $g tidak masuk selepas isyarat"
  sh input keyevent 3; sleep 2
}
gelap() { local g; sh cmd uimode night yes; sleep 3; for g in 1 3; do sh settings put global cusrom_recents $g; sleep 1; sh input keyevent KEYCODE_APP_SWITCH; sleep 3; gambar gelap$g; sh input keyevent 3; sleep 1; done; sh cmd uimode night no; sleep 3; }
landskap() {
  local g; sh am start -W -a android.settings.SETTINGS >/dev/null; sh settings put system user_rotation 1; sleep 4
  for g in 1 2 3; do sh settings put global cusrom_recents $g; sleep 1; sh input keyevent KEYCODE_APP_SWITCH; sleep 3; gambar "landskap$g"; sh am start -W -a android.settings.SETTINGS >/dev/null; sleep 2; done
  sh settings put system user_rotation 0; sleep 3
}
n() { sh dumpsys activity recents | grep -c "Recent #"; }
buang() {
  local X Y Z; sh settings put global cusrom_recents 1; sleep 1; isi; sh input keyevent 3; sleep 1; X=$(n); sh input keyevent KEYCODE_APP_SWITCH; sleep 3
  sh input swipe $((W/2)) $((T/2)) $((W/2)) $((T/12)) 200; sleep 2; gambar tutup_satu; Y=$(n); echo "app: $X -> $Y"; [ "$Y" -lt "$X" ] || gagal "leret atas tidak menutup app"
  sh input tap $((W*70/100)) $((T*90/100)); sleep 3; gambar buang_semua; Z=$(n); echo "app: $Y -> $Z"
  log | grep -q "buang semua" || gagal "butang buang semua tidak ditekan"; [ "$Z" -lt "$Y" ] || gagal "app tidak dibuang"
  sh input keyevent 3; sleep 1
}
"$ADB" logcat -b crash -c
cuba "Android asal" asal
SP=$(sihat); P=$(pl)
for g in 1 2 3; do cuba "gaya $g" gaya $g; done
cuba gelap gelap; cuba landskap landskap; cuba "tutup dan buang semua" buang
[ "$(sihat)" != "$SP" ] || [ "$(pl)" = "$P" ] || gagal "launcher dimulakan semula ($P -> $(pl))"
adb logcat -d -s CusRomRecents:W | grep " W CusRomRecents" | tail -30 && FAIL=1
lapor_ranap
"$ADB" logcat -d -b crash -s AndroidRuntime:E | grep -A14 "FATAL" | grep -v "^--" > /tmp/ranap.txt
python3 - <<'PY' || FAIL=1
import re
b = re.split(r'(?=.*FATAL EXCEPTION)', open('/tmp/ranap.txt').read(), flags=0)
b = [x for x in b if 'FATAL' in x and 'DeadSystem' not in x]
print('ranap app:', len(b)); print('\n'.join(b)[:5000])
raise SystemExit(any('launcher3' in x or 'cusrom' in x for x in b))
PY
exit $FAIL
