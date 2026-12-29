#!/usr/bin/env bash
# Kertas dinding & gaya dalam emulator (CI sahaja): pilih gaya, sunting, pasang, kemudian jam CusRom dalam SystemUI
# emulator yang ditampal oleh repack/gantikelas.py, sama seperti dalam ROM. Guna: app/smoke-kunci.sh <folder apk>
set -uo pipefail
D="$1"; P=my.cusrom.assistant; FAIL=0
H="$(cd "$(dirname "$0")" && pwd)"
# SystemUI Android 16 tiada ClockViewIds, jadi lapisan jam hanya boleh diuji pada Android 17 seperti ROM
ARG17=("$@"); source "$H/imej17.sh"
source "$H/emulator.sh"
gagal() { echo "GAGAL: $*"; FAIL=1; }
hidup() {   # but semula dan tunggu
  "$ADB" reboot; sleep 10; "$ADB" wait-for-device
  local i; for i in $(seq 60); do [ "$(timeout 8 "$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 3; done
  "$ADB" root >/dev/null; sleep 4; "$ADB" wait-for-device; sleep 8; sh svc power stayon true; sh input keyevent KEYCODE_WAKEUP; sh wm dismiss-keyguard
}
"$ADB" root >/dev/null; sleep 4; "$ADB" wait-for-device
timeout 90 "$ADB" remount; hidup; timeout 90 "$ADB" remount || exit 1
U=$(sh pm path com.android.systemui | tr -d '\r' | sed 's/package://' | head -1); echo "SystemUI: $U"
"$ADB" pull "$U" /tmp/ui.apk >/dev/null
python3 "$H/../repack/gantikelas.py" sysui /tmp/ui.apk "$D/cusrom-sysui.dex" /tmp/ui2.apk; LAPIS=$?
[ $LAPIS = 0 ] || { kelas_ada /tmp/ui.apk "ScrimView|ClockViewIds"; imej_lain; }
[ $LAPIS = 0 ] || gagal "SystemUI emulator tidak sepadan, lapisan jam tidak diuji (editor sahaja)"
uji_grafik
[ $LAPIS = 0 ] && timeout 90 "$ADB" push /tmp/ui2.apk "$U" >/dev/null && sh "rm -rf $(dirname "$U")/oat; chmod 644 $U; restorecon $U"
timeout 120 "$ADB" install -r -g "$D/Assistant.apk" || exit 1
for o in CusRomWallSettings CusRomWallLauncher; do timeout 60 "$ADB" push "$D/overlay/$o" /product/overlay/ >/dev/null || gagal "overlay $o"; done
sh "chmod 755 /product/overlay/CusRomWall*; chmod 644 /product/overlay/CusRomWall*/*.apk; restorecon -R /product/overlay"
hidup
sh pm grant $P android.permission.WRITE_SECURE_SETTINGS; sh pm grant $P android.permission.READ_CALENDAR
# skrin kunci boleh berputar, untuk ujian landskap (dibaca semasa SystemUI bermula)
sh setprop lockscreen.rot_override true; sh 'kill $(pidof com.android.systemui)'; sleep 12
pidof_ui() { sh pidof com.android.systemui | tr -d '\r'; }
[ -n "$(pidof_ui)" ] || gagal "SystemUI yang ditampal tidak hidup"
[ $LAPIS != 0 ] || [ "$(sh settings get global cusrom_lock_capable | tr -d '\r')" = 1 ] || { gagal "lapisan jam tidak dipasang dalam SystemUI"; adb logcat -d | grep -E "CusRomKunci|AndroidRuntime" | tail -30; }
python3 - <<'PY'
from PIL import Image, ImageDraw
w, h = 1080, 2340
im = Image.linear_gradient('L').resize((w, h)); im = Image.merge('RGB', [im.point(lambda v, k=k: int(v * k[0] + k[1])) for k in ((.55, 60), (.3, 90), (-.2, 150))])
d = ImageDraw.Draw(im)
d.ellipse((390, 900, 690, 1240), fill=(236, 190, 160)); d.pieslice((370, 850, 710, 1180), 180, 360, fill=(40, 28, 26))
d.rectangle((490, 1200, 590, 1330), fill=(222, 174, 146)); d.rounded_rectangle((250, 1300, 830, 2400), 150, fill=(196, 60, 52))
im.save('/tmp/orang.jpg', quality=92)
PY
adb push /tmp/orang.jpg /sdcard/Pictures/orang.jpg >/dev/null
sh content call --method scan_volume --uri content://media --arg external_primary >/dev/null; sleep 3
# Android 17 tidak membenarkan root adb memberi kebenaran URI media, jadi gambar diletak dalam folder app sendiri
F=/data/data/$P/files/orang.jpg; UG=$(sh stat -c %u /data/data/$P | tr -d "\r")
sh "mkdir -p /data/data/$P/files; cp /sdcard/Pictures/orang.jpg $F; chown -R $UG:$UG /data/data/$P/files; restorecon -R /data/data/$P/files"
sh settings put system accelerometer_rotation 0; sh settings put system screen_off_timeout 600000
tekan() {   # <teks tepat> [tunggu] [ke berapa]
  local xy i
  for i in 1 2 3; do
    U_LOG=$(sh uiautomator dump /data/local/tmp/u.xml 2>&1)
    xy=$(adb exec-out cat /data/local/tmp/u.xml | python3 -c "
import sys,re,html
n=[]
for m in re.finditer(r'<node [^>]*>',sys.stdin.read()):
    t=html.unescape(m[0]); g=lambda k:(re.search(k+r'=\"([^\"]*)\"',t) or [0,''])[1]
    if sys.argv[1] in (g('text'),g('content-desc')):
        b=list(map(int,re.findall(r'\d+',g('bounds')))); n.append(((b[0]+b[2])//2,(b[1]+b[3])//2))
if n: print(*n[int(sys.argv[2])])" "$1" "${3:-0}")
    [ -n "$xy" ] && { sh input tap $xy; sleep "${2:-1}"; return 0; }
    sleep 1.5
  done
  gagal "tiada '$1' di skrin"; [ -n "${SUDAH:-}" ] || { SUDAH=1; echo "uiautomator: $U_LOG" | cut -c1-300; adb exec-out cat /data/local/tmp/u.xml | grep -oE '(text|content-desc)="[^"]+"' | sort -u | head -30; sh dumpsys window | grep -E 'mCurrentFocus|KeyguardShowing' | head -4; }; gambar tiada; return 1
}
buka() { sh am force-stop $P; adb logcat -c; sh am start -W -n $P/.lock.GayaActivity -d "file://$F" >/dev/null
  local i; for i in $(seq 40); do adb logcat -d -s CusRomKunci | grep -q "sedia, objek" && break; BENANG=$(adb shell "cat /proc/\$(pidof $P)/task/*/comm 2>/dev/null" | grep -c rust-par); [ "$BENANG" -gt "${BANYAK:-0}" ] && BANYAK=$BENANG; sleep 0.3; done; sleep 2; }
buka; adb logcat -d -s CusRomKunci | head -8
echo "pembantu Rust: ${BANYAK:-0} pada $(adb shell nproc | tr -d '\r') teras"; [ "${BANYAK:-0}" -ge 1 ] || gagal "enjin Rust berjalan dalam satu thread sahaja"
adb logcat -d -s CusRomKunci | grep -q "sedia, objek true" || gagal "objek tidak dikesan"
gambar pilih
# gambar yang sama: tidak dikesan semula apabila dibuka semula, dan tidak langsung apabila tema membina semula skrin
buka; adb logcat -d -s CusRomKunci | grep -q "daripada simpanan" || gagal "gambar yang sama dikesan semula"
adb logcat -c
sh cmd uimode night yes; sleep 3; gambar pilih_gelap; sh cmd uimode night no; sleep 3
[ "$(adb logcat -d -s CusRomKunci | grep -c "sambung tanpa mengesan semula")" -ge 2 ] || gagal "tema bertukar: keadaan editor tidak disambung"
adb logcat -d -s CusRomKunci | grep -q " subjek " && gagal "tema bertukar: objek dikesan semula"
sh settings put system user_rotation 1; sleep 4; gambar pilih_landskap; sh settings put system user_rotation 0; sleep 3
for g in Big Magazine Tall; do tekan "$g" 2; gambar "gaya_$g"; done
tekan Widgets 2; gambar widget
tekan RAM 1; tekan "Battery temperature" 1; gambar widget_bulat   # buang satu, tambah satu
timeout 60 "$ADB" install -r "$D/uji-wijet.apk" >/dev/null || gagal "app ujian widget"
tekan "At the bottom" 1; tekan "Add widget" 4; gambar pemilih; adb logcat -d -s CusRomKunci | grep "pemilih widget" | tail -1 | grep . || gagal "pemilih widget kosong"
sh settings put system user_rotation 1; sleep 3; gambar pemilih_landskap; sh settings put system user_rotation 0; sleep 3
tekan "Search apps" 1; sh input text wijet; sleep 1; sh input keyevent 111; sleep 1; gambar pemilih_cari
tekan "Uji Biasa" 2; gambar pemilih_ditambah
# widget yang mesti ditetapkan: batal tidak meninggalkan apa-apa, siap memasukkannya
tekan "Uji Tetap" 3; gambar tetap_buka; sh input keyevent 4; sleep 2
adb logcat -d -s CusRomKunci | grep -q "tetapan widget false" || gagal "batal menetapkan widget"
tekan "Uji Tetap" 3; tekan "Simpan true" 2; gambar tetap_siap
adb logcat -d -s CusRomKunci | grep -q "tetapan widget true" || { gagal "widget yang perlu ditetapkan"; adb logcat -d | grep -E "CusRomKunci|AppWidget" | tail -20; }
sh input keyevent 4; sleep 2
gambar widget_app
adb logcat -c; seret_bulat() { sh "input motionevent DOWN $1 $2; for i in 1 2 3 4 5 6 7 8; do input motionevent MOVE \$(($1 + ($3 - $1) * i / 8)) $2; done; input motionevent UP $3 $2"; }
for y in 700 760 640 820 580 880 520; do seret_bulat 430 $y 650 $y; sleep 0.5; adb logcat -d -s CusRomKunci | grep -q susunan && break; done
gambar widget_seret; adb logcat -d -s CusRomKunci | grep susunan | tail -1 || gagal "widget tidak boleh diseret"
tekan "Close panel" 1; gambar widget_tutup; tekan Done 2
sh settings put system user_rotation 1; sleep 4; tekan Widgets 2; gambar widget_landskap; sh settings put system user_rotation 0; sleep 3; tekan "Close panel" 1; tekan Cancel 2
tekan Big 2; tekan Clock 2; gambar sunting_jam
sh settings put system user_rotation 1; sleep 4; gambar sunting_landskap; sh settings put system user_rotation 0; sleep 3
tekan "Close panel" 1; gambar sunting
sh input swipe 540 500 700 640 500; sleep 1; gambar tarik_jam
tekan Colour 2; gambar warna; tekan "Close panel" 1; tekan Depth 2; gambar depth; tekan "Close panel" 1; tekan Photo 2; tekan "Warm" 1; gambar foto
tekan "Close panel" 1; tekan Done 2; gambar siap
tekan Apply 2; gambar tanya; tekan "Lock and home screen" 6
adb logcat -d -s CusRomKunci | grep -q "pasang true" || gagal "tidak dipasang"
if [ $LAPIS != 0 ]; then adb logcat -d -s AndroidRuntime:E | grep -A12 FATAL; exit 1; fi
sleep 4; adb logcat -d -s CusRomKunci | grep "jam dipasang"
adb logcat -d -s CusRomKunci | grep -q "jam dipasang, objek true" || gagal "SystemUI tidak menerima jam atau objek"
B=$(pidof_ui)
sh svc power stayon false; sh locksettings set-disabled false   # imej emulator mematikan skrin kunci secara lalai
sh settings put secure lock_screen_lock_after_timeout 0
kunci() {
  sh input keyevent KEYCODE_SLEEP; sleep 6; sh input keyevent KEYCODE_WAKEUP; sleep 3
  sh dumpsys window | grep -qE "(mKeyguardShowing|KeyguardShowing|showing)=true" || { gagal "skrin tidak terkunci"; sh dumpsys window policy | grep -iE "keyguard|showing" | head -8; }
}
# data widget yang tetap: bateri, penggera, acara
sh cmd battery unplug; sh dumpsys battery set level 63
sh am start -W -a android.intent.action.SET_ALARM --ei android.intent.extra.alarm.HOUR 6 --ei android.intent.extra.alarm.MINUTES 45 --ez android.intent.extra.alarm.SKIP_UI true >/dev/null; sleep 2; sh input keyevent 3
KINI=$(($(sh date +%s | tr -d '\r') * 1000))
sh content insert --uri "content://com.android.calendar/calendars?caller_is_syncadapter=true\&account_name=uji\&account_type=LOCAL" --bind account_name:s:uji --bind account_type:s:LOCAL --bind name:s:uji --bind calendar_displayName:s:uji --bind calendar_access_level:i:700 --bind ownerAccount:s:uji --bind visible:i:1 --bind sync_events:i:1
UIUID=$(sh stat -c %u /proc/$(pidof_ui) | tr -d "\r"); CAL=$(sh content query --uri content://com.android.calendar/calendars --projection _id | grep -oE "_id=[0-9]+" | tail -1 | cut -d= -f2)
sh "content insert --uri content://com.android.calendar/events --bind calendar_id:i:$CAL --bind title:s:Mesyuarat --bind dtstart:l:$((KINI + 3600000)) --bind dtend:l:$((KINI + 7200000)) --bind eventTimezone:s:UTC"
kunci; sleep 2; gambar kunci; adb logcat -d -s CusRomKunci | grep -E "app (dipasang|gagal|tidak)" | tail -3; adb logcat -d -s CusRomKunci | grep -q "app dipasang" || gagal "widget app lain tidak dipasang"; adb logcat -d -s CusRomKunci | grep "widget [0-9]" | tail -2
# uid SystemUI tidak dibenarkan memakai perintah `content`; uid sistem melalui semakan penyedia yang sama
ACARA=$(sh su 1000 content call --uri content://$P.kunci --method wijet | tr -d '\r' | cut -c1-400); echo "$ACARA"
grep -q Mesyuarat <<<"$ACARA" || gagal "acara kalendar tidak sampai kepada widget"
adb logcat -d -s CusRomKunci | grep -q "widget [0-9]" || gagal "widget tiada di skrin kunci"
adb logcat -d -s CusRomKunci:W | grep -E "widget|kalendar" | grep -v beginning && gagal "ralat widget"
sh cmd uimode night yes; sleep 3; kunci; gambar kunci_gelap; sh cmd uimode night no; sleep 2
sh pm grant com.android.shell android.permission.POST_NOTIFICATIONS
hantar() { sh "su 2000 cmd notification post -S bigtext -t $1 $1 'Pemberitahuan di skrin kunci'" 2>&1 | tail -1; }   # root tidak dibenarkan menghantar
hantar Ujian; sleep 2; sh cmd notification list | grep -q com.android.shell || gagal "notifikasi ujian tidak dihantar"; sleep 1; kunci; gambar kunci_notif
# ikon di bawah, kad naik bila diseret, jam tidak berubah
uji_naik() {   # <nama>
  local x y b
  read -r x y < <(adb logcat -d -s CusRomKunci | grep -oE "ikon [1-9][0-9]* di [0-9]+ [0-9]+" | tail -1 | awk '{print $4, $5}')
  [ -n "${y:-}" ] || { gagal "$1: tiada ikon notifikasi"; adb logcat -d -s CusRomKunci | tail -8 | cut -c1-200; return; }
  adb logcat -c; b=$(sh cmd notification list | grep -c .)
  sh "input motionevent DOWN $x $y; for i in 1 2 3 4 5 6; do input motionevent MOVE $x \$(($y - i * 40)); done"; gambar "$1_seret"
  sh "for i in 7 8 9 10; do input motionevent MOVE $x \$(($y - i * 45)); done; input motionevent UP $x $((y - 450))"; sleep 2; gambar "$1_naik"
  adb logcat -d -s CusRomKunci | grep -q "kad naik" || { gagal "$1: kad tidak naik"; adb logcat -d -s CusRomKunci | tail; return; }
  sh dumpsys window | grep -qE "(mKeyguardShowing|KeyguardShowing|showing)=true" || gagal "$1: seretan ikon membuka kunci"
  sh "input motionevent DOWN $x $((y - 60)); for i in 1 2 3 4 5 6 7 8; do input motionevent MOVE $x \$(($y - 60 + i * 28)); done; input motionevent UP $x $((y + 164))"; sleep 1.5; gambar "$1_turun"
  adb logcat -d -s CusRomKunci | grep -q "kad turun" || gagal "$1: kad tidak turun"
  sh input tap $x $y; sleep 2      # ketik ikon juga membuka kad
  # kad sebenar menerima sentuhan di tempat baharunya: leret ke sisi membuangnya
  buang_kad() { sh input swipe $((x - 400)) $((y - 20)) $((x + 400)) $((y - 20)) $1; sleep 2; }
  buang_kad 250; gambar "$1_buang"
  # seretan ujian sebelumnya boleh dianggap sentuhan tak sengaja oleh Android selama 10 saat
  for ms in 450 700; do [ "$(sh cmd notification list | grep -c .)" -lt "$b" ] && break; echo "$1: cuba leret sekali lagi"; sleep 11; kunci; sh input tap $x $y; sleep 2; adb logcat -c; buang_kad $ms; gambar "$1_buang2"; adb logcat -d | grep -iE "falsing|false touch" | tail -5 | cut -c1-240; done
  adb logcat -d -s CusRomKunci | grep "kad dibuang walaupun" | tail -1 | cut -c1-160
  echo "$1: notifikasi $b -> $(sh cmd notification list | grep -c .)"; [ "$(sh cmd notification list | grep -c .)" -lt "$b" ] || { gagal "$1: kad tidak menerima leretan"; sh dumpsys activity service com.android.systemui/.SystemUIService BrightLineFalsingManager | tail -40 | cut -c1-240; }
}
for i in 1 2 3; do hantar Ujian$i; done; sleep 1; kunci; gambar kunci_ikon; uji_naik naik
sh settings put system user_rotation 1; sleep 4; kunci; gambar kunci_landskap; hantar UjianL; sleep 2; uji_naik landskap; sh settings put system user_rotation 0; sleep 3; kunci
# Clear: yang boleh dibuang hilang, yang berterusan (app ujian) kekal, widget turun semula
sh pm grant my.cusrom.uji.wijet android.permission.POST_NOTIFICATIONS
sh am broadcast -a uji.BERTERUSAN -n my.cusrom.uji.wijet/.Biasa >/dev/null; sleep 2
TETAP=$(sh cmd notification list | grep -c my.cusrom.uji.wijet); echo "notifikasi berterusan: $TETAP"
for i in 1 2 3; do hantar Bersih$i; done; sleep 1; kunci; sleep 1; gambar kosong_mula
read -r IX IY < <(adb logcat -d -s CusRomKunci | grep -oE "ikon [1-9][0-9]* di [0-9]+ [0-9]+" | tail -1 | awk '{print $4, $5}')
adb logcat -c; sh input tap ${IX:-540} ${IY:-1900}; sleep 2; gambar kosong_kad
read -r KX KY < <(adb logcat -d -s CusRomKunci | grep -oE "kosongkan di [0-9]+ [0-9]+" | tail -1 | awk '{print $3, $4}')
if [ -n "${KY:-}" ]; then
  sh "input tap $KX $KY"; sleep 0.4; gambar kosong_gerak; sleep 3; gambar kosong_selepas
  sh cmd notification list | grep -q com.android.shell && gagal "Clear tidak membuang notifikasi"
  [ "$TETAP" = 0 ] || sh cmd notification list | grep -q my.cusrom.uji.wijet || gagal "Clear membuang notifikasi yang berterusan"
  # kumpulan tinggi (banyak notifikasi) dalam landskap mesti kelihatan sebagai kad, bukan tajuk sahaja
  for i in 1 2 3 4 5; do hantar Tinggi$i; done; sh settings put system user_rotation 1; sleep 4; kunci
  read -r IX IY < <(adb logcat -d -s CusRomKunci | grep -oE "ikon [1-9][0-9]* di [0-9]+ [0-9]+" | tail -1 | awk '{print $4, $5}')
  sh input tap $IX $IY; sleep 2; gambar kosong_landskap
  adb logcat -d -s CusRomKunci | grep "senarai .* kad" | tail -3
  read -r KX KY < <(adb logcat -d -s CusRomKunci | grep -oE "kosongkan di [0-9]+ [0-9]+" | tail -1 | awk '{print $3, $4}'); sh input tap $KX $KY; sleep 3; gambar kosong_landskap2
  sh cmd notification list | grep -q com.android.shell && gagal "Clear landskap tidak membuang notifikasi"
  sh settings put system user_rotation 0; sleep 3; kunci
else gagal "tiada butang Clear"; fi
[ "$TETAP" = 0 ] && gagal "tiada notifikasi berterusan untuk diuji"
sh am broadcast -a uji.BUANG -n my.cusrom.uji.wijet/.Biasa >/dev/null; sleep 2; kunci; gambar kosong_tiada
# seperti telefon sebenar: enam kad berasingan, lebih tinggi daripada ruang, potret dan landskap
uji='-n my.cusrom.uji.wijet/.Biasa'
for arah in potret landskap; do
  [ $arah = landskap ] && L=1 || L=0
  sh settings put system user_rotation $L; sleep 3; sh am broadcast -a uji.BANYAK $uji >/dev/null; sh am broadcast -a uji.BERTERUSAN $uji >/dev/null; hantar Enam; sleep 2; kunci; gambar banyak_${arah}_ikon
  read -r IX IY < <(adb logcat -d -s CusRomKunci | grep -oE "ikon [1-9][0-9]* di [0-9]+ [0-9]+" | tail -1 | awk '{print $4, $5}')
  adb logcat -c; sh input tap $IX $IY; sleep 2; gambar banyak_$arah
  N=$(adb logcat -d -s CusRomKunci | grep "senarai .* kad" | tail -1); echo "$arah: ${N#*CusRomKunci: }"
  [ "$(grep -oE 'senarai [0-9]+' <<<"$N" | grep -oE '[0-9]+')" -ge 6 ] 2>/dev/null || gagal "$arah: kurang daripada enam kad"
  sh input swipe $IX $((IY - 60)) $IX $((IY - 360)) 300; sleep 1.5; gambar banyak_${arah}_skrol
  sh input swipe $IX $((IY - 60)) $IX $((IY - 360)) 300; sleep 1.5; gambar banyak_${arah}_skrol2
  read -r KX KY < <(adb logcat -d -s CusRomKunci | grep -oE "kosongkan di [0-9]+ [0-9]+" | tail -1 | awk '{print $3, $4}'); sh input tap ${KX:-0} ${KY:-0}; sleep 3; gambar banyak_${arah}_clear
  sh cmd notification list | grep -qE "wijet\|[1-4]0[0-3]\||com.android.shell" && gagal "$arah: Clear meninggalkan notifikasi"
done
sh settings put system user_rotation 0; sleep 3
# tirai biasa selepas dibuka kunci: senarai dan rak yang sama, mesti kembali kepada SystemUI
sh am broadcast -a uji.BANYAK $uji >/dev/null; sleep 1; kunci
adb logcat -d -s CusRomKunci:W | grep -v beginning | tail -5
sh input swipe 1000 1200 1000 200 200; sleep 1; sh wm dismiss-keyguard; sleep 2; gambar utama
sh input swipe 5 5 5 1500 300; sleep 2; gambar laci; sh cmd statusbar expand-notifications; sleep 2; gambar panel; sh input swipe 540 1600 540 900 300; sleep 1; gambar panel_skrol; sh cmd statusbar collapse; sleep 1; sh am broadcast -a uji.BUANG $uji >/dev/null
sh settings put global cusrom_lock 0; sleep 2; kunci; gambar kunci_android
sh settings put global cusrom_lock 5; sleep 3
[ "$(pidof_ui)" = "$B" ] || gagal "SystemUI dimulakan semula"
adb logcat -d -s CusRomKunci:W AndroidRuntime:E | grep -vE "beginning of" | tail -20
echo "== entri lalai"
sh locksettings set-disabled true; sh input keyevent KEYCODE_WAKEUP; sh wm dismiss-keyguard; sh input keyevent 3; sleep 2
sh cmd overlay list | grep -i cusrom.overlay.wall
kini() { sh dumpsys activity activities | grep -m1 topResumedActivity | tr -d '\r'; }
sh am start -W -n com.android.settings/.Settings >/dev/null; sleep 3
for i in 1 2 3 4; do sh uiautomator dump /data/local/tmp/u.xml >/dev/null 2>&1; adb exec-out cat /data/local/tmp/u.xml | grep -qiE 'text="Wallpaper( &amp; style)?"' && break; sh input swipe 540 1700 540 900 400; sleep 1.5; done
gambar tetapan; T="$(adb exec-out cat /data/local/tmp/u.xml | grep -oE 'text="Wallpaper[^"]*"' | head -1 | sed 's/text="//;s/"$//;s/&amp;/\&/')"; tekan "$T" 4; gambar tetapan_buka
kini; kini | grep -q "$P/.lock" || gagal "Tetapan > Wallpaper tidak membuka halaman CusRom"
sh input keyevent 3; sleep 1; sh am start -W -a android.intent.action.SET_WALLPAPER -p $P >/dev/null; sleep 2; kini | grep -q "$P/.lock" || gagal "SET_WALLPAPER tidak membuka halaman CusRom"
tekan "Android wallpapers, colours, icons and fonts" 4; kini; kini | grep -q "com.android.wallpaper" || echo "pemilih Android tiada dalam imej ini"
lapor_ranap; adb logcat -d -s AndroidRuntime:E | grep -A12 FATAL && FAIL=1
exit $FAIL
