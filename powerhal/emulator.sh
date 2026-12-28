#!/usr/bin/env bash
# Jalankan HAL sebagai IPower/default sebenar dalam emulator (CI sahaja), mulakan semula seluruh
# framework di atasnya, kemudian pandu melalui system_server, SurfaceFlinger dan klien ADPF.
#
# Tidak diuji di sini: polisi SELinux lancelot (emulator dijalankan permissive), kernel 4.19,
# nod sysfs sebenar, binari arm64, dan permulaan melalui init (HAL dijalankan root, --no-wait).
# Guna: powerhal/emulator.sh <folder binari x86_64>
set -uo pipefail
BIN="$1"; HERE="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_HOME:?}"; TOOLS="$SDK/cmdline-tools/latest/bin"; ADB="$SDK/platform-tools/adb"
export ANDROID_AVD_HOME="$HOME/avd"; mkdir -p "$ANDROID_AVD_HOME"
T=/data/local/tmp/hal; NAME=android.hardware.power.IPower/default

yes | "$TOOLS/sdkmanager" --licenses >/dev/null 2>&1
IMG="${IMG:-$("$TOOLS/sdkmanager" --list 2>/dev/null | grep -oE 'system-images;android-[0-9.]+;google_apis(_ps16k)?;x86_64' | sort -t- -k3 -uV | tail -1)}"
echo "imej: $IMG"
"$TOOLS/sdkmanager" emulator platform-tools "$IMG" >/tmp/sdk.log 2>&1 || { tail -5 /tmp/sdk.log; exit 1; }
echo no | "$TOOLS/avdmanager" create avd -n hal -k "$IMG" -d pixel_5 --force || exit 1
"$SDK/emulator/emulator" -avd hal -no-window -no-audio -no-boot-anim -no-snapshot -feature GLDirectMem,HasSharedSlotsHostMemoryAllocator \
    -gpu swiftshader_indirect -camera-back none -camera-front none -accel on >/tmp/emu.log 2>&1 &
EMU=$!
sh() { timeout "${W:-30}" "$ADB" shell "$@" 2>&1 | tr -d '\r'; }
boot() {
  for i in $(seq 100); do
    kill -0 $EMU 2>/dev/null || break
    [ "$(W=10 sh getprop sys.boot_completed)" = 1 ] && { echo "$1 selepas ~$((i * 3)) s"; return 0; }
    sleep 3
  done
  echo "GAGAL: $1"; tail -30 /tmp/emu.log; sh logcat -d -t 300; return 1
}
FAIL=0
ok() { if [ "$1" = 0 ]; then echo "OK: $2"; else echo "GAGAL: $2"; FAIL=1; fi; }
dump() { sh dumpsys $NAME; }
has() { grep -qE "$1" <<<"$D"; ok $? "$2"; }

boot "boot asal" || exit 1
echo "API $(sh getprop ro.build.version.sdk), $(sh uname -r)"
"$ADB" root; sleep 3; "$ADB" wait-for-device; sh setenforce 0
sh mkdir -p $T/n
"$ADB" push "$BIN/cusrom-power-service" "$BIN/adpf-client" $T/ >/dev/null; sh chmod 755 $T/cusrom-power-service $T/adpf-client

# Konfigurasi lancelot sebenar; hanya laluan nod dialihkan ke fail biasa
python3 - "$HERE/powerhint-lancelot.json" /tmp/ujian.json /tmp/nod.sh $T/n <<'P'
import json, sys
c = json.load(open(sys.argv[1])); mk = []
for i, n in enumerate(c["Nodes"]):
    if n.get("Type") == "Property":
        n["Path"] = f"debug.cusrom.hal{i}"
    else:
        n["Path"] = f"{sys.argv[4]}/{n['Name']}"; mk.append(f"echo asal > {n['Path']}")
n = next(n for n in c["Nodes"] if n["Name"] == "CPUBigClusterMinFreq")  # Values[0] bukan nilai lalainya
c["Actions"].append({"PowerHint": "UJIAN_EXT", "Node": n["Name"], "Value": n["Values"][0], "Duration": 0})
json.dump(c, open(sys.argv[2], "w")); open(sys.argv[3], "w").write("\n".join(mk) + "\n")
P
"$ADB" push /tmp/ujian.json /tmp/nod.sh $T/ >/dev/null; sh sh $T/nod.sh
sh "echo active > $T/idle"  # lancelot ada nod idle_state sebenar

# Pandu framework dan kira ranap sistem. Dijalankan dengan HAL asal dahulu (kawalan) supaya
# ranap emulator sendiri tidak disalahkan pada HAL Rust, atau sebaliknya.
CRASH='>>> (/system/bin/surfaceflinger|system_server|.*power.*) <<<'
drive() {
  sleep 10
  sh input keyevent KEYCODE_WAKEUP; sh wm dismiss-keyguard
  W=60 sh am start -W -a android.settings.SETTINGS | tail -4
  for y in 1500 900 1500 900; do sh input swipe 500 $y 500 700 200; done
  sh input tap 500 1200; sleep 15
  ranap "$1"
}
ranap() {
  sh logcat -d -b crash >"/tmp/ranap-$1"
  N="$(grep -cE "$CRASH" "/tmp/ranap-$1")"
  # Setiap ranap mesti ranap grafik emulator yang diketahui; bilangan sama sahaja tidak cukup
  LAIN=$((N - $(grep -c "Abort message.*hasReadColorBufferDma" "/tmp/ranap-$1")))
  echo "ranap sistem ($1): $N, selain hasReadColorBufferDma: $LAIN"; grep -E "Abort message|$CRASH" "/tmp/ranap-$1" | cut -c1-300 | sort -k6 -u | head
}
# SurfaceFlinger juga guna sesi ADPF melalui FMQ
restart() { sh setprop debug.sf.enable_adpf_cpu_hint true; sh setprop sys.boot_completed 0; sh stop; sleep 2; }

echo "== kawalan: HAL asal"
OLD="$(sh getprop | grep -oE 'init\.svc\.[^]]*power[^]]*' | sed 's/init\.svc\.//' | grep -v stats | sort -u)"
echo "servis kuasa imej ini: $OLD"
restart; sh logcat -b all -c; sh start
boot "boot semula dengan HAL asal" || exit 1
drive asal; ASAL=$LAIN

echo "== ganti HAL dan mulakan semula framework"
restart; for s in $OLD; do sh setprop ctl.stop "$s"; done
sleep 1
sh service check $NAME
"$ADB" shell "nohup setsid $T/cusrom-power-service --config $T/ujian.json --idle $T/idle --no-wait >$T/log 2>&1 </dev/null &"
sleep 2; sh cat $T/log
PID="$(sh pidof cusrom-power-service)"; [ -n "$PID" ]; ok $? "HAL hidup (pid $PID)"
sh logcat -b all -c; sh start
boot "boot dengan HAL Rust" || exit 1
# Diperiksa sebelum "drive": SurfaceFlinger emulator ranap sendiri tidak lama selepas itu
for i in $(seq 20); do D="$(dump)"; grep -qE '^sesi [0-9]+ .* tag 1 .* laporan [1-9]' <<<"$D" && break; sleep 0.5; done
echo "$D"
has '^sesi [0-9]+ .* tag 1 .* laporan [1-9]' "sesi SurfaceFlinger melapor"
has '^idle_state: true' "laluan idle_state dipakai"
has '^cusrom-powerhal \(Rust\)' "IPower/default ialah HAL ini"
sh service call $NAME 16777215; sh dumpsys performance_hint | head -20

echo "== hint daripada framework"
drive rust; RUST=$LAIN
D="$(dump)"; echo "$D"
has '^hint INTERACTION x' "boost sentuh sampai"
has '^hint LAUNCH x' "mod LAUNCH sampai"
sh "grep -H . $T/n/*"

echo "== klien ADPF"
# Ranap grafik emulator memulakan semula system_server; ulang hanya jika itu benar-benar berlaku
for i in 1 2 3 4 5 6 7; do
  S="$(sh pidof system_server)"; C="$(W=60 sh su 2000 $T/adpf-client adpf)"; echo "$C"
  [ -n "$S" ] && [ "$(sh pidof system_server)" = "$S" ] && break
  echo "system_server ($S) berganti semasa ujian, cuba semula"; sleep 25
done
grep -q "klien selesai" <<<"$C"; ok $? "API ADPF tanpa ralat"
[ "$(sed -n 's/^uclamp.min \([0-9]*\)$/\1/p' <<<"$C")" -gt 200 ] 2>/dev/null; ok $? "uclamp.min thread naik"
grep -q "uclamp.min selepas tutup 0" <<<"$C"; ok $? "uclamp dilepaskan selepas sesi ditutup"
D="$(dump)"; echo "$D"
R="$(sed -n 's/^sesi dibuat .*laporan binder \([0-9]*\) fmq \([0-9]*\)$/\1 \2/p' <<<"$D")"; echo "laporan (binder fmq): $R"
[ "$(( ${R/ /+} ))" -gt 5 ] 2>/dev/null; ok $? "laporan masa kerja sampai ke HAL"
[ "${R#* }" -gt 0 ] 2>/dev/null; ok $? "laporan melalui FMQ"

echo "== klien dibunuh, sesinya mesti hilang"
for i in 1 2 3 4 5; do
  S="$(sh pidof system_server)"; "$ADB" shell "su 2000 $T/adpf-client adpf 60 >/dev/null 2>&1 &"; sleep 5
  D="$(dump)"; grep -q 'uid 2000 ' <<<"$D" && break
  [ -n "$S" ] && [ "$(sh pidof system_server)" = "$S" ] && break
  echo "system_server ($S) berganti semasa ujian, cuba semula"; sleep 25
done
has 'uid 2000 ' "sesi klien hidup"
sh pkill -9 adpf-client; sleep 5
D="$(dump)"; ! grep -q 'uid 2000 ' <<<"$D"; ok $? "sesi klien mati dibuang"

echo "== IPowerExt"
C="$(sh $T/adpf-client ext)"; echo "$C"; grep -q "klien selesai" <<<"$C"; ok $? "IPowerExt"
D="$(dump)"; has '^hint UJIAN_EXT x2' "mod dan boost IPowerExt dilaksana"
V="$(python3 -c 'import json; print(next(n for n in json.load(open("/tmp/ujian.json"))["Nodes"] if n["Name"] == "CPUBigClusterMinFreq")["Values"][0])')"
[ "$(sh cat $T/n/CPUBigClusterMinFreq)" = "$V" ]; ok $? "nod ditulis ($V)"

[ "$(sh pidof cusrom-power-service)" = "$PID" ]; ok $? "HAL tidak pernah ranap"
ranap akhir  # seluruh larian dengan HAL Rust, bukan drive sahaja
[ "$RUST" = 0 ] && [ "$LAIN" = 0 ]; ok $? "tiada ranap sistem selain ranap grafik emulator (kawalan: $ASAL)"
sh logcat -d -s cusrom-powerhal | tail -5; sh cat $T/log | tail -5
"$ADB" emu kill >/dev/null 2>&1
exit $FAIL
