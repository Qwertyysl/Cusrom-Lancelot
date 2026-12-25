#!/usr/bin/env bash
# Ujian asap CusRom Browser dalam emulator (CI sahaja): pasang, buka, tunggu senarai penapis
# dimuat turun dan dibina, buka semula, buka URL. Gagal jika proses mati; log ranap dicetak.
# Guna: app/smoke-browser.sh <Browser.apk>
set -uo pipefail
APK="$1"
SDK="${ANDROID_HOME:?}"
BIN="$SDK/cmdline-tools/latest/bin"
IMG="system-images;android-35;google_apis;x86_64"
PKG=my.cusrom.browser
ADB="$SDK/platform-tools/adb"
export ANDROID_AVD_HOME="$HOME/avd"
mkdir -p "$ANDROID_AVD_HOME"

yes | "$BIN/sdkmanager" --licenses >/dev/null 2>&1
"$BIN/sdkmanager" emulator platform-tools "$IMG" >/dev/null || exit 1
ls -l /dev/kvm
"$SDK/emulator/emulator" -accel-check || true
echo no | "$BIN/avdmanager" create avd -n smoke -k "$IMG" -d pixel_5 --force || exit 1
"$SDK/emulator/emulator" -avd smoke -no-window -no-audio -no-boot-anim -no-snapshot \
    -gpu swiftshader_indirect -camera-back none -camera-front none -accel on >/tmp/emu.log 2>&1 &
EMU=$!
booted=0
for i in $(seq 100); do
  kill -0 $EMU 2>/dev/null || break
  [ "$(timeout 10 "$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && { booted=1; break; }
  sleep 5
done
if [ $booted != 1 ]; then echo "emulator tidak boot"; tail -60 /tmp/emu.log; exit 1; fi
echo "boot selepas ~$((i * 5)) s"
"$ADB" shell getprop ro.build.version.sdk
"$ADB" shell dumpsys package com.google.android.webview | grep -m1 versionName
timeout 120 "$ADB" install -r -g "$APK" || exit 1
"$ADB" logcat -c

FAIL=0
alive() { timeout 15 "$ADB" shell pidof "$PKG" >/dev/null 2>&1; }
check() {
  # pidof sahaja tidak cukup: sistem boleh memulakan semula proses selepas ranap.
  if timeout 15 "$ADB" logcat -d -b crash 2>/dev/null | grep -q "Process: $PKG"; then
    echo "RANAP: $1"; FAIL=1
  elif alive; then echo "OK: $1"; else echo "RANAP: $1"; FAIL=1; fi
}

echo "== buka pertama"
timeout 60 "$ADB" shell am start -W -n "$PKG/.BrowserActivity"
# Tunggu muat turun senarai dan binaan penapis selepasnya (had ~150 s).
for i in $(seq 30); do
  sleep 5
  alive || break
  L="$("$ADB" logcat -d -s CusBrowser 2>/dev/null)"
  if echo "$L" | grep -q "muat turun senarai"; then
    n=$(echo "$L" | grep -c "penapis (\(rust\|java\)):")
    [ "$n" -ge 2 ] && { sleep 5; break; }
  fi
done
check "buka pertama + muat turun senarai"
# pustaka mesti dimuat dari dalam APK (bukan jatuh ke sandaran Java secara senyap)
if "$ADB" logcat -d -s CusBrowser 2>/dev/null | grep -q "penapis (rust):"; then echo "OK: enjin penapis Rust"; else echo "GAGAL: enjin Rust tidak dimuat"; FAIL=1; fi

echo "== buka semula (keadaan tersimpan)"
"$ADB" shell am force-stop "$PKG"
timeout 60 "$ADB" shell am start -W -n "$PKG/.BrowserActivity"
sleep 20
check "buka semula"

echo "== buka URL"
timeout 60 "$ADB" shell am start -W -a android.intent.action.VIEW -d https://example.com "$PKG"
sleep 25
check "buka URL"

echo "== UI: menu, Perisai, tab, penyamaran, sejarah (potret + landskap)"
# ketik nod mengikut content-desc atau teks (uiautomator dump)
tap() {
  timeout 30 "$ADB" shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  timeout 20 "$ADB" pull /sdcard/ui.xml /tmp/ui.xml >/dev/null 2>&1 || return 1
  local xy
  xy=$(python3 -I - "$1" <<'PY'
import re, sys
want = sys.argv[1]
nodes = [n.group(0) for n in re.finditer(r'<node [^>]*>', open('/tmp/ui.xml', encoding='utf-8').read())]
# content-desc dahulu (butang), kemudian teks: label yang sama boleh muncul sebagai teks biasa
hit = next((x for x in nodes if f'content-desc="{want}"' in x), None) or next((x for x in nodes if f'text="{want}"' in x), None)
if hit:
    b = list(map(int, re.findall(r'\d+', re.search(r'bounds="([^"]+)"', hit).group(1))))
    print((b[0] + b[2]) // 2, (b[1] + b[3]) // 2)
PY
)
  [ -n "$xy" ] || { echo "tiada nod: $1"; return 1; }
  "$ADB" shell input tap $xy; sleep 2
}
seen() { timeout 30 "$ADB" shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; "$ADB" shell cat /sdcard/ui.xml | grep -q "$1"; }
ui_round() {
  local tag="$1"
  tap "Menu" && { seen "History" && seen "Translate" && echo "OK: menu ($tag)" || { echo "GAGAL: menu ($tag)"; FAIL=1; }; }
  "$ADB" shell input keyevent BACK; sleep 1
  tap "Shield" && { seen "Shield on\|Shield off" && echo "OK: Perisai ($tag)" || { echo "GAGAL: Perisai ($tag)"; FAIL=1; }; }
  "$ADB" shell input keyevent BACK; sleep 1
  tap "Tabs" && { seen "New tab" && echo "OK: grid tab ($tag)" || { echo "GAGAL: grid tab ($tag)"; FAIL=1; }; }
  "$ADB" shell input keyevent BACK; sleep 1
  check "UI $tag"
}
"$ADB" shell settings put system accelerometer_rotation 0
"$ADB" shell settings put system user_rotation 0; sleep 3
ui_round potret
# tab penyamaran: grid tab -> cip Penyamaran -> FAB
tap "Tabs" && tap "Incognito" && tap "New incognito tab" && sleep 5
if seen "Incognito tab"; then echo "OK: tab penyamaran"; else echo "MAKLUMAN: tab penyamaran tidak dibuka (WebView tanpa MULTI_PROFILE?)"; fi
check "penyamaran"
timeout 60 "$ADB" shell am start -W -a android.intent.action.VIEW -d https://example.com "$PKG"; sleep 15
tap "Menu" && tap "History" && sleep 3 && { seen "example" && echo "OK: sejarah" || { echo "GAGAL: sejarah kosong"; FAIL=1; }; }
"$ADB" shell input keyevent BACK; sleep 2
check "sejarah"
"$ADB" shell settings put system user_rotation 1; sleep 5
ui_round landskap
"$ADB" shell settings put system user_rotation 0; sleep 3
check "putar semula"

echo "== penyekat iklan: permintaan disekat mesti GAGAL (bukan 200 kosong)"
# Laman setempat cuba muat iklan dari hos dalam senarai benih + satu kawalan yang tidak disekat,
# kemudian hantar keputusan ke pelayan ini (laluan /r). Dengan respons "200 kosong" lama, script
# onload dan fetch selesai, jadi ujian penyekat iklan menganggap iklan dimuat.
rm -f /tmp/adres.txt
cat > /tmp/adsrv.py <<'PY'
import http.server, urllib.parse
PAGE = b"""<!doctype html><html><body><p id=s>adtest</p><script>
var R={},n=0;
function done(k,v){R[k]=v;if(++n==5)fetch('/r?'+encodeURIComponent(JSON.stringify(R)));}
function tag(k,t,u){var e=document.createElement(t);e.onload=function(){done(k,'loaded')};e.onerror=function(){done(k,'blocked')};e.src=u;document.body.appendChild(e);}
tag('script','script','https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js');
tag('img','img','https://googleads.g.doubleclick.net/pagead/viewthroughconversion/1/?guid=ON&script=0');
fetch('https://securepubads.g.doubleclick.net/tag/js/gpt.js',{mode:'no-cors'}).then(function(){done('fetch','loaded')},function(){done('fetch','blocked')});
var x=new XMLHttpRequest();x.onload=function(){done('xhr','loaded:'+x.status)};x.onerror=function(){done('xhr','blocked')};x.open('GET','/ping');x.send();
fetch('https://www.example.com/',{mode:'no-cors'}).then(function(){done('control','loaded')},function(){done('control','blocked')});
</script></body></html>"""
class H(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_GET(self):
        if self.path.startswith('/r?'):
            open('/tmp/adres.txt', 'w').write(urllib.parse.unquote(self.path[3:]))
            body = b'ok'
        else:
            body = PAGE
        self.send_response(200); self.send_header('Content-Type', 'text/html'); self.send_header('Content-Length', str(len(body)))
        self.end_headers(); self.wfile.write(body)
http.server.ThreadingHTTPServer(('0.0.0.0', 8767), H).serve_forever()
PY
python3 /tmp/adsrv.py & ADSRV=$!
sleep 1
timeout 60 "$ADB" shell am start -W -a android.intent.action.VIEW -d http://10.0.2.2:8767/adtest.html "$PKG"
for i in $(seq 30); do sleep 1; [ -s /tmp/adres.txt ] && break; done
kill $ADSRV 2>/dev/null
if [ -s /tmp/adres.txt ]; then
  echo "keputusan: $(cat /tmp/adres.txt)"
  python3 -I - /tmp/adres.txt <<'PY' || FAIL=1
import json, sys
r = json.load(open(sys.argv[1]))
bad = [k for k in ('script', 'img', 'fetch') if r.get(k) != 'blocked']
if r.get('control') != 'loaded':
    print('AMARAN: kawalan tidak dimuat (tiada rangkaian?), ujian sekatan tidak bermakna')
elif bad:
    print('GAGAL: tidak disekat sebagai ralat: ' + ', '.join(bad)); sys.exit(1)
else:
    print('OK: script/img/fetch iklan gagal, kawalan dimuat')
PY
else
  echo "GAGAL: laman ujian iklan tidak melapor"; FAIL=1
fi
check "penyekat iklan"

echo "== muat turun: pemberitahuan semasa + akhir"
# Pelayan Range setempat (emulator: 10.0.2.2), ~1 MB/s setiap sambungan supaya muat turun sempat dilihat.
head -c 40000000 /dev/urandom > /tmp/dltest.bin
cat > /tmp/dlsrv.py <<'PY'
import http.server, re, sys, time
data = open('/tmp/dltest.bin', 'rb').read()
class H(http.server.BaseHTTPRequestHandler):
    protocol_version = 'HTTP/1.1'
    def log_message(self, *a): pass
    def do_GET(self):
        r = self.headers.get('Range'); a, b, code = 0, len(data) - 1, 200
        if r:
            m = re.match(r'bytes=(\d+)-(\d*)', r); a = int(m.group(1)); b = int(m.group(2)) if m.group(2) else b; code = 206
        body = data[a:b + 1]
        self.send_response(code)
        self.send_header('Content-Type', 'application/octet-stream')
        self.send_header('Content-Disposition', 'attachment; filename="dltest.bin"')
        self.send_header('Content-Length', str(len(body)))
        if code == 206: self.send_header('Content-Range', f'bytes {a}-{b}/{len(data)}')
        self.end_headers()
        try:
            for i in range(0, len(body), 65536):
                self.wfile.write(body[i:i + 65536]); time.sleep(65536 / 1e6)
        except Exception: pass
http.server.ThreadingHTTPServer(('0.0.0.0', 8766), H).serve_forever()
PY
python3 /tmp/dlsrv.py & SRV=$!
sleep 1
notes() { timeout 20 "$ADB" shell dumpsys notification --noredact 2>/dev/null | tr -d '\r'; }
timeout 60 "$ADB" shell am start -W -a android.intent.action.VIEW -d http://10.0.2.2:8766/dltest.bin "$PKG"
# muat turun kini perlu disahkan dalam dialog
asked=0
for i in $(seq 8); do
  sleep 2
  if seen "Download this file?"; then asked=1; tap "Download"; break; fi
done
if [ $asked = 1 ]; then echo "OK: dialog pengesahan muat turun"; else echo "GAGAL: tiada dialog pengesahan muat turun"; FAIL=1; fi
running=0
for i in $(seq 20); do
  sleep 1
  N="$(notes | grep -A40 "pkg=$PKG" | grep "android.title=" || true)"
  if echo "$N" | grep -q "% · dltest.bin"; then running=1; echo "semasa: $(echo "$N" | head -1)"; break; fi
done
if [ $running = 1 ]; then echo "OK: pemberitahuan semasa muat turun"; else echo "GAGAL: tiada pemberitahuan semasa muat turun"; FAIL=1; fi
done_ok=0
for i in $(seq 60); do
  sleep 2
  N="$(notes | grep -A40 "pkg=$PKG" | grep "android.title=" || true)"
  if echo "$N" | grep -q "Downloaded dltest.bin"; then done_ok=1; echo "akhir: $(echo "$N" | grep -m1 Downloaded)"; break; fi
done
if [ $done_ok = 1 ]; then echo "OK: pemberitahuan siap"; else echo "GAGAL: tiada pemberitahuan siap"; notes | grep -A40 "pkg=$PKG" | head -60; FAIL=1; fi
if notes | grep -A40 "pkg=$PKG" | grep -q "All downloads finished"; then echo "GAGAL: teks lama masih ada"; FAIL=1; fi
kill $SRV 2>/dev/null
check "muat turun"

echo "== log CusBrowser"
"$ADB" logcat -d -s CusBrowser:V AndroidRuntime:V | tail -200
echo "== log ranap"
"$ADB" logcat -d -b crash | tail -200
"$ADB" emu kill >/dev/null 2>&1 || true
exit $FAIL
