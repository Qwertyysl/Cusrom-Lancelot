#!/usr/bin/env bash
# Pengurus fail CusRom dalam emulator (CI sahaja): salin, pindah ke kad SD maya, batal, zip, buang dan pulih melalui UI.
# Setiap hasil dibandingkan dengan sha256 asal. Guna: app/smoke-files.sh <folder apk>
set -uo pipefail
D="$1"; P=my.cusrom.files; FAIL=0; A=/storage/emulated/0
source "$(dirname "$0")/emulator.sh"
gagal() { echo "GAGAL: $*"; FAIL=1; }
adb root >/dev/null; sleep 3; adb wait-for-device
timeout 120 "$ADB" install -r -g "$D/Files.apk" || exit 1
sh appops set --uid $P MANAGE_EXTERNAL_STORAGE allow; sh appops get $P MANAGE_EXTERNAL_STORAGE
sh settings put system accelerometer_rotation 0
# kad SD maya: storan kedua yang sebenar, jadi rename antara storan gagal dengan EXDEV seperti pada telefon
sh sm set-virtual-disk true; sleep 4
V=$(sh sm list-disks | tr -d '\r' | head -1); sh sm partition "$V" public; sleep 8
SD=$(sh ls /storage | tr -d '\r' | grep -E '^[0-9A-F]{4}-[0-9A-F]{4}$' | head -1)
echo "kad SD: ${SD:-tiada}"; sh df $A /storage/$SD

sh "mkdir -p '$A/Ujian/Foto Kerja/sub ü' $A/Ujian/tuju $A/Ujian/kosong; cd '$A/Ujian/Foto Kerja'; for i in \$(seq 300); do head -c \$((i*300)) /dev/urandom > sub\ ü/f\$i.txt; done; head -c 90000000 /dev/urandom > besar.bin; head -c 40000 /dev/urandom > 'nota kerja.pdf'"
sh "head -c 250000000 /dev/urandom > $A/Ujian/filem.bin"
python3 - <<'PY'
from PIL import Image
for i in range(4): Image.linear_gradient('L').resize((1200, 900)).convert('RGB').point(lambda v, i=i: (v * (i + 2)) % 256).save(f'/tmp/gambar{i}.jpg')
PY
for i in 0 1 2 3; do adb push /tmp/gambar$i.jpg $A/Ujian/gambar$i.jpg >/dev/null; done
adb push "$D/Files.apk" $A/Download/app.apk >/dev/null
sh content call --method scan_volume --uri content://media --arg external_primary >/dev/null; sleep 3
jum() { sh "cd '$1' 2>/dev/null && find . -type f | sort | tr '\n' '\0' | xargs -0 sha256sum | sha256sum" | cut -c1-64; }
wujud() { sh "[ -e '$1' ] && echo ya" | grep -q ya; }

# tekan <teks atau huraian tepat> [tunggu] [ke berapa] [lama ms]
tekan() {
  local xy i
  for i in 1 2 3; do
    sh uiautomator dump /sdcard/u.xml >/dev/null 2>&1
    xy=$(adb exec-out cat /sdcard/u.xml | python3 -c "
import sys,re,html
n=[]
for m in re.finditer(r'<node [^>]*>',sys.stdin.read()):
    t=html.unescape(m[0]); g=lambda k:(re.search(k+r'=\"([^\"]*)\"',t) or [0,''])[1]
    if sys.argv[1] in (g('text'),g('content-desc')):
        b=list(map(int,re.findall(r'\d+',g('bounds')))); n.append(((b[0]+b[2])//2,(b[1]+b[3])//2))
if n: print(*n[int(sys.argv[2])])" "$1" "${3:-0}")
    [ -n "$xy" ] && { set -- "$1" "${2:-1}" "${3:-0}" "${4:-60}"; sh input swipe $xy $xy $4; sleep $2; return 0; }
    sleep 1.5
  done
  gagal "tiada '$1' di skrin"; gambar tiada; return 1
}
folder() { sh am start -W -n $P/.MainActivity --es folder "'$1'" >/dev/null; sleep 2; }
tunggu() { local i; for i in $(seq "${2:-60}"); do adb logcat -d -s CusRomFail | grep "tamat op=$1" && return 0; sleep 1; done; gagal "op $1 tidak tamat"; return 1; }
B=$(jum "$A/Ujian/Foto Kerja")

sh am start -W -n $P/.MainActivity >/dev/null; sleep 6; gambar utama
sh cmd uimode night yes; sleep 3; gambar utama_gelap; sh cmd uimode night no; sleep 3
sh settings put system user_rotation 1; sleep 4; gambar utama_landskap; sh settings put system user_rotation 0; sleep 3
sh uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb exec-out cat /sdcard/u.xml | grep -q 'text="Allow"' && { echo "GAGAL: kebenaran storan tidak diberi"; exit 1; }
tekan Images 3 1; gambar kategori; sh input keyevent 4; sleep 1
folder $A/Ujian; sleep 2; gambar senarai
sh settings put system user_rotation 1; sleep 4; gambar senarai_landskap; sh settings put system user_rotation 0; sleep 3

echo "== masa buka dengan 6000 fail tambahan"
sh "mkdir -p $A/Pictures/Banyak; cd $A/Pictures/Banyak; for i in \$(seq 6000); do echo \$i > g\$i.jpg; done"
sh content call --method scan_volume --uri content://media --arg external_primary >/dev/null; sleep 5
buka_masa() {   # nama: masa sebenar dari log app
  sh am force-stop $P; adb logcat -c; sh am start -W -n $P/.MainActivity | grep TotalTime; sleep 7
  adb logcat -d -s CusRomFail | grep "rumah" | sed "s/^.*CusRomFail: /  $1: /"
}
buka_masa pertama; buka_masa kedua; buka_masa ketiga
adb logcat -d -s CusRomFail | grep -q "rumah jumlah" || gagal "jumlah kategori tidak selesai"
# laman utama mesti lengkap dari bukaan lepas, sebelum imbasan baharu siap
sh "cat /data/data/$P/shared_prefs/fail.xml" | grep -q rumah || gagal "laman utama tidak disimpan"
sh "ls /data/data/$P/cache/kecil | wc -l"
gambar utama_banyak
sh "rm -rf $A/Pictures/Banyak"; sh content call --method scan_volume --uri content://media --arg external_primary >/dev/null; sleep 3
folder $A/Ujian; sleep 1

echo "== salin dalam storan"
adb logcat -c; tekan "Foto Kerja" 1 0 800; gambar dipilih; tekan Copy 1; tekan tuju 2; gambar tujuan; tekan "Copy here" 0; tunggu 0
[ "$(jum "$A/Ujian/tuju/Foto Kerja")" = "$B" ] || gagal "salinan tidak sama"
echo "== salin sekali lagi, simpan kedua-duanya"
adb logcat -c; folder $A/Ujian; tekan "Foto Kerja" 1 0 800; tekan Copy 1; tekan tuju 2; tekan "Copy here" 1; gambar bertembung; tekan "Keep both" 0; tunggu 0
[ "$(jum "$A/Ujian/tuju/Foto Kerja (1)")" = "$B" ] || gagal "salinan kedua tidak sama"

if [ -n "$SD" ]; then
  echo "== batal pindah ke kad SD"
  H=$(sh sha256sum $A/Ujian/filem.bin | cut -c1-64)
  adb logcat -c; folder $A/Ujian; tekan filem.bin 1 0 800; tekan Move 1; folder /storage/$SD; sh "input tap 1 1"
  sh settings put system user_rotation 1; sleep 3; tekan "Move here" 0; sleep 0.4
  read -r H2 W2 < <(sh wm size | tail -1 | grep -oE "[0-9]+x[0-9]+" | tr x ' ')
  sh input tap $((W2 * 714 / 1000)) $((H2 * 727 / 1000)); sleep 1; gambar pindah_landskap; sh settings put system user_rotation 0; sleep 2; gambar pindah
  adb logcat -d -s CusRomFail | grep -q "tamat op=1" || tekan Cancel 0
  tunggu 1
  if adb logcat -d -s CusRomFail | grep -q "tamat op=1 tahap=4"; then
    [ "$(sh sha256sum $A/Ujian/filem.bin | cut -c1-64)" = "$H" ] || gagal "asal berubah selepas batal"
    sh ls -A /storage/$SD | grep -E "filem|cusfail" && gagal "sisa selepas batal"
  else echo "siap sebelum sempat dibatalkan"; fi
  echo "== pindah folder ke kad SD"
  adb logcat -c; folder "$A/Ujian/tuju"; tekan "Foto Kerja" 1 0 800; tekan Move 1; folder /storage/$SD; tekan "Move here" 0; tunggu 1 120
  echo "pindah 302 fail (90 MB lebih) ke kad SD:"; adb logcat -d -v epoch -s CusRomFail | grep -E "mula 1|tamat op=1"
  [ "$(jum "/storage/$SD/Foto Kerja")" = "$B" ] || gagal "pindahan tidak sama"
  wujud "$A/Ujian/tuju/Foto Kerja" && gagal "asal masih ada selepas pindah"
  sleep 2; gambar kadsd
else gagal "kad SD maya tiada"; fi

echo "== jeda dan batal salinan 2 GB"
sh "cd $A/Ujian; head -c 250000000 /dev/urandom > filem.bin; for i in 1 2 3 4 5 6 7 8; do cat filem.bin; done > besar2.bin"
adb logcat -c; folder $A/Ujian; tekan besar2.bin 1 0 800; tekan Copy 1; tekan tuju 2; 
# uiautomator menunggu skrin diam, jadi ia hanya nampak kad kemajuan selepas salinan tamat: jeda disentuh ikut kedudukan
sh settings put system user_rotation 1
for i in $(seq 20); do sh dumpsys window displays | grep -q "mCurrentRotation=ROTATION_90" && break; sleep 0.5; done   # runner sibuk: putaran boleh lambat
sleep 1; tekan "Copy here" 0
read -r H W < <(sh wm size | tail -1 | grep -oE "[0-9]+x[0-9]+" | tr x ' ')
for i in 1 2 3; do sh dumpsys notification --noredact | grep -q "pkg=my.cusrom.files" && break; sleep 0.3; done
sh input tap $((W * 714 / 1000)) $((H * 727 / 1000)); sleep 1; gambar jeda_landskap
sh settings put system user_rotation 0; sleep 3; gambar jeda
adb logcat -d -s CusRomFail | grep "tamat op=0" && gagal "salinan tamat walaupun dijeda"
tekan Cancel 0; tunggu 0
adb logcat -d -s CusRomFail | grep -q "tamat op=0 tahap=4" || gagal "salinan tidak dibatalkan"
sh ls -A $A/Ujian/tuju | grep -E "besar2|cusfail" && gagal "sisa salinan selepas batal"
sh rm $A/Ujian/besar2.bin; sleep 2

echo "== zip dan ekstrak"
adb logcat -c; folder $A/Ujian; tekan "Foto Kerja" 1 0 800; tekan More 2; gambar menu; tekan "Compress to zip" 0; tunggu 3
sh "mv '$A/Ujian/Foto Kerja.zip' '$A/Ujian/tuju/arkib.zip'"; adb logcat -c; folder $A/Ujian/tuju; tekan arkib.zip 1; tekan "Extract here" 0; tunggu 4
[ "$(jum "$A/Ujian/tuju/arkib/Foto Kerja")" = "$B" ] || gagal "zip pergi balik tidak sama"

echo "== buang, pulih"
folder $A/Ujian; tekan "Foto Kerja" 1 0 800; tekan Delete 1; tekan Delete 3 -1; wujud "$A/Ujian/Foto Kerja" && gagal "tidak dibuang"
tekan More 1; tekan "Recently deleted" 2; gambar tong; tekan "Foto Kerja" 1; tekan Restore 3
[ "$(jum "$A/Ujian/Foto Kerja")" = "$B" ] || gagal "tidak dipulihkan dengan betul"
echo "== nama baharu dan cari"
folder $A/Ujian; tekan kosong 1 0 800; tekan Rename 2; gambar nama; sh input text Baharu; sleep 1; tekan OK 2; wujud $A/Ujian/Baharu || gagal "nama tidak bertukar"
folder $A; tekan Search 2; sh input text nota; sleep 4; gambar cari; adb logcat -d -s CusRomFail | grep "carian tamat" | tail -1 | grep -qv "tamat 0" || gagal "carian kosong"

echo "== pengurus fail lalai"     # sama seperti CusRomGestureService.failLalai dalam ROM
D_UI=$(sh pm list packages | tr -d '\r' | grep -oE "com\.(google\.)?android\.documentsui$" | head -1)
for k in LauncherActivity ViewDownloadsActivity; do sh pm disable $D_UI/com.android.documentsui.$k; done; sleep 2
siapa() { sh cmd package query-activities --brief "$@" | tr -d '\r' | grep /; }
siapa -a android.intent.action.MAIN -c android.intent.category.APP_FILES; siapa -a android.intent.action.MAIN -c android.intent.category.APP_FILES | grep -q documentsui && gagal "ikon DocumentsUI masih ada"
sh am start -W -a android.intent.action.VIEW_DOWNLOADS >/dev/null; sleep 2; gambar muat_turun
sh dumpsys activity activities | grep -m1 topResumedActivity | grep -q my.cusrom.files || gagal "Muat turun tidak dibuka dalam Fail"
siapa -a android.intent.action.OPEN_DOCUMENT -c android.intent.category.OPENABLE -t "'*/*'" | grep -q documentsui || gagal "pemilih fail untuk app lain hilang"

echo "== kelajuan (MB/s, storan sama)"
# cakera mesti senyap dan cache kosong sebelum setiap satu, jika tidak yang kedua menanggung tulisan yang pertama
senyap() { sh "sync; echo 3 > /proc/sys/vm/drop_caches"; sleep 3; }
UA=$(sh stat -c %u /data/data/$P | tr -d '\r')
# root dan pengguna app: Android melayan storan app melalui FUSE, jadi hanya cp sebagai pengguna app setanding dengan enjin kita
senyap; sh "cd $A/Ujian; time cp filem.bin tuju/cp1.bin" 2>&1 | grep real
senyap; sh "su $UA,$UA,9997,3003 sh -c 'cd $A/Ujian && time cp filem.bin tuju/cp2.bin'" 2>&1 | tail -4; senyap
"$ADB" push "$D/ukur-fail" /data/local/tmp/ukur-fail >/dev/null; sh chmod 755 /data/local/tmp/ukur-fail
sh "su $UA,$UA,9997,3003 /data/local/tmp/ukur-fail $A/Ujian/tuju $A/Ujian/filem.bin" 2>&1; senyap
# ruang nama lekapan app sendiri: jalan yang sama tepat dengan enjin dalam app
sh "rm -f $A/Ujian/tuju/filem*.bin $A/Ujian/tuju/cp*.bin"; echo "ruang nama app:"
sh "nsenter -t $(sh pidof $P | tr -d '\r') -m -- su $UA,$UA,9997,3003 /data/local/tmp/ukur-fail $A/Ujian/tuju $A/Ujian/filem.bin" 2>&1 | tail -6
salin_app() {   # <nama> [arahan selepas mula]
  sh "rm -f $A/Ujian/tuju/filem*.bin"; senyap; adb logcat -c; folder $A/Ujian; tekan filem.bin 1 0 800; tekan Copy 1; tekan tuju 2; tekan "Copy here" 0
  [ -z "${2:-}" ] || sh "$2"; tunggu 0 >/dev/null
  echo "$1: $(adb logcat -d -v epoch -s CusRomFail | grep -E "mula 0|tamat op=0" | awk '{print $1}' | xargs | awk '{printf "%.2f s", $2-$1}')"
}
salin_app "app di skrin"; salin_app "app di skrin"
adb logcat -d -s AndroidRuntime:E | grep -A12 FATAL && FAIL=1
exit $FAIL
