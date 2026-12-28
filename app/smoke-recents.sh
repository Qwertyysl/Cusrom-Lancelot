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
# leretan sebagai peristiwa berasingan: emulator perlahan menggabungkan "input swipe" menjadi satu gerakan. tarik x1 y1 x2 y2 [tahan]
tarik() { sh "input motionevent DOWN $1 $2; for i in 1 2 3 4 5 6 7 8; do input motionevent MOVE \$(($1 + ($3 - $1) * i / 8)) \$(($2 + ($4 - $2) * i / 8)); done; sleep ${5:-0}; input motionevent UP $3 $4"; }
isyarat() { tarik $((W/2)) $((T-6)) $((W/2)) $((T*55/100)) 0.8; sleep 3; }    # leret dari bawah dan tahan
teks() { sh uiautomator dump /data/local/tmp/u.xml >/dev/null 2>&1; adb exec-out cat /data/local/tmp/u.xml | python3 -c "
import re,sys
m=re.search(r'text=\"'+re.escape(sys.argv[1])+r'\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]',sys.stdin.read())
if m: a,b,c,d=map(int,m.groups()); print((a+c)//2,(b+d)//2)" "$1"; }
sebab() { adb logcat -d | grep -E "TaskView|CusRomRecents|RecentsView|ActivityTaskManager: START" | tail -${1:-15} | cut -c1-260; }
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
  sh input swipe $((W/3)) $((T*45/100)) $((W/3)) $((T*45/100)) 900; sleep 1.5; gambar "gaya${g}_menu"; sh input keyevent 4; sleep 1
  sh dumpsys window | grep -m1 mCurrentFocus | grep -q "$L" || gagal "gaya $g: Kembali menutup Recents, bukan menu sahaja"
  log | grep -q "menu " || gagal "menu gaya $g tidak keluar"
  if [ $g = 3 ]; then tarik $((W/2)) $((T*70/100)) $((W/2)) $((T*35/100)); else tarik $((W*35/100)) $((T/2)) $((W*80/100)) $((T/2)); fi
  sleep 1.5; gambar "gaya${g}_tatal"
  A="$(atas)"; if [ $g = 1 ]; then sh input tap $((W*4/100)) $((T/2)); else sh input tap $((W/3)) $((T/2)); fi; sleep 3; gambar "gaya${g}_buka"
  B="$(atas)"; echo "sebelum: $A"; echo "selepas: $B"; grep -q "$L" <<<"$B" && { gagal "gaya $g: ketik kad tidak membuka app"; sebab; }
  adb logcat -c; isyarat; gambar "gaya${g}_isyarat"; log | grep -q "masuk gaya $g" || { gagal "gaya $g tidak masuk selepas isyarat"; sebab; }
  # app masih hidup di belakang lubang kad depan: kad mesti kekal sepadan dengannya di tengah tatalan dan selepasnya
  if [ $g = 1 ]; then
    sh input motionevent DOWN $((W*30/100)) $((T/2)); sh input motionevent MOVE $((W*40/100)) $((T/2)); sh input motionevent MOVE $((W*55/100)) $((T/2)); sleep 0.5; gambar gaya1_hidup_tengah
    sh input motionevent MOVE $((W*85/100)) $((T/2)); sh input motionevent UP $((W*85/100)) $((T/2)); sleep 1.5; gambar gaya1_hidup_tatal
    tarik $((W*70/100)) $((T/2)) $((W*20/100)) $((T/2)); sleep 1.5; gambar gaya1_hidup_balik
  fi
  sh input keyevent 3; sleep 2; gambar "gaya${g}_utama"
}
gelap() { local g; sh cmd uimode night yes; sleep 3; for g in 1 3; do sh settings put global cusrom_recents $g; sleep 1; sh input keyevent KEYCODE_APP_SWITCH; sleep 3; gambar gelap$g; sh input keyevent 3; sleep 1; done; sh cmd uimode night no; sleep 3; }
landskap() {
  local g x y
  for g in 1 2 3; do
    sh settings put global cusrom_recents $g; sh settings put system user_rotation 0; sh am start -W -a android.settings.SETTINGS >/dev/null; sleep 2
    sh settings put system user_rotation 1; sleep 4; adb logcat -c
    tarik $((T/2)) $((W-6)) $((T/2)) $((W*45/100)) 0.8; sleep 3; gambar "landskap$g"
    log | grep "masuk gaya" | tail -1; log | grep -q "putaran [1-9]" || gagal "gaya $g: Recents landskap tidak menghadap pengguna"
    # dengan app hidup paparan kekal melintang; gaya yang menukarnya kepada gambar kembali menegak
    if sh dumpsys window displays | grep -m1 -oE "cur=[0-9]+x[0-9]+" | grep -q "cur=$T"; then x=$((T/2)) y=$((W/2)); else x=$((W/2)) y=$((T/2)); fi
    [ $g = 2 ] || { sh input swipe $x $y $x $y 900; sleep 1.5; gambar "landskap${g}_menu"; log | grep -q "menu " || gagal "menu landskap gaya $g tidak keluar"; sh input keyevent 4; sleep 1; }
    sh input keyevent 3; sleep 2
  done
  sh settings put system user_rotation 0; sleep 3
}
# masa bingkai launcher semasa masuk, menatal laju dan keluar; sama untuk setiap gaya, jadi boleh dibanding
ukur() {
  local g i; isi
  for g in 0 2 1 0 2 1; do
    sh settings put global cusrom_recents $g; sh am start -W -a android.settings.SETTINGS >/dev/null; sleep 3
    sh dumpsys gfxinfo "$L" reset >/dev/null; isyarat
    for i in 1 2 3; do sh input swipe $((W*30/100)) $((T/2)) $((W*85/100)) $((T/2)) 120; sleep 0.9; done
    for i in 1 2 3; do sh input swipe $((W*70/100)) $((T/2)) $((W*15/100)) $((T/2)) 120; sleep 0.9; done
    echo "UKUR gaya $g: $(sh dumpsys gfxinfo "$L" | tr -d '\r' | grep -E "^(Total frames|Janky frames:|50th|90th|95th|50th gpu|90th gpu)" | sed 's/ percentile//;s/ rendered//' | tr '\n' ' ')"
    sh input keyevent 3; sleep 1.5
  done
}
n() { sh dumpsys activity recents | grep -c "Recent #"; }
buang() {
  local X Y Z; sh settings put global cusrom_recents 1; sleep 1; isi; sh input keyevent 3; sleep 1; X=$(n); sh input keyevent KEYCODE_APP_SWITCH; sleep 3
  tarik $((W/2)) $((T/2)) $((W/2)) $((T/14)); sleep 2; gambar tutup_satu; Y=$(n); echo "app: $X -> $Y"; [ "$Y" -lt "$X" ] || gagal "leret atas tidak menutup app"
  sh input tap $(teks "Clear all"); sleep 3; gambar buang_semua; Z=$(n); echo "app: $Y -> $Z"
  log | grep -q "buang semua" || gagal "butang buang semua tidak ditekan"; [ "$Z" -lt "$Y" ] || gagal "app tidak dibuang"
  sh input keyevent 3; sleep 1
}
sh cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural; sleep 5
"$ADB" logcat -b crash -c
cuba "Android asal" asal
SP=$(sihat); P=$(pl)
for g in 1 2 3; do cuba "gaya $g" gaya $g; done
cuba ukur ukur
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
