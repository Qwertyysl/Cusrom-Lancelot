#!/usr/bin/env bash
# Galeri CusRom dalam emulator (CI sahaja): grid, paparan, editor foto, buang latar, mampatan dan editor video,
# potret dan landskap. Setiap hasil dibuka semula dan diperiksa (saiz, alfa, tempoh), bukan sekadar wujud.
# Guna: app/smoke-gallery.sh <folder apk>
set -uo pipefail
D="$1"; G=my.cusrom.gallery; FAIL=0
source "$(dirname "$0")/emulator.sh"
pip install --quiet --break-system-packages imageio-ffmpeg || true
FF=$(python3 -c "import imageio_ffmpeg as f; print(f.get_ffmpeg_exe())")
gagal() { echo "GAGAL: $*"; FAIL=1; }

adb root >/dev/null; sleep 3; adb wait-for-device
for a in Assistant Gallery Files; do timeout 120 "$ADB" install -r -g "$D/$a.apk" || exit 1; done
sh appops set $G MANAGE_MEDIA allow; sh appops set my.cusrom.files MANAGE_EXTERNAL_STORAGE allow
sh settings put system accelerometer_rotation 0
sh am start -W -n my.cusrom.assistant/.HubActivity >/dev/null 2>&1; sleep 3

# enjin muat turun ROM pada Android sebenar (tindanan HTTP Android berbeza daripada JVM)
uji_muat_turun() {
  local T=/tmp/ujidl JAR BT
  JAR=$(ls -d "$SDK"/platforms/android-* | sort -V | tail -1)/android.jar; BT=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)
  rm -rf /tmp/ujidl; mkdir -p $T/c
  javac -nowarn --release 17 -d $T/c "$1/sysservice/src/com/android/server/cusrom/ChunkDownloader.java" "$1/sysservice/src/com/android/server/cusrom/MuatRust.java" $(find "$1/sysservice/uji" -name '*.java') &&
    "$BT/d8" --min-api 33 --lib "$JAR" --output $T $(find $T/c -name '*.class') &&
    adb push $T/classes.dex /data/local/tmp/ujidl.dex >/dev/null || return 1
  adb push "$2/muat/x86_64/libcusmuat.so" /data/local/tmp/libcusmuat.so >/dev/null || return 1
  sh mkdir -p /data/local/tmp/ujidl
  timeout 150 "$ADB" shell "CLASSPATH=/data/local/tmp/ujidl.dex app_process -Dmb=96 -Dcakap=1 -Denjin=rust -Dcusmuat=/data/local/tmp/libcusmuat.so /system/bin com.android.server.cusrom.UjiMuatTurun /data/local/tmp/ujidl biasa merangkak putus jeda 2>&1" | tee /tmp/ujidl.txt | tail -60
  grep -q "UJI MUAT TURUN: LULUS" /tmp/ujidl.txt || return 1
  # TLS, DNS dan lencongan GitHub melalui bionic: boot.img keluaran terakhir, disemak dengan SHA256SUMS
  local L
  curl -sfL -H "Authorization: Bearer ${GH_TOKEN:-}" "https://api.github.com/repos/$GITHUB_REPOSITORY/releases/latest" > /tmp/rel.json || return 1
  L=$(python3 -c "import json;print(*[(a['browser_download_url'],a['size']) for a in json.load(open('/tmp/rel.json'))['assets'] if a['name']=='boot.img'][0])")
  timeout 150 "$ADB" shell "CLASSPATH=/data/local/tmp/ujidl.dex app_process -Denjin=rust -Dcusmuat=/data/local/tmp/libcusmuat.so /system/bin com.android.server.cusrom.UjiMuatTurun /data/local/tmp/ujidl nyata $L 2>&1" | tee /tmp/nyata.txt
  curl -sfL "$(cut -d' ' -f1 <<<"$L" | sed 's/boot.img$/SHA256SUMS/')" | grep -E ' [*]?boot.img$' | cut -d' ' -f1 > /tmp/sha.txt
  test -s /tmp/sha.txt && grep '^rust nyata' /tmp/nyata.txt | grep -q "$(cat /tmp/sha.txt)"
}
uji_muat_turun "$(dirname "$0")" "$D" || gagal "enjin muat turun ROM"

mkdir -p /tmp/g && cd /tmp/g
timeout 60 curl -sfL -o orang.png https://raw.githubusercontent.com/scikit-image/scikit-image/v0.22.0/skimage/data/astronaut.png || exit 1
python3 - <<'PY'
from PIL import Image, ImageDraw
import colorsys
o = Image.open('orang.png').convert('RGB')
o.resize((3000, 3000), 3).save('orang.jpg', quality=92)
for i in range(18):
    w, h = [(1600, 1200), (1200, 1600), (4000, 3000)][i % 3]
    im = Image.new('RGB', (w, h)); d = ImageDraw.Draw(im)
    for k in range(24):
        c = colorsys.hsv_to_rgb((i / 18 + k / 60) % 1, .55, .35 + k / 40)
        d.rectangle((0, h * k // 24, w, h * (k + 1) // 24), tuple(int(255 * min(1, x)) for x in c))
    d.ellipse((w * .55, h * .15, w * .8, h * .15 + w * .25), (255, 244, 214))
    e = Image.Exif(); e[0x9003] = e[0x132] = f'2026:12:{20 - i // 5:02d} 10:{i:02d}:00'
    im.save(f'pemandangan{i:02d}.jpg', quality=88, exif=e)
PY
"$FF" -v error -y -f lavfi -i testsrc2=size=1920x1080:rate=30:duration=6 -f lavfi -i sine=440:duration=6 -c:v libx264 -preset ultrafast -b:v 12M -g 30 -pix_fmt yuv420p -c:a aac klip.mp4 || exit 1
"$FF" -v error -y -f lavfi -i testsrc2=size=1280x720:rate=60:duration=4 -f lavfi -i sine=440:duration=4 -c:v libx264 -preset ultrafast -b:v 12M -g 60 -pix_fmt yuv420p -c:a aac laju60.mp4 || exit 1
cd - >/dev/null
sh mkdir -p /sdcard/DCIM/Camera /sdcard/Pictures/Percutian
timeout 120 "$ADB" push /tmp/g/pemandangan*.jpg /sdcard/Pictures/Percutian/ | tail -1
timeout 120 "$ADB" push /tmp/g/orang.jpg /tmp/g/klip.mp4 /tmp/g/laju60.mp4 /sdcard/DCIM/Camera/ | tail -1
sh content call --uri content://media --method scan_volume --arg external_primary >/dev/null; sleep 4

# id <images|video> <nama fail>
id() { adb shell content query --uri content://media/external/$1/media --projection _id:_display_name | tr -d '\r' | grep -- "$2" | tail -1 | sed 's/.*_id=\([0-9]*\).*/\1/'; }
# tekan <teks atau huraian tepat> [tunggu]: jalur mendatar ditatal jika butang itu masih di luar skrin
tekan() {
  local i xy
  for i in 1 2 3; do
    adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1
    xy=$(adb exec-out cat /sdcard/u.xml | python3 -c "
import re,sys,html
N=[dict(re.findall(r'([\w-]+)=\"([^\"]*)\"', n)) for n in re.findall(r'<node [^>]*>', sys.stdin.read())]
B=lambda a: list(map(int,re.findall(r'-?\d+',a['bounds'])))
for a in N:
    x=B(a)
    if sys.argv[1] in (html.unescape(a.get('text','')), html.unescape(a.get('content-desc',''))) and x[2]-x[0]>30:
        print('tap',(x[0]+x[2])//2,(x[1]+x[3])//2); break
else:
    h=[B(a) for a in N if a.get('class','').endswith('HorizontalScrollView')]
    if h: x=h[-1]; y=(x[1]+x[3])//2; print('swipe',x[2]-60,y,x[0]+160,y,400)" "$1")
    case "$xy" in tap*) sh input $xy; sleep "${2:-1}"; return 0 ;; swipe*) sh input $xy; sleep 1 ;; *) sleep 1 ;; esac
  done
  gagal "tiada '$1' pada skrin"; gambar "tiada_${1// /_}"; return 1
}
buka() { sh am start -W --activity-clear-task -n "$@" >/dev/null 2>&1; }
# tunggu skrin pemprosesan ("Finding the subject") hilang
siap() { local i; for i in $(seq 12); do sleep 4; adb shell uiautomator dump /sdcard/u.xml 2>&1 | grep -q "dumped" && ! adb exec-out cat /sdcard/u.xml | grep -q "Finding the subject" && return; done; }
# tarik <images|video> <corak nama> <fail tempatan>: tunggu hasil simpanan sehingga siap
tarik() {
  local i p
  for i in $(seq 20); do
    p=$(adb shell content query --uri content://media/external/$1/media --projection _data --where "is_pending=0" | tr -d '\r' | grep -- "$2" | tail -1 | sed 's/.*_data=//')
    [ -n "$p" ] && { adb pull "$p" "$3" >/dev/null && return 0; }
    sleep 3
  done
  gagal "$2 tidak disimpan"; adb logcat -d -s CusRomGal | tail -20
  sh debuggerd -b "$(adb shell pidof $G | tr -d '\r')" 2>/dev/null | grep -A14 "gal-" | cut -c1-160 | head -50; return 1
}

O=$(id images orang.jpg); V=$(id video klip.mp4)
[ -n "$O" ] && [ -n "$V" ] || { gagal "media tidak diimbas"; exit 1; }
FOTO="-d content://media/external/images/media/$O -t image/jpeg"; KLIP="-d content://media/external/video/media/$V -t video/mp4"

echo "== simpan log"
buka my.cusrom.assistant/.about.ContributorsActivity; sleep 3
for i in 1 2 3; do sh input swipe 500 1500 500 400 200; done; sleep 1
tekan "Save CusRom log" 6
adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb exec-out cat /sdcard/u.xml | grep -q "Allow one-time access\|device logs" && tekan "Allow one-time access" 6
adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb exec-out cat /sdcard/u.xml | grep -qi "Save anyway" && tekan "Save anyway" 4
gambar log_disimpan
Z=$(adb shell ls /sdcard/Download/CusRom/ | tr -d '\r' | grep -E '^cusrom-log-[0-9-]+[.]zip$' | tail -1)
[ -n "$Z" ] && adb pull "/sdcard/Download/CusRom/$Z" /tmp/g/log.zip >/dev/null && python3 -c "
import zipfile; z=zipfile.ZipFile('/tmp/g/log.zip'); assert z.testzip() is None; print('log', len(z.namelist()), 'fail'); assert 'info.txt' in z.namelist()" || gagal "log tidak disimpan ke Download/CusRom"
tekan "Open folder" 3; gambar log_folder
adb shell dumpsys activity activities | grep -m1 topResumedActivity | grep -q my.cusrom.files || gagal "folder log tidak dibuka"

for m in no yes; do
  sh cmd uimode night $m; sleep 2
  sh am force-stop $G; buka $G/.MainActivity; sleep 5; gambar grid_$m
done
if adb logcat -d -b crash | grep -q "Process: $G"; then echo RANAP; adb logcat -d -b crash | grep -A12 FATAL | tail -40; exit 1; fi
# leret Foto -> Album -> Foto, dan kotak pil ikut
terpilih() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb exec-out cat /sdcard/u.xml | grep -oE '<node [^>]*content-desc="(Photos|Albums)"[^>]*selected="true"' | grep -oE 'content-desc="[A-Za-z]+"' | cut -d'"' -f2 | head -1; }
read -r W T < <(sh wm size | tail -1 | grep -oE "[0-9]+x[0-9]+" | tr x ' ')
[ "$(terpilih)" = Photos ] || gagal "pil: Photos tidak ditanda"
sh "input motionevent DOWN $((W*8/10)) $((T/2)); for i in 7 6 5 4; do input motionevent MOVE \$(($W * i / 10)) $((T/2)); done"; gambar leret_separuh
sh "input motionevent MOVE $((W*2/10)) $((T/2)); input motionevent UP $((W*2/10)) $((T/2))"; sleep 2
[ "$(terpilih)" = Albums ] || gagal "leret ke Album tidak menukar"; gambar leret_album
sh input swipe $((W*2/10)) $((T/2)) $((W*8/10)) $((T/2)) 250; sleep 2; [ "$(terpilih)" = Photos ] || gagal "leret kembali ke Foto"
sh input swipe $((W/2)) $((T*7/10)) $((W/2)) $((T*3/10)) 300; sleep 1; [ "$(terpilih)" = Photos ] || gagal "tatal menegak menukar halaman"
tekan Albums 2; gambar album; [ "$(terpilih)" = Albums ] || gagal "pil: Albums tidak ditanda"
buka "$G/.ViewerActivity $FOTO"; sleep 4; gambar papar
buka "$G/.ViewerActivity $KLIP"; sleep 4; gambar papar_video

echo "== editor foto"
adb logcat -c
buka "$G/.EditActivity $FOTO"; sleep 5; gambar edit
tekan Filters 2; tekan Dusk 2; gambar edit_penapis
tekan Crop 1; tekan 4:5 1; gambar edit_potong
tekan Draw 1; sh input swipe 400 900 700 1000 300; sleep 1; gambar edit_lukis
tekan Save 1
tarik images _edit /tmp/g/edit.jpg && python3 - <<'PY' || gagal "hasil suntingan salah"
from PIL import Image
a = Image.open('/tmp/g/edit.jpg'); print('edit', a.size); w, h = a.size
o = Image.open('/tmp/g/orang.jpg').crop((300, 0, 2700, 3000)).resize((1, 1), 4).getpixel((0, 0)); e = a.resize((1, 1), 4).getpixel((0, 0)); print(o, e)
assert abs(w / h - .8) < .01 and h == 3000 and o != e
PY
echo "== buang latar"
buka "$G/.CutActivity $FOTO"; siap; gambar potong
tekan Save 1
tarik images _cut /tmp/g/cut.png && python3 - <<'PY' || gagal "hasil potongan salah"
from PIL import Image
a = Image.open('/tmp/g/cut.png'); print('cut', a.size, a.mode); h = a.getchannel('A').histogram(); n = a.size[0] * a.size[1]
print('lutsinar', h[0] / n, 'pejal', h[255] / n); assert max(a.size) > 1500 and h[0] / n > .08 and h[255] / n > .4
PY
echo "== mampat foto"
buka "$G/.ViewerActivity $FOTO"; sleep 3
tekan More 2; gambar lagi; tekan Compress 4; gambar mampat; tekan Small 2
tarik images _small /tmp/g/kecil.jpg && python3 -c "
from PIL import Image; import os
a=Image.open('/tmp/g/kecil.jpg'); n=os.path.getsize('/tmp/g/kecil.jpg'); print('kecil',a.size,n); assert a.size==(1080,1080) and n<400000" || gagal "mampatan salah"
echo "== editor video"
buka "$G/.VideoActivity $KLIP --ez small true"; sleep 8; gambar video
tekan Save 1
tarik video _720p /tmp/g/v720.mp4 && { "$FF" -hide_banner -i /tmp/g/v720.mp4 2>&1 | tee /tmp/g/i | grep -E "Duration|Stream"; ls -l /tmp/g/v720.mp4
  grep -q 1280x720 /tmp/g/i && grep -q Audio /tmp/g/i && grep -qE "00:00:0[56]" /tmp/g/i || gagal "video 720p salah"
  "$FF" -v error -y -ss 3 -i /tmp/g/v720.mp4 -frames:v 1 /tmp/g/f.png && python3 -c "
from PIL import Image,ImageStat; a=Image.open('/tmp/g/f.png').convert('RGB'); s=ImageStat.Stat(a).stddev; print('bingkai',s); assert min(s)>30" || gagal "bingkai video kosong"; }
L60=$(id video laju60.mp4); LAJU="-d content://media/external/video/media/$L60 -t video/mp4"
# <nama> <kodek dijangka>: 60 fps -> 30 fps, bunyi kekal, masa penuh
semak60() {
  "$FF" -hide_banner -i "$1" 2>&1 | tee /tmp/g/i | grep -E "Duration|Stream"; ls -l "$1"
  local n; n=$("$FF" -hide_banner -i "$1" -map 0:v -f null - 2>&1 | tr '\r' '\n' | grep -oE "frame= *[0-9]+" | tail -1 | tr -dc 0-9); echo "bingkai $n"
  grep -q "Video: $2" /tmp/g/i && grep -q Audio /tmp/g/i && grep -qE "00:00:0[34]" /tmp/g/i && [ "${n:-0}" -ge 110 ] && [ "$n" -le 125 ] || gagal "mampatan 60 fps ($2) salah"
}
echo "== mampat 60 fps, H.264"
buka "$G/.VideoActivity $LAJU --ez small true"; sleep 8; gambar video60; tekan Save 1
tarik video laju60_720p /tmp/g/l264.mp4 && semak60 /tmp/g/l264.mp4 h264
echo "== mampat 60 fps, HEVC"      # pengekod perisian: hanya membuktikan laluan HEVC, bukan kelajuan cip
sh content delete --uri content://media/external/video/media --where "\"_display_name like 'laju60_720p%'\"" >/dev/null 2>&1
sh am force-stop $G; sh setprop log.tag.GalUjiHevc VERBOSE
buka "$G/.VideoActivity $LAJU --ez small true"; sleep 8; gambar video60_hevc
sh settings put system user_rotation 1; sleep 4; gambar video60_landskap; sh settings put system user_rotation 0; sleep 4; tekan Save 1
tarik video laju60_720p /tmp/g/l265.mp4 && semak60 /tmp/g/l265.mp4 hevc
sh am force-stop $G; sh setprop log.tag.GalUjiHevc INFO
buka "$G/.VideoActivity $KLIP"; sleep 6; tekan Mute 1; tekan Save 1
tarik video klip_edit /tmp/g/senyap.mp4 && { "$FF" -hide_banner -i /tmp/g/senyap.mp4 2>&1 | tee /tmp/g/i | grep -E "Duration|Stream"
  grep -q 1920x1080 /tmp/g/i && ! grep -q Audio /tmp/g/i || gagal "salinan senyap salah"; }
echo "== landskap"
sh settings put system user_rotation 1; sleep 3
buka $G/.MainActivity; sleep 4; gambar grid_landskap
buka "$G/.ViewerActivity $FOTO"; sleep 3; gambar papar_landskap
buka "$G/.EditActivity $FOTO"; sleep 5; tekan Adjust 1; gambar edit_landskap
buka "$G/.CutActivity $FOTO"; siap; gambar potong_landskap
buka "$G/.VideoActivity $KLIP"; sleep 6; gambar video_landskap
sh settings put system user_rotation 0; sleep 2
adb logcat -d -s CusRomGal | tail -20
if adb logcat -d -b crash | grep -q "Process: my.cusrom"; then echo RANAP; adb logcat -d -b crash | tail -40; FAIL=1; fi
kill $EMU 2>/dev/null
exit $FAIL
