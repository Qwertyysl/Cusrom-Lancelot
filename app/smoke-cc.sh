#!/usr/bin/env bash
# Pusat Kawalan tema kaca dalam emulator (CI sahaja): buka panel melalui kunci yang sama dengan servis sistem,
# gelap/cerah dan landskap, serta halaman kaca Browser, Kamera dan Assistant. Gagal jika app ranap atau latar kaca tidak terhasil. Gambar dicetak sebagai
# base64 (blok GAMBAR) kerana artifact tidak dapat dibuka dari semua tempat.
# Guna: app/smoke-cc.sh <Assistant.apk>
set -uo pipefail
APK="$1"
PKG=my.cusrom.assistant
source "$(dirname "$0")/emulator.sh"
FAIL=0
adb root >/dev/null; sleep 3; adb wait-for-device   # aktiviti dalaman (exported=false) dibuka terus
timeout 120 "$ADB" install -r -g "$APK" || exit 1
sh am start -W -n $PKG/.HubActivity >/dev/null 2>&1; sleep 3   # keluar daripada keadaan "stopped"
sh pm grant $PKG android.permission.WRITE_SECURE_SETTINGS
sh settings put global cusrom_cc 1
sh settings put global cusrom_cc_capable 1
sh cmd notification allow_listener $PKG/$PKG.pc.shell.NotifListener
sh settings put secure enabled_accessibility_services $PKG/$PKG.helper.SystemHelperService
sh settings put secure accessibility_enabled 1
sleep 8
adb logcat -d -s CusRomCC CusRomHelper AndroidRuntime | tail -30
sh dumpsys accessibility | grep -iE "Bound services|Enabled services|Crashed|Binding" | cut -c1-300

buka() {
  adb logcat -c
  sh settings put global cusrom_cc_open "$(date +%s%N)"
  sleep 3
  local l; l=$(adb logcat -d -s CusRomCC)
  echo "$l" | grep -E "kaca|dibuka" 
  echo "$l" | grep -q "dibuka" || { echo "GAGAL: $1 tidak dibuka"; FAIL=1; }
  [ "$1" = cc_gelap ] || echo "$l" | grep -q "kaca true" || { echo "GAGAL: $1 tanpa latar kaca"; FAIL=1; }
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
cat > /tmp/w/Muzik.java <<'JAVA'
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.*;
import android.os.Looper;
public class Muzik {
  public static void main(String[] a) throws Exception {
    Looper.prepareMainLooper();
    Class<?> t = Class.forName("android.app.ActivityThread");
    Object o = t.getMethod("systemMain").invoke(null);
    MediaSession s = new MediaSession((Context) t.getMethod("getSystemContext").invoke(o), "muzik");
    s.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "Ujian").putString(MediaMetadata.METADATA_KEY_ARTIST, "Emulator").putLong(MediaMetadata.METADATA_KEY_DURATION, 300000).build());
    s.setPlaybackState(new PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0, 1f).setActions(PlaybackState.ACTION_PAUSE).build());
    s.setActive(true);
    System.out.println("sesi hidup");
    Looper.loop();
  }
}
JAVA
echo '<meta name=viewport content="width=device-width"><body onclick="document.documentElement.requestFullscreen()" style="margin:0;height:100vh;background:#234">' > /tmp/w/penuh.html
JAR=$(ls -d "$SDK"/platforms/android-* | sort -V | tail -1)/android.jar; D8=$(ls "$SDK"/build-tools/*/d8 | sort -V | tail -1)
javac -nowarn -source 17 -target 17 -cp "$JAR" -d /tmp/w/m /tmp/w/Muzik.java 2>&1 | grep -v warning
"$D8" --min-api 33 --lib "$JAR" --output /tmp/w/muzik.jar /tmp/w/m/*.class && adb push /tmp/w/muzik.jar /data/local/tmp/muzik.jar >/dev/null && sh chmod 644 /data/local/tmp/muzik.jar
sh setenforce 0
"$ADB" shell "su 1000 env CLASSPATH=/data/local/tmp/muzik.jar app_process / Muzik" >/tmp/w/muzik.log 2>&1 & MUZIK=$!
bingkai() {   # nama, had bingkai sesaat
  sh dumpsys gfxinfo $PKG reset >/dev/null; sleep 10
  local n; n=$(sh dumpsys gfxinfo $PKG | sed -n 's/^Total frames rendered: \([0-9]*\).*/\1/p' | head -1)
  echo "pulau $1: ${n:-?} bingkai dalam 10 s"
  [ -n "$n" ] && [ "$n" -le $(($2 * 10)) ] || { echo "GAGAL: pulau $1 melukis terlalu kerap"; FAIL=1; }
}
sh input keyevent HOME; sleep 8
adb logcat -d -s CusRomMediaPill | tail -4
adb logcat -d -s CusRomMediaPill | grep -q "dipapar: media" || { echo "GAGAL: pulau tidak dipapar"; cat /tmp/w/muzik.log | tail; FAIL=1; }
gambar pulau
bingkai kelihatan 20
sh am start -W -a android.intent.action.VIEW -d "http://127.0.0.1:8099/penuh.html" $PB >/dev/null 2>&1; sleep 5; sh input tap 500 1200; sleep 4
adb logcat -d -s CusRomMediaPill | tail -1 | grep -q "bar=tersorok\|tersorok alpha" || { echo "GAGAL: skrin penuh tidak dikesan"; adb logcat -d -s CusRomMediaPill | tail -4; FAIL=1; }
gambar pulau_penuh
bingkai tersorok 2
sh input keyevent HOME; kill $MUZIK 2>/dev/null; sh pkill -f Muzik; sleep 1

# editor skrin kunci: subjek dikesan oleh Rust, kemudian dipasang dan dibaca semula
timeout 60 curl -sfL -o /tmp/subjek.png https://raw.githubusercontent.com/scikit-image/scikit-image/v0.22.0/skimage/data/astronaut.png &&
  adb push /tmp/subjek.png /data/local/tmp/subjek.png >/dev/null && sh chmod 644 /data/local/tmp/subjek.png
sh setenforce 0
adb logcat -c
halaman kunci_cerah "$PKG/.lock.LockScreenActivity -d file:///data/local/tmp/subjek.png" 14
adb logcat -d -s CusRomLock | tail -5
# semua bentuk angka jam kaca
sh settings put global auto_time 0
for t in 1234 0756 2309 1058; do sh date "0103${t}2027.10" >/dev/null; sh am broadcast -a android.intent.action.TIME_SET >/dev/null; sleep 2; gambar jam_$t; done
sh settings put global auto_time 1; sh date "$(date -u +%m%d%H%M%Y.%S)" >/dev/null
adb logcat -d -s CusRomLock | grep -q "subjek true" || { echo "GAGAL: subjek tidak dikesan"; FAIL=1; }
# tekan Apply: kertas dinding dipasang, subjek disimpan, dan SystemUI boleh membacanya melalui GlassProvider
adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1
XY=$(adb exec-out cat /sdcard/u.xml | python3 -c "
import re,sys
m=re.search(r'text=\"Apply\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]', sys.stdin.read())
print((int(m[1])+int(m[3]))//2,(int(m[2])+int(m[4]))//2) if m else None")
[ "$XY" != None ] && sh input tap $XY; sleep 12
adb logcat -d -s CusRomLock | tail -5
V=$(sh settings get global cusrom_lock); echo "cusrom_lock=$V"; sh ls -l /data/data/$PKG/files/
case "$V" in ''|0|null) echo "GAGAL: skrin kunci tidak dipasang"; FAIL=1;; esac
sh ls /data/data/$PKG/files/subjek.webp >/dev/null 2>&1 || { echo "GAGAL: subjek tidak disimpan"; FAIL=1; }
L=$(sh su 1000 content call --uri content://my.cusrom.assistant.glass --method lock 2>&1); echo "$L" | cut -c1-400   # uid sistem, seperti SystemUI
sh su 2000 content call --uri content://my.cusrom.assistant.glass --method lock 2>&1 | grep -q "SecurityException: latar kaca" || { echo "GAGAL: GlassProvider membenarkan uid biasa"; FAIL=1; }
for k in wall= subject= box= screen=; do echo "$L" | grep -q "$k" || { echo "GAGAL: GlassProvider lock tanpa $k"; FAIL=1; }; done
sh settings put system accelerometer_rotation 0
sh settings put system user_rotation 1; sleep 3
semua _landskap
halaman kunci_landskap "$PKG/.lock.LockScreenActivity -d file:///data/local/tmp/subjek.png" 14
sh settings put system user_rotation 0
kill -0 $EMU 2>/dev/null || ulang   # emulator mati di hujung ujian tidak boleh dikira lulus
kill $SRV
if adb logcat -d -b crash | grep -q "Process: my.cusrom"; then echo "RANAP"; adb logcat -d -b crash | tail -40; FAIL=1; fi
[ $FAIL = 0 ] || adb logcat -d -s CusRomCC CusRomHelper AndroidRuntime | tail -60
kill $EMU 2>/dev/null
exit $FAIL
