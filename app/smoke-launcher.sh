#!/usr/bin/env bash
# Launcher CusRom sebagai skrin utama Android 17 (CI sahaja): susunan, laci, carian, seret, folder, laras, landskap, simpanan,
# dan Recents gaya kita semasa Launcher3 bukan lagi launcher lalai. Guna: app/smoke-launcher.sh <folder apk>
set -uo pipefail
D="$1"; FAIL=0; H="$(cd "$(dirname "$0")" && pwd)"; P=my.cusrom.launcher
ARG17=("$@"); source "$H/imej17.sh"
source "$H/emulator.sh"
gagal() { echo "GAGAL: $*"; FAIL=1; }
hidup() {
  "$ADB" reboot; sleep 10; "$ADB" wait-for-device
  local i; for i in $(seq 60); do [ "$(timeout 8 "$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 3; done
  "$ADB" root >/dev/null; sleep 4; "$ADB" wait-for-device; sleep 8; sh svc power stayon true; sh input keyevent KEYCODE_WAKEUP; sh wm dismiss-keyguard
}
"$ADB" root >/dev/null; sleep 4; "$ADB" wait-for-device
timeout 90 "$ADB" remount; hidup; timeout 90 "$ADB" remount || exit 1
L=$(sh "cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN" | tail -1 | cut -d/ -f1 | tr -d '\r')
U=$(sh pm path "$L" | tr -d '\r' | sed 's/package://' | head -1); echo "launcher asal: $L $U"
"$ADB" pull "$U" /tmp/l3.apk >/dev/null
G="$H/../repack/gantikelas.py"
python3 "$G" recents /tmp/l3.apk "$D/cusrom-recents.dex" /tmp/l32.apk || { kelas_ada /tmp/l3.apk "RecentsView|QuickstepLauncher"; imej_lain; } || { gagal "launcher emulator tidak sepadan"; exit 1; }
SANDARAN=1
for t in recents_w:w recents_a:a; do
  python3 "$G" ${t%:*} /tmp/l32.apk "$D/cusrom-recents-${t#*:}.dex" /tmp/l33.apk && mv /tmp/l33.apk /tmp/l32.apk || { SANDARAN=0; kelas_ada /tmp/l3.apk "Fallback\w*RecentsView"; unzip -v /tmp/l3.apk | grep dex; }
done
[ $SANDARAN = 1 ] || gagal "Recents sandaran tidak sepadan"
python3 "$H/../repack/bukanrumah.py" /tmp/l32.apk /tmp/l33.apk && mv /tmp/l33.apk /tmp/l32.apk || gagal "Launcher3 tidak dikenali oleh bukanrumah.py"
uji_grafik
timeout 90 "$ADB" push /tmp/l32.apk "$U" >/dev/null; sh "rm -rf $(dirname "$U")/oat; chmod 644 $U; restorecon $U"
# sama seperti dalam ROM: priv-app dengan senarai kebenarannya
sh mkdir -p /system/priv-app/CusLauncher; "$ADB" push "$D/Launcher.apk" /system/priv-app/CusLauncher/CusLauncher.apk >/dev/null
printf '<permissions><privapp-permissions package="%s"><permission name="android.permission.MEDIA_CONTENT_CONTROL" /></privapp-permissions></permissions>' $P > /tmp/pp.xml
printf '<config><hidden-api-whitelisted-app package="%s" /></config>' $P > /tmp/sc.xml
"$ADB" push /tmp/pp.xml /system/etc/permissions/privapp-permissions-cuslauncher.xml >/dev/null; "$ADB" push /tmp/sc.xml /system/etc/sysconfig/cuslauncher.xml >/dev/null
sh "chmod 755 /system/priv-app/CusLauncher; chmod 644 /system/priv-app/CusLauncher/* /system/etc/permissions/privapp-permissions-cuslauncher.xml /system/etc/sysconfig/cuslauncher.xml; restorecon -R /system/priv-app/CusLauncher /system/etc/permissions /system/etc/sysconfig"
hidup
sh settings put system accelerometer_rotation 0; sh settings put system screen_off_timeout 600000
sh cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural
# kelas sebenar dari services.jar ROM menukar skrin utama lalai, sekali sahaja
siapa() { sh cmd role get-role-holders android.app.role.HOME | tr -d '\r'; }
"$ADB" push "$D/cusrom-services.dex" "$D/uji-rumah.dex" /data/local/tmp/ >/dev/null; sh "chmod 644 /data/local/tmp/*.dex"
sh settings delete global cusrom_home_set >/dev/null; echo "lalai asal: $(siapa)"; adb logcat -c
rumah_uji() { sh "su 1000 env CLASSPATH=/data/local/tmp/cusrom-services.dex:/data/local/tmp/uji-rumah.dex app_process /system/bin com.android.server.cusrom.UjiRumah" 2>&1 | tail -15; }
rumah_uji; adb logcat -d -s CusRomRumah | tail -5; echo "lalai selepas: $(siapa)"
{ siapa | grep -q $P && [ "$(sh settings get global cusrom_home_set | tr -d '\r')" = 1 ]; } || { gagal "RumahLalai tidak menukar skrin utama lalai"; adb logcat -d | grep -E "AndroidRuntime|RoleController|RoleService" | tail -20; }
# Launcher3 kekal untuk Recents, tetapi tidak boleh lagi menjadi skrin utama
sh cmd role add-role-holder android.app.role.HOME "$L" 0; sleep 2; siapa | grep -q $P || gagal "Trebuchet masih boleh dipilih sebagai skrin utama: $(siapa)"
R=$(sh "cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME -c android.intent.category.DEFAULT"); echo "$R"; grep -q "launcher3" <<<"$R" && gagal "Trebuchet masih dalam senarai skrin utama"
# pilihan pengguna: launcher lain yang dipasang sendiri
timeout 60 "$ADB" install -r "$D/uji-wijet.apk" >/dev/null; sleep 2
sh cmd role add-role-holder android.app.role.HOME my.cusrom.uji.wijet 0; sleep 2; siapa | grep -q uji.wijet || gagal "launcher lain tidak boleh dipilih"; rumah_uji
siapa | grep -q $P && gagal "pilihan pengguna ditukar semula oleh RumahLalai"
"$ADB" uninstall my.cusrom.uji.wijet >/dev/null; sleep 3; echo "selepas launcher lain dibuang: $(siapa)"
sh cmd role add-role-holder android.app.role.HOME $P 0; sleep 3
read -r W T < <(sh wm size | tail -1 | grep -oE "[0-9]+x[0-9]+" | tr x ' ')
atas() { sh dumpsys activity activities | grep -m1 -E "topResumedActivity|mResumedActivity" | tr -d '\r'; }
rumah() { sh input keyevent 3; sleep "${1:-2}"; }
tarik() { sh "input motionevent DOWN $1 $2; for i in 1 2 3 4 5 6 7 8; do input motionevent MOVE \$(($1 + ($3 - $1) * i / 8)) \$(($2 + ($4 - $2) * i / 8)); done; sleep ${5:-0}; input motionevent UP $3 $4"; }
# di <huraian tepat> [ke berapa]: tengah kawasan itu
di() {
  sh uiautomator dump /data/local/tmp/u.xml >/dev/null 2>&1
  adb exec-out cat /data/local/tmp/u.xml | python3 -c "
import re,sys,html
n=[]
for m in re.finditer(r'<node [^>]*>',sys.stdin.read()):
    t=html.unescape(m[0]); g=lambda k:(re.search(k+r'=\"([^\"]*)\"',t) or [0,''])[1]
    if sys.argv[1] in (g('text'),g('content-desc')):
        b=list(map(int,re.findall(r'\d+',g('bounds')))); n.append(((b[0]+b[2])//2,(b[1]+b[3])//2))
k=int(sys.argv[2])
if len(n)>k: print(*n[k])" "$1" "${2:-0}"
}
tekan() { local xy i; for i in 1 2 3; do xy=$(di "$1" "${3:-0}"); [ -n "$xy" ] && { sh input tap $xy; sleep "${2:-1.5}"; return 0; }; sleep 1; done; gagal "tiada '$1' di skrin"; gambar "tiada_${1// /_}"; return 1; }
laras() { rumah; sh input swipe $((W/2)) $((T*70/100)) $((W/2)) $((T*70/100)) 900; sleep 1.5; }
susun() { sh cat /data/user/0/$P/files/susun.txt; }

adb logcat -c; sh am force-stop $P; rumah 6; gambar rumah
atas | grep -q $P || { gagal "launcher CusRom bukan skrin utama: $(atas)"; }
adb logcat -d -s CusRomLauncher | tail -8
sh uiautomator dump /data/local/tmp/u.xml >/dev/null 2>&1; adb exec-out cat /data/local/tmp/u.xml | grep -oE 'content-desc="[^"]+"' | sort -u | tr '\n' ' '; echo
adb logcat -d -s CusRomLauncher | grep -qE "senarai [1-9][0-9]* app" || gagal "senarai app kosong"

echo "== laci, carian, buka app"
tarik $((W/2)) $((T*75/100)) $((W/2)) $((T*35/100)); sleep 2; gambar laci
tekan "Search apps" 2; sh input text sett; sleep 2; gambar carian; sh input keyevent 66; sleep 3
atas | grep -qi settings || gagal "carian tidak membuka Settings: $(atas)"; gambar carian_buka
rumah; gambar rumah_semula; atas | grep -q $P || gagal "Home tidak kembali"
tarik $((W/2)) $((T*75/100)) $((W/2)) $((T*35/100)); sleep 2; xy=$(di Settings); [ -n "$xy" ] && { sh input swipe $xy $xy 800; sleep 1.5; gambar menu; tekan "App info" 3; atas | grep -qi settings || gagal "Maklumat app: $(atas)"; }
rumah; tarik $((W/2)) $((T*35/100)) $((W/2)) $((T*70/100)); sleep 2; gambar notifikasi; sh dumpsys window | grep -m1 mCurrentFocus | grep -q NotificationShade || gagal "leret ke bawah tidak membuka notifikasi"; sh cmd statusbar collapse; sleep 1

echo "== laras: semua susunan dan laci"
for g in "One hand:b" "Board:c" "Daily:a"; do
  laras; [ "${g#*:}" = b ] && gambar laras; tekan "${g%:*}" 1.5; tekan Done 2; gambar "gaya_${g#*:}"
done
laras; tekan Icons 1; gambar laras_ikon; tekan "Icon colours follow the theme" 1; tekan Shape 1; tekan Done 3; gambar ikon_tema
laras; tekan Icons 1; tekan "Icon colours follow the theme" 1; tekan Done 1
timeout 60 "$ADB" install "$D/uji-pek-garis.apk"; sleep 5; rumah 2; gambar pek_lalai
adb logcat -d -s CusRomLancar | grep -q "pek my.cusrom.overlay.themed.lawnicons: [1-9]" || gagal "Lawnicons bukan pek lalai"
for u in warna garis; do timeout 60 "$ADB" install -r "$D/uji-pek-$u.apk" || gagal "pek ujian $u"; done; sleep 3
for u in "Uji Warna:my.cusrom.uji.pek" "Lawnicons:my.cusrom.overlay.themed.lawnicons"; do
  adb logcat -c; laras; tekan Icons 1; tekan "Icon pack" 3; gambar "pek_senarai_${u%%[: ]*}"; tekan "${u%:*}" 3; adb logcat -d -s CusRomLancar | grep "pek ${u#*:}: [1-9]" | tail -1 || gagal "pek ${u%:*} tidak dimuat"
  tekan Done 2; gambar "pek_${u%%[: ]*}"
done
adb logcat -c; "$ADB" uninstall my.cusrom.overlay.themed.lawnicons >/dev/null; sleep 4; gambar pek_dibuang; laras; tekan Icons 1; tekan "Icon pack" 2; tekan "App icons" 1; tekan Done 1; "$ADB" uninstall my.cusrom.uji.pek >/dev/null
laras; tekan Icons 1; tekan Shape 1 1; tekan Grid 1; gambar laras_grid; tekan 5 1; tekan Drawer 1; tekan "By group" 1; tekan Done 2; gambar grid5
tarik $((W/2)) $((T*75/100)) $((W/2)) $((T*35/100)); sleep 2; gambar laci_kumpulan; tekan Tools 2; gambar laci_kumpulan_buka; sh input keyevent 4; sleep 1; sh input keyevent 4; sleep 1
laras; tekan Grid 1; tekan 4 1; tekan Drawer 1; tekan "By letter" 1; tekan Done 2

echo "== folder, seret, simpanan"
xy=$(di Daily); read -r X Y <<<"$xy"; sh input tap $((X + W * 10 / 100)) $((Y + T * 23 / 1000)); sleep 2; gambar folder; sh input keyevent 4; sleep 1
sleep 1; A=$(susun); xy=$(di Settings); [ -n "$xy" ] || gagal "tiada Settings di skrin utama"
read -r X Y <<<"$xy"
sh "input motionevent DOWN $X $Y; sleep 0.8; for i in 1 2 3 4 5 6; do input motionevent MOVE $((X + (W/2 - X) / 6)) \$(($Y + i * ($T * 72 / 100 - $Y) / 6)); done; sleep 0.5"; gambar seret; sh input motionevent UP $((X + (W/2 - X) / 6)) $((T*72/100)); sleep 2; gambar seret_siap
B=$(susun); [ "$A" != "$B" ] || gagal "seret tidak mengubah susunan"
[ "$(grep -c '^A' <<<"$A")" = "$(grep -c '^A' <<<"$B")" ] || echo "bilangan app berubah (folder atau dok)"
sh am force-stop $P; rumah 4; gambar selepas_mula_semula; [ "$(susun)" = "$B" ] || gagal "susunan hilang selepas dimulakan semula"

echo "== gelap dan landskap"
sh cmd uimode night yes; sleep 3; gambar gelap; tarik $((W/2)) $((T*75/100)) $((W/2)) $((T*35/100)); sleep 2; gambar laci_gelap; sh input keyevent 4; sleep 1; sh cmd uimode night no; sleep 2
sh settings put system user_rotation 1; sleep 4; gambar landskap
tarik $((T/2)) $((W*70/100)) $((T/2)) $((W*20/100)); sleep 2; gambar landskap_laci; sh input keyevent 4; sleep 1
xy=$(di "All apps"); read -r X Y <<<"$xy"; sh input swipe $((T*4/100)) $((W*55/100)) $((T*4/100)) $((W*55/100)) 900; sleep 1.5; gambar landskap_laras; tekan Icons 1; gambar landskap_ikon; tekan "Icon pack" 2; gambar landskap_pek; sh input keyevent 4; sleep 1; sh input keyevent 4; sleep 1
sh settings put system user_rotation 0; sleep 3

echo "== kelicinan"
sh dumpsys gfxinfo $P reset >/dev/null
for i in 1 2 3 4; do sh input swipe $((W/2)) $((T*75/100)) $((W/2)) $((T*35/100)) 150; sleep 1; sh input swipe $((W/2)) $((T*70/100)) $((W/2)) $((T*30/100)) 120; sleep 1; sh input keyevent 4; sleep 1; done
echo "UKUR: $(sh dumpsys gfxinfo $P | tr -d '\r' | grep -E "^(Total frames|Janky frames:|50th|90th|95th|50th gpu|90th gpu)" | tr '\n' ' ')"
sleep 3; C=$(sh cat "/proc/$(sh pidof $P | tr -d '\r')/stat" | awk '{print $14+$15}'); sleep 5; C2=$(sh cat "/proc/$(sh pidof $P | tr -d '\r')/stat" | awk '{print $14+$15}'); echo "CPU semasa diam: $((C2 - C)) tik dalam 5 s"; [ $((C2 - C)) -le 15 ] || gagal "launcher bekerja semasa diam"
sh dumpsys meminfo $P | grep -E "TOTAL PSS|Native Heap|Dalvik Heap|Graphics" | head -5

echo "== Recents dengan launcher CusRom"
for a in android.settings.SETTINGS android.intent.action.DIAL android.settings.WIFI_SETTINGS; do sh am start -W -a $a -f 0x18000000 >/dev/null; sleep 1.5; done
sh am start -W -a android.intent.action.SHOW_ALARMS -f 0x10000000 >/dev/null; sleep 1.5
adb logcat -c; sh input keyevent KEYCODE_APP_SWITCH; sleep 3; gambar recents
adb logcat -d -s CusRomRecents | tail -5; adb logcat -d -s CusRomRecents | grep -q "masuk gaya 1" || { gagal "Recents tidak memakai gaya kita"; adb logcat -d | grep -iE "RecentsWindow|OverviewComponent|FallbackRecents|RecentsActivity" | tail -12 | cut -c1-240; }
sh input tap $((W/2)) $((T/2)); sleep 3; gambar recents_buka; atas | grep -qE "$P|$L" && gagal "ketik kad Recents tidak membuka app: $(atas)"
adb logcat -c; tarik $((W/2)) $((T-6)) $((W/2)) $((T*55/100)) 0.8; sleep 3; gambar recents_isyarat; adb logcat -d -s CusRomRecents | grep -q "masuk gaya 1" || gagal "Recents melalui isyarat"
rumah; gambar akhir; atas | grep -q $P || gagal "Home dari Recents: $(atas)"
# emulator tanpa GPU kadang-kadang menggugurkan satu leretan: ukur lima kali, bukan satu
BALIK=0
for n in 1 2 3 4 5; do
  sh am start -W -a android.settings.SETTINGS >/dev/null
  for _ in 1 2 3 4 5 6; do sh dumpsys window | grep -m1 mCurrentFocus | grep -qi settings && break; sleep 1; done
  sleep 1; adb logcat -c; sh input swipe $((W/2)) $((T-6)) $((W/2)) $((T*40/100)) 120; sleep 3
  if atas | grep -q $P; then BALIK=$((BALIK + 1)); else
    echo "leretan Home $n tidak kembali: $(atas)"; gambar "isyarat_gagal_$n"
    adb logcat -d | grep -iE "Quickstep|TouchInteraction|SwipeUp|AbsSwipe|InputDispatcher|ANR in" | tail -15 | cut -c1-220
  fi
done
echo "isyarat Home: $BALIK/5"; [ $BALIK -ge 4 ] || gagal "isyarat Home hanya $BALIK/5"

echo "== but semula: skrin utama dan Recents tanpa Trebuchet sebagai pilihan"
hidup; sleep 6; atas | grep -q $P || gagal "selepas but semula: $(atas)"; siapa | grep -q $P || gagal "peranan selepas but semula: $(siapa)"
sh am start -W -a android.settings.SETTINGS >/dev/null; sleep 1; adb logcat -c; sh input keyevent KEYCODE_APP_SWITCH; sleep 4; gambar but_recents
adb logcat -d -s CusRomRecents | grep -q "masuk gaya" || gagal "Recents selepas but semula"; rumah; atas | grep -q $P || gagal "Home selepas Recents: $(atas)"

echo "== ranap tiga kali: susunan lalai, dan susunan lama boleh dikembalikan"
lapor_ranap; "$ADB" logcat -d -b crash -s AndroidRuntime:E | grep -A14 "FATAL" | grep -v "^--" > /tmp/ranap.txt
sh input keyevent 3; sleep 2; A=$(susun)
for n in 1 2 3; do sh am crash $P; sleep 4; sh input keyevent 4; sh input keyevent 3; sleep 3; done; sleep 3; gambar selamat
adb logcat -d -s CusRomLauncher CusRomLancar | grep -q "ranap tiga kali" || { gagal "mod selamat tidak bermula"; sh dumpsys activity exit-info $P | grep -E "reason|timestamp" | head -8; }
tekan "Bring back my layout" 5; rumah 3; gambar selamat_pulih; [ "$(susun)" = "$A" ] || gagal "susunan lama tidak dikembalikan"
"$ADB" logcat -b crash -c

adb logcat -d -s CusRomLauncher:W CusRomRecents:W | grep -E " [WE] CusRom" | tail -20 && FAIL=1
grep -qE "cusrom|launcher3" /tmp/ranap.txt && { head -60 /tmp/ranap.txt; FAIL=1; }
exit $FAIL
