# Emulator untuk ujian CI: `source app/emulator.sh` membut AVD dan menetapkan ADB serta EMU.
SDK="${ANDROID_HOME:?}"
BIN="$SDK/cmdline-tools/latest/bin"
IMG="system-images;android-35;google_apis;x86_64"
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
