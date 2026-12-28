#!/usr/bin/env bash
# Panel butang volume dalam emulator (CI sahaja): enam gaya, dua sisi, gelap/cerah dan landskap. Seret, tahan, tutup.
# Guna: app/smoke-vol.sh <Assistant.apk>
set -uo pipefail
APK="$1"
PKG=my.cusrom.assistant
source "$(dirname "$0")/emulator.sh"
FAIL=0
adb root >/dev/null; sleep 3; adb wait-for-device
timeout 120 "$ADB" install -r -g "$APK" || exit 1
sh am start -W -n $PKG/.HubActivity >/dev/null 2>&1; sleep 3
sh pm grant $PKG android.permission.WRITE_SECURE_SETTINGS
sh settings put secure enabled_accessibility_services $PKG/$PKG.helper.SystemHelperService
sh settings put secure accessibility_enabled 1
sleep 8
# panel butang volume: separuh Assistant (permintaan biasanya datang dari servis sistem ROM, tiada di emulator)
volum() {   # akhiran sisi
  local g n f x y a b
  sh settings put global cusrom_vol_side $2
  for g in 1 2 3 4 5 6; do
    sh settings put global cusrom_vol_style $g; sleep 1
    sh cmd media_session volume --stream 3 --set 6 >/dev/null; sleep 1; adb logcat -c
    n=$(date +%s%N); sh settings put global cusrom_vol_req "3:1:$n"
    sleep 1; gambar vol$g$1
    [ "$(sh settings get global cusrom_vol_ack | tr -d '\r')" = "$n" ] || { echo "GAGAL: volume $g$1 tidak dijawab"; FAIL=1; }
    for _ in 1 2 3; do f=$(adb shell dumpsys window windows | tr -d '\r' | grep -A40 "CusRomVolume" | grep -oE "[^a-zA-Z]frame=\[[-0-9]+,[-0-9]+\]\[[-0-9]+,[-0-9]+\]" | head -1 | grep -oE "[-0-9]+"); [ -n "$f" ] && break
      sh settings put global cusrom_vol_req "3:1:$((++n))"; sleep 0.7; done   # tertutup sementara gambar diambil
    set -- "$1" "$2" $f
    [ $# = 6 ] || { echo "GAGAL: volume $g$1 tiada tetingkap ($f)"; FAIL=1; set -- "$1" "$2"; continue; }
    x=$((($3+$5)/2)); y=$((($4+$6)/2)); set -- "$1" "$2"
    sh settings put global cusrom_vol_req "3:1:$((n+1))"; sleep 0.6   # panel mungkin sudah tertutup sementara gambar diambil
    if [ $g = 6 ]; then sh input swipe $x $y $((x+120)) $y 250; else sh input swipe $x $y $x $((y-120)) 250; fi
    sleep 1; a=$(sh cmd media_session volume --stream 3 --get | grep -oE "volume is [0-9]+" | grep -oE "[0-9]+")
    [ "${a:-0}" -gt 6 ] || { echo "GAGAL: volume $g$1 seretan tidak menaikkan bunyi (${a:-?})"; FAIL=1; }
    sh settings put global cusrom_vol_req "3:1:$((n+2))"; sleep 0.6
    sh input swipe $x $y $x $y 700; sleep 1; gambar vol$g${1}_buka
    adb logcat -d -s CusRomVol | grep -q kembang || { echo "GAGAL: volume $g$1 tidak mengembang"; FAIL=1; }
    sleep 5
    adb logcat -d -s CusRomVol | grep -q tutup || { echo "GAGAL: volume $g$1 tidak tertutup"; FAIL=1; }
    [ $FAIL = 0 ] || adb logcat -d -s CusRomVol | tail -12
    adb logcat -d -s CusRomVol | grep -q tenang || { echo "GAGAL: volume $g$1 animasi tidak berhenti"; FAIL=1; }
  done
  sh settings put global cusrom_vol_style 0
}
# CPU servis yang sentiasa hidup: thread Assistant dan jumlah SystemUI, 20 saat setiap keadaan (cetakan sahaja)
detik() { adb shell "for p in \$(pidof $PKG) \$(pidof com.android.systemui); do for t in /proc/\$p/task/*; do echo \$p \$(cat \$t/stat 2>/dev/null); done; done" | tr -d '\r'; }
cpu() {   # nama, perintah sepanjang 20 saat
  local a b; a=$(detik); eval "$2"; b=$(detik)
  python3 - "$1" "$(adb shell pidof $PKG | tr -d '\r')" "$a" "$b" <<'PY'
import re,sys
def baca(s):
    o={}
    for l in s.splitlines():
        m=re.match(r'(\d+) (\d+) \((.*)\) \S (.*)',l)
        if m: f=m[4].split(); o[m[1],m[2],m[3]]=int(f[10])+int(f[11])
    return o
nama,pid,a,b=sys.argv[1],sys.argv[2],baca(sys.argv[3]),baca(sys.argv[4])
d={k:(v-a.get(k,0))*10 for k,v in b.items()}
kita=sorted(((v,k[2]) for k,v in d.items() if k[0]==pid and v),reverse=True)
print(f"CPU {nama}: Assistant {sum(v for v,_ in kita)} ms, SystemUI {sum(v for k,v in d.items() if k[0]!=pid)} ms |",', '.join(f'{n} {v}' for v,n in kita[:8]))
PY
}
sh input keyevent HOME; sleep 5
cpu rehat 'sleep 20'
cpu tukar_app 'for _ in 1 2 3 4 5; do sh am start -a android.settings.SETTINGS >/dev/null; sleep 1; sh input swipe 540 1700 540 600 200; sleep 1; sh input keyevent HOME; sleep 1.5; done'
cpu laci 'for _ in 1 2 3 4 5; do sh cmd statusbar expand-notifications; sleep 1.5; sh cmd statusbar collapse; sleep 1.5; done'
volum "" 0
sh cmd uimode night yes; sleep 3; volum _gelap 1; sh cmd uimode night no
sh settings put system accelerometer_rotation 0; sh settings put system user_rotation 1; sleep 4
volum _landskap 0
sh settings put system user_rotation 0; sleep 3
sh am start -W -n $PKG/.notif.NotifStyleActivity >/dev/null 2>&1; sleep 2; sh input swipe 540 1800 540 500 300; sleep 2; gambar tetapan
adb logcat -d -s AndroidRuntime:E | grep -A12 FATAL && FAIL=1
exit $FAIL
