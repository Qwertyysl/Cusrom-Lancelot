# Emulator untuk ujian CI: `source app/emulator.sh` membut AVD dan menetapkan ADB serta EMU.
SDK="${ANDROID_HOME:?}"
BIN="$SDK/cmdline-tools/latest/bin"
IMG="${EMU_IMG:-system-images;android-35;google_apis;x86_64}"
ADB="$SDK/platform-tools/adb"
export ANDROID_AVD_HOME="$HOME/avd"
mkdir -p "$ANDROID_AVD_HOME"

yes | "$BIN/sdkmanager" --licenses >/dev/null 2>&1
"$BIN/sdkmanager" emulator platform-tools "$IMG" >/dev/null || exit 1
ls -l /dev/kvm
"$SDK/emulator/emulator" -accel-check || true
echo no | "$BIN/avdmanager" create avd -n smoke -k "$IMG" -d pixel_5 --force || exit 1
"$SDK/emulator/emulator" -avd smoke -no-window -no-audio -no-boot-anim -no-snapshot \
    -gpu swiftshader_indirect -camera-back none -camera-front none -accel on ${EMU_OPT:-} >/tmp/emu.log 2>&1 &
EMU=$!
booted=0
for i in $(seq 100); do
  kill -0 $EMU 2>/dev/null || break
  [ "$(timeout 10 "$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && { booted=1; break; }
  sleep 5
done
if [ $booted != 1 ]; then echo "emulator tidak boot"; tail -60 /tmp/emu.log; exit 1; fi
echo "boot selepas ~$((i * 5)) s"

# semua panggilan adb ada had masa: satu arahan tergantung tidak boleh menghabiskan masa seluruh ujian
adb() { timeout 40 "$ADB" "$@" || { [ $? = 124 ] && echo "LAMBAT: adb $*" | cut -c1-160 >&2; return 1; }; }
sh() { adb shell "$@"; }
# dialog "isn't responding" pada emulator yang perlahan menutup skrin ujian; ANR sebenar dilapor dalam lapor_ranap
sh settings put global hide_error_dialogs 1
pip install --quiet --break-system-packages pillow || true
# Program emulator sendiri kadang-kadang segfault (pelukis perisian). Hanya dalam kes itu seluruh ujian diulang, sekali.
HUJAH=("$@")
ulang() {
  echo "EMULATOR MATI selepas $SECONDS s"; tail -5 /tmp/emu.log
  [ -z "${ULANG:-}" ] || exit 1
  "$ADB" kill-server; ULANG=1 exec bash "$0" "${HUJAH[@]}"
}
# tangkap /tmp/s.png: biasa, kemudian dengan id paparan, kemudian dari konsol emulator (Android 37 mungkin menolak dua yang pertama)
png() { [ -s /tmp/s.png ] && head -c 4096 /tmp/s.png | grep -qa PNG; }
tangkap() {
  adb exec-out "screencap -p 2>/dev/null" > /tmp/s.png; png && return
  [ -n "${TANGKAP_LOG:-}" ] || { TANGKAP_LOG=1; echo "screencap gagal: $(head -c 300 /tmp/s.png | tr -cd '[:print:]') $(sh "screencap -p /data/local/tmp/s.png; ls -l /data/local/tmp/s.png" 2>&1 | head -5)"; }
  local d; d=$(sh "dumpsys SurfaceFlinger --display-id" 2>/dev/null | grep -oE "Display [0-9]+" | head -1 | cut -d' ' -f2)
  [ -n "$d" ] && { adb exec-out "screencap -d $d -p 2>/dev/null" > /tmp/s.png; png && return; }
  mkdir -p /tmp/konsol; find /tmp/konsol -name '*.png' -delete; "$ADB" emu screenrecord screenshot /tmp/konsol >/dev/null 2>&1; sleep 1
  find /tmp/konsol -name '*.png' -exec cp {} /tmp/s.png \; ; png
}
# Tangkapan skrin sebagai base64 (blok GAMBAR) kerana artifact tidak dapat dibuka dari semua tempat.
gambar() {
  kill -0 $EMU 2>/dev/null || ulang
  echo "[$SECONDS s] $1"
  tangkap || { sleep 3; kill -0 $EMU 2>/dev/null || ulang; tangkap; } || { echo "tiada gambar $1"; return 0; }
  python3 - "$1" <<'PY'
import base64, io, sys
from PIL import Image
# Android 37 menulis amaran "Multiple displays" sebelum PNG
d = open('/tmp/s.png', 'rb').read(); d = d[max(0, d.find(b'\x89PNG')):]
im = Image.open(io.BytesIO(d)).convert('RGB'); im.thumbnail((640, 640)); b = io.BytesIO(); im.save(b, 'JPEG', quality=62)
print('GAMBAR', sys.argv[1], base64.b64encode(b.getvalue()).decode())
PY
}
