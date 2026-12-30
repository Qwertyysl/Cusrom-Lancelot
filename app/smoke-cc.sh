#!/usr/bin/env bash
# Pusat Kawalan dalam emulator (CI sahaja): buka panel melalui kunci yang sama dengan servis sistem, gelap/cerah
# dan landskap, dengan pelbagai susunan jubin, serta halaman Browser, Kamera dan Assistant. Gagal jika app ranap
# atau butang pemain media terkeluar daripada jubinnya. Gambar dicetak sebagai
# base64 (blok GAMBAR) kerana artifact tidak dapat dibuka dari semua tempat.
# Guna: app/smoke-cc.sh <Assistant.apk>
set -uo pipefail
APK="$1"
PKG=my.cusrom.assistant
source "$(dirname "$0")/emulator.sh"
FAIL=0
adb root >/dev/null; sleep 3; adb wait-for-device   # aktiviti dalaman (exported=false) dibuka terus
sh settings put global hidden_api_policy 1   # sama seperti ROM: sysconfig/cusrom.xml membenarkan app ini
timeout 120 "$ADB" install -r -g "$APK" || exit 1
sh am start -W -n $PKG/.HubActivity >/dev/null 2>&1; sleep 3   # keluar daripada keadaan "stopped"
sh pm grant $PKG android.permission.WRITE_SECURE_SETTINGS
sh settings put global cusrom_cc 1
sh settings put global cusrom_cc_capable 1
sh cmd notification allow_listener $PKG/$PKG.pc.shell.NotifListener
sh settings put secure enabled_accessibility_services $PKG/$PKG.helper.SystemHelperService
sh settings put secure accessibility_enabled 1
sh "settings put global cusrom_hz_state 'support=1 busy=0 max=60 link=60 hz=60 test=0 fallback=0 ret=0 measured=60.04 fasa=sedia nota=-'"
sleep 8
adb logcat -d -s CusRomCC CusRomHelper AndroidRuntime | tail -30
sh dumpsys accessibility | grep -iE "Bound services|Enabled services|Crashed|Binding" | cut -c1-300

buka() {
  adb logcat -c
  sh settings put global cusrom_cc_open "$(date +%s%N)"
  sleep 3
  local l; l=$(adb logcat -d -s CusRomCC)
  echo "$l" | grep -q "dibuka" || { echo "GAGAL: $1 tidak dibuka"; FAIL=1; }
  gambar "$1"
  sh input keyevent BACK; sleep 2
}

halaman() {   # nama, komponen
  sh am start -W --activity-clear-task -n $2 >/dev/null 2>&1; sleep "${3:-3}"
  gambar "$1"
}
semua() {   # akhiran nama gambar
  sh am start -W -a android.intent.action.VIEW -d "http://127.0.0.1:8099/warna.html" $PB >/dev/null 2>&1; sleep 6
  gambar web$1
  buka cc$1
  sh am force-stop $PB; halaman browser$1 $PB/.BrowserActivity 5
  adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1
  local xy; xy=$(adb exec-out cat /sdcard/u.xml | python3 -c "
import re,sys
m=re.search(r'content-desc=\"Menu\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]', sys.stdin.read())
print((int(m[1])+int(m[3]))//2,(int(m[2])+int(m[4]))//2) if m else None")
  [ "$xy" != None ] && [ -n "$xy" ] && { sh input tap $xy; sleep 2; gambar menu$1; sh input keyevent BACK; sleep 1; }
  halaman tetapan$1 $PB/.SettingsActivity
  halaman hub$1 $PKG/.HubActivity
  halaman skrin$1 $PKG/.screen.ScreenActivity
  halaman uiux$1 $PKG/.notif.NotifStyleActivity
  halaman kamera$1 my.cusrom.camera/.SettingsActivity
}

# halaman ujian: jalur terang dan pekat (kes terburuk untuk keterbacaan)
mkdir -p /tmp/w; cat > /tmp/w/warna.html <<'HTML'
<meta name=viewport content="width=device-width"><body style="margin:0;height:300vh;background:
radial-gradient(circle at 20% 20%,#ffef5e 0 18%,transparent 19%),radial-gradient(circle at 80% 45%,#fff 0 22%,transparent 23%),
radial-gradient(circle at 30% 75%,#00e0ff 0 20%,transparent 21%),linear-gradient(160deg,#ff2d78,#ff9b2d 45%,#3b2dff)"></body>
HTML
python3 -m http.server 8099 -d /tmp/w >/dev/null 2>&1 & SRV=$!
adb reverse tcp:8099 tcp:8099
PB=my.cusrom.browser
timeout 120 "$ADB" install -r -g "$(dirname "$APK")/Browser.apk" || exit 1
timeout 120 "$ADB" install -r -g "$(dirname "$APK")/Camera.apk" || exit 1

sh cmd uimode night yes; sleep 2
semua _gelap
sh cmd uimode night no; sleep 3
semua _cerah
# pulau Live Activity: berapa bingkai dilukis semasa muzik dimainkan (kelihatan, dan dalam app skrin penuh)
rm -f /tmp/w/k.jks /tmp/w/m0.apk; mkdir -p /tmp/w/m; cat > /tmp/w/Muzik.java <<'JAVA'
package ujian.muzik;
import android.media.MediaMetadata;
import android.media.session.*;
public class Muzik extends android.app.Activity {
  static MediaSession s;
  @Override protected void onCreate(android.os.Bundle b) {
    super.onCreate(b);
    s = new MediaSession(getApplicationContext(), "muzik");
    s.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "Ujian").putString(MediaMetadata.METADATA_KEY_ARTIST, "Emulator").putLong(MediaMetadata.METADATA_KEY_DURATION, 300000).build());
    s.setPlaybackState(new PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0, 1f).setActions(PlaybackState.ACTION_PAUSE).build());
    s.setActive(true);
  }
}
JAVA
cat > /tmp/w/AndroidManifest.xml <<'XML'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="ujian.muzik"><uses-sdk android:minSdkVersion="33" android:targetSdkVersion="35"/>
<application android:label="Muzik"><activity android:name=".Muzik" android:exported="true"/></application></manifest>
XML
echo '<meta name=viewport content="width=device-width"><body onclick="document.documentElement.requestFullscreen()" style="margin:0;height:100vh;background:#234">' > /tmp/w/penuh.html
JAR=$(ls -d "$SDK"/platforms/android-* | sort -V | tail -1)/android.jar; BT=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)
( cd /tmp/w && javac -nowarn -source 17 -target 17 -cp "$JAR" -d m Muzik.java 2>/dev/null
  "$BT/d8" --min-api 33 --lib "$JAR" --output . m/ujian/muzik/*.class && "$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml -o m0.apk && zip -q m0.apk classes.dex &&
  "$BT/zipalign" -f 4 m0.apk muzik.apk && keytool -genkeypair -keystore k.jks -storepass ujian123 -alias u -keyalg RSA -dname CN=ujian >/dev/null 2>&1 &&
  "$BT/apksigner" sign --ks k.jks --ks-pass pass:ujian123 muzik.apk ) && timeout 60 "$ADB" install -r /tmp/w/muzik.apk || { echo "GAGAL: pemain ujian tidak dibina"; FAIL=1; }
sh am start -W -n ujian.muzik/.Muzik >/dev/null 2>&1; sleep 3
bingkai() {   # nama, had bingkai sesaat
  sh dumpsys gfxinfo $PKG reset >/dev/null; sleep 10
  local n; n=$(sh dumpsys gfxinfo $PKG | sed -n 's/^Total frames rendered: \([0-9]*\).*/\1/p' | head -1)
  echo "pulau $1: ${n:-?} bingkai dalam 10 s"
  [ -n "$n" ] && [ "$n" -le $(($2 * 10)) ] || { echo "GAGAL: pulau $1 melukis terlalu kerap"; FAIL=1; }
}
sh input keyevent HOME; sleep 8
adb logcat -d -s CusRomMediaPill | tail -4
adb logcat -d -s CusRomMediaPill | grep -q "dipapar: media" || { echo "GAGAL: pulau tidak dipapar"; sh dumpsys media_session | grep -A8 muzik | head -20; adb logcat -d -s CusRomMediaPill | grep -v "at " | head -12; FAIL=1; }
gambar pulau
bingkai kelihatan 20
sh am start -W -a android.intent.action.VIEW -d "http://127.0.0.1:8099/penuh.html" $PB >/dev/null 2>&1; sleep 5; sh input tap 500 1200; sleep 4
adb logcat -d -s CusRomMediaPill | tail -1 | grep -q "bar=tersorok\|tersorok alpha" || { echo "GAGAL: skrin penuh tidak dikesan"; adb logcat -d -s CusRomMediaPill | tail -4; FAIL=1; }
gambar pulau_penuh
bingkai tersorok 2
sh input keyevent HOME; sleep 1

# susunan jubin: pemain media pada setiap saiz, dan panel yang semakin penuh
PREF=/data/data/$PKG/shared_prefs/features.xml
A="wifi:1:1,air:1:1,bt:2:1,data:1:1,rot:1:1,focus:2:1,hot:1:1,cast:1:1,vol:1:2,bright:1:2,torch:2:1,dns:2:1,calc:2:1"
susun() {   # nama, susunan
  local p l; p=$(adb shell pidof $PKG | tr -d '\r')
  adb exec-out cat $PREF > /tmp/w/p.xml; python3 - "$2" <<'PY'
import re, sys
s = open('/tmp/w/p.xml').read()
if '<map' not in s: s = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n</map>\n"
s = re.sub(r' *<string name="cc_layout4">[^<]*</string>\n?', '', s)
if '<map />' in s: s = s.replace('<map />', '<map>\n</map>')
open('/tmp/w/p.xml', 'w').write(s.replace('</map>', f'    <string name="cc_layout4">{sys.argv[1]}</string>\n</map>'))
PY
  sh kill -9 $p; adb push /tmp/w/p.xml /data/local/tmp/p.xml >/dev/null; sh "mkdir -p ${PREF%/*}; cat /data/local/tmp/p.xml > $PREF; chown -R \$(stat -c %u:%g /data/data/$PKG) ${PREF%/*}; restorecon -R ${PREF%/*}"
  # Android melambatkan servis yang mati berulang kali (berganda setiap kali); proses yang dimulakan oleh
  # aktiviti menyambung semula servis itu terus
  sh am start -W -n $PKG/.HubActivity >/dev/null 2>&1; sleep 2; sh input keyevent HOME; sleep 1
  adb logcat -c
  for i in $(seq 10); do
    sh settings put global cusrom_cc_open "$(date +%s%N)"; sleep 4
    adb logcat -d -s CusRomSusun | grep -q media && break
  done
  sleep 1; gambar "$1"
  l=$(adb logcat -d -s CusRomSusun | grep -v titik | grep media | sort -u); echo "$l" | tail -2
  echo "$l" | tail -1 | grep -q "MUAT" || { echo "GAGAL: $1: butang media tidak penuh"; FAIL=1; }
  sh input keyevent BACK; sleep 1
}
sh setprop log.tag.CusRomSusun DEBUG
sh am start -W -n ujian.muzik/.Muzik >/dev/null 2>&1; sleep 2; sh input keyevent HOME
semua_susun() {
  susun susun_asal$1 "$A,media:4:2,game:2:1,rec:1:1,saver:1:1"
  susun susun_penuh$1 "$A,media:4:2,game:2:1,rec:1:1,saver:1:1,dark:1:1,camera:1:1,shot:1:1,lock:1:1,timer:1:1,settings:1:1,conn:2:2"
  susun susun_kecil$1 "$A,media:2:2,conn:2:2,game:2:1,rec:1:1,saver:1:1,dark:1:1,camera:1:1"
  susun susun_rendah$1 "$A,media:4:1,game:2:1,rec:1:1,saver:1:1,dark:1:1,camera:1:1,shot:1:1,lock:1:1"
  susun susun_tiga$1 "$A,media:3:2,rec:1:1,saver:1:1,game:2:1"
}
# tiga rupa Pusat Kawalan: buka, tekan jubin, tekan lama, halaman media, dan spring mesti berhenti sendiri
titik() { adb logcat -d -s CusRomSusun | tr -d '\r' | grep -oE "titik $1 [0-9]+ [0-9]+" | tail -1 | cut -d' ' -f3-; }
# kad lampu suluh: slider ditarik melepasi bawah dan atas mesti kekal utuh (bulat, dalam kad)
suluh() {   # nama; panel sudah terbuka
  local t c x y0 y1 y2 y3 arah hujung; t=$(titik torch); [ -n "$t" ] || { echo "GAGAL: suluh $1: tiada jubin"; FAIL=1; return; }
  sh input motionevent DOWN $t; sleep 1.2; sh input motionevent UP $t; sleep 2
  for arah in bawah atas; do
    c=$(adb logcat -d -s CusRomSusun | tr -d '\r' | grep -oE "suluh [0-9 ]+" | tail -1); read -r _ x y0 y1 y2 y3 <<<"$c"
    [ -n "$y3" ] || { echo "GAGAL: suluh $1: kad tidak dibuka"; FAIL=1; return; }
    [ $arah = bawah ] && hujung=$((y3 - 4)) || hujung=$((y0 + 4))
    sh input motionevent DOWN $x $(((y1 + y2) / 2)); sh input motionevent MOVE $x $(((y1 + y2 + 2 * hujung) / 4)); sh input motionevent MOVE $x $hujung; sleep 1
    gambar suluh$1_$arah; adb exec-out screencap -p > /tmp/w/suluh.png; sh input motionevent UP $x $hujung; sleep 1
    python3 - $x $y0 $y1 $y2 $y3 $arah <<'PY' || { echo "GAGAL: suluh $1 $arah: gelangsar terpotong"; FAIL=1; }
import sys
from PIL import Image
x, y0, y1, y2, y3 = map(int, sys.argv[1:6]); im = Image.open('/tmp/w/suluh.png').convert('RGB')
kad = im.getpixel((x, y3 - 5))
beza = lambda p: sum(abs(a - b) for a, b in zip(im.getpixel(p), kad)) > 12
def lebar(y):
    n = 0
    while beza((x - n, y)): n += 1
    return n
luar = y2 if sys.argv[6] == 'bawah' else y1          # hujung yang ditarik
d = 1 if sys.argv[6] == 'bawah' else -1
t = (y1 + y2) // 2 + d * (y2 - y1) // 4
while y0 < t < y3 - 1 and beza((x, t)): t += d
print('hujung', t, 'asal', luar, 'separuh lebar di hujung', lebar(t - 2 * d), 'di tengah', lebar((y1 + y2) // 2))
# hujung bulat menyempit; hujung yang dipotong rata kekal lebar, atau berhenti tepat di bingkai asal
sys.exit(not (abs(t - luar) > 4 and lebar(t - 2 * d) < lebar((y1 + y2) // 2) * 0.35))
PY
  done
  sh input keyevent BACK; sleep 1.5
}
rupa() {   # akhiran
  local k
  for k in 0 1 2; do
    sh settings put global cusrom_cc_look $k; adb logcat -c
    sh settings put global cusrom_cc_open "$(date +%s%N)"; sleep 4
    gambar rupa$k$1
    adb logcat -d -s CusRomCC | grep -q "dibuka" || { echo "GAGAL: rupa $k$1 tidak dibuka"; FAIL=1; }
    adb logcat -d -s CusRomSusun | grep -q "tenang 1.0" || { echo "GAGAL: rupa $k$1: animasi tidak berhenti"; FAIL=1; }
    adb logcat -d -s CusRomSusun | grep -v titik | grep media | tail -1 | grep -q MUAT || { echo "GAGAL: rupa $k$1: butang media tidak penuh"; FAIL=1; }
    if [ -z "$1" ]; then
      # bukan uiautomator: ia mematikan servis aksesibiliti, jadi panel tertutup
      local a b; a=$(titik rot); b=$(titik dns); [ -n "$a" ] && [ -n "$b" ] || { echo "GAGAL: rupa $k: jubin tidak dijumpai"; FAIL=1; }; echo "rupa $k: putar=$a dns=$b"
      [ -n "$a" ] && { sh input tap $a; gambar rupa${k}_tekan; sh input tap $a; sleep 1; }
      [ -n "$b" ] && { sh input motionevent DOWN $b; sleep 1.5; sh input motionevent UP $b; gambar rupa${k}_kad; sleep 1; gambar rupa${k}_kad2; adb logcat -d -s CusRomCC | grep -q "kad dibuka" || { echo "GAGAL: rupa $k: tekan lama tidak membuka kad"; FAIL=1; }; sh input keyevent BACK; sleep 1; }
      [ $k != 1 ] && suluh $k
      [ $k = 0 ] && { sh input keyevent BACK; sleep 2; sh settings put global cusrom_cc_open "$(date +%s%N)"; sleep 3; sh input swipe 540 1500 540 700 250; sleep 2; gambar rupa0_media; adb logcat -d -s CusRomCC | grep -q "halaman 2" || { echo "GAGAL: halaman media"; FAIL=1; }; sh input keyevent BACK; sleep 1; }
    fi
    [ "$1" = _landskap ] && [ $k = 0 ] && suluh landskap
    sh input keyevent BACK; sleep 1
    adb logcat -d -s CusRomSusun | grep -q "tenang -0" || { echo "GAGAL: rupa $k$1 tidak tertutup"; FAIL=1; }
  done
  sh settings put global cusrom_cc_look 0
}
rupa ""
sh cmd uimode night yes; sleep 3; rupa _gelap; sh cmd uimode night no; sleep 3
semua_susun ""
sh settings put system font_scale 1.3; sleep 3; susun susun_fon "$A,media:4:2,game:2:1,rec:1:1,saver:1:1,dark:1:1,camera:1:1,shot:1:1,lock:1:1"; sh settings put system font_scale 1.0; sleep 2
sh settings put system accelerometer_rotation 0
# Mod Lancar: saiz DAN ketumpatan mesti bertukar bersama, dan kembali kepada asal
skrin() { echo "$(sh wm size | tr -d '\r' | tail -1 | grep -o '[0-9]*x[0-9]*') $(sh wm density | tr -d '\r' | tail -1 | grep -o '[0-9]*$')"; }
lancar() {   # tekan suis Mod Lancar
  local xy; sh am start -W --activity-clear-task -n $PKG/.opt.OptimizeActivity >/dev/null 2>&1; sleep 3
  for i in 1 2 3 4 5; do
    sh uiautomator dump /sdcard/u.xml >/dev/null 2>&1
    xy=$(adb exec-out cat /sdcard/u.xml | python3 -c "
import re,sys
m=re.search(r'text=\"Smooth mode[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]', sys.stdin.read())
print((int(m[1])+int(m[3]))//2,(int(m[2])+int(m[4]))//2) if m else ''")
    [ -n "$xy" ] && { sh input tap $xy; sleep 5; return; }
    set -- $(sh wm size | tail -1 | grep -o '[0-9]*' | tr '\n' ' ')   # skrin 720p atau 1080p
    sh input swipe $(($1 / 2)) $(($2 * 65 / 100)) $(($1 / 2)) $(($2 * 35 / 100)) 400; sleep 1
  done
  echo "GAGAL: suis Mod Lancar tidak dijumpai"; FAIL=1
}
S0=$(skrin); lancar; S1=$(skrin); gambar lancar; lancar; S2=$(skrin)
echo "Mod Lancar: asal=$S0 hidup=$S1 mati=$S2"
python3 - "$S0" "$S1" "$S2" <<'PY' || { echo "GAGAL: Mod Lancar"; adb logcat -d -s CusRomSmooth | grep -vE "\sat (android|com|java)\." | tail -20; FAIL=1; }
import sys
a, b, c = [[int(v) for v in s.replace('x', ' ').split()] for s in sys.argv[1:4]]
sys.exit(not (b[0] == 720 and abs(b[2] / a[2] - 720 / a[0]) < 0.01 and a == c))
PY
# Kadar segar semula: pilih 75 -> amaran -> ujian 15 s -> simpan hanya selepas disahkan (servis sistem tiada di sini)
ketik() {   # teks tepat
  sh uiautomator dump /sdcard/u.xml >/dev/null 2>&1
  local xy; xy=$(adb exec-out cat /sdcard/u.xml | python3 -c "
import re,sys
m=re.search(r'text=\"'+re.escape(sys.argv[1])+r'\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]', sys.stdin.read(), re.I)
print((int(m[1])+int(m[3]))//2,(int(m[2])+int(m[4]))//2) if m else ''" "$1")
  [ -n "$xy" ] && sh input tap $xy || { echo "GAGAL: '$1' tidak dijumpai"; FAIL=1; }
}
sh am start -W --activity-clear-task -n $PKG/.screen.ScreenActivity >/dev/null 2>&1; sleep 3
ketik "75 Hz"; sleep 1; gambar skrin_amaran
ketik "Start test"; sleep 1; gambar skrin_uji
case "$(sh settings get global cusrom_hz_test)" in 75:*) ;; *) echo "GAGAL: ujian 75 Hz tidak diminta"; FAIL=1;; esac
[ "$(sh settings get global cusrom_hz | tr -d '\r')" = null ] || { echo "GAGAL: 75 Hz disimpan sebelum disahkan"; FAIL=1; }
sleep 14; ketik "Looked clean"; sleep 2; gambar skrin_75
[ "$(sh settings get global cusrom_hz | tr -d '\r')" = 75 ] || { echo "GAGAL: 75 Hz tidak disimpan"; FAIL=1; }
ketik "60 Hz"; sleep 1
[ "$(sh settings get global cusrom_hz | tr -d '\r')" = 0 ] || { echo "GAGAL: tidak kembali ke 60 Hz"; FAIL=1; }
sh settings put system user_rotation 1; sleep 3
semua _landskap
rupa _landskap
semua_susun _landskap
adb uninstall ujian.muzik >/dev/null
sh input keyevent HOME; sh settings put system user_rotation 0
putar() { echo "putar: $1 $(sh dumpsys settings | grep -E 'name:user_rotation ' | head -1 | cut -c1-160)"; }
putar terus; sleep 3; putar 3s
sh am start -W --activity-clear-task -n $PKG/.opt.OptimizeActivity >/dev/null 2>&1; sleep 3; gambar tegak_semula
adb exec-out screencap -p > /tmp/w/t.png; python3 -c "
import sys; from PIL import Image; w,h=Image.open('/tmp/w/t.png').size; sys.exit(w>h)" || { echo "AMARAN: skrin kekal melintang"; sh dumpsys window displays | grep -iE 'rotation|orientation|mDisplayId' | cut -c1-200 | head -40; sh settings list system | grep -i rot; }
kill -0 $EMU 2>/dev/null || ulang   # emulator mati di hujung ujian tidak boleh dikira lulus
kill $SRV
if adb logcat -d -b crash | grep -q "Process: my.cusrom"; then echo "RANAP"; adb logcat -d -b crash | tail -40; FAIL=1; fi
[ $FAIL = 0 ] || adb logcat -d -s CusRomCC CusRomHelper AndroidRuntime | tail -60
kill $EMU 2>/dev/null
exit $FAIL
