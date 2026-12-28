# Dijalankan dengan `source` selepas emulator.sh: dex kaca yang sama seperti dalam ROM (cusrom-launcher.dex dan
# cusrom-appglass.dex) dimuat dalam app tiruan dan piksel yang dipapar diperiksa. Guna: uji_kaca <folder app> <folder dex>
uji_kaca() {
  local H="$1/uji-kaca" X="$2" T=/tmp/ujikaca U=ujian.kaca JAR BT L
  JAR=$(ls -d "$SDK"/platforms/android-* | sort -V | tail -1)/android.jar; BT=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)
  rm -rf /tmp/ujikaca; mkdir -p $T/cls $T/gen
  "$BT/aapt2" compile --dir "$H/res" -o $T/res.zip && "$BT/aapt2" link -I "$JAR" --manifest "$H/AndroidManifest.xml" --java $T/gen -o $T/a.apk $T/res.zip &&
    javac -nowarn --release 17 -cp "$JAR" -d $T/cls $(find "$H/src" $T/gen -name '*.java') &&
    "$BT/d8" --min-api 33 --lib "$JAR" --output $T $(find $T/cls -name '*.class') &&
    cp "$X/cusrom-launcher.dex" $T/classes2.dex && cp "$X/cusrom-appglass.dex" $T/classes3.dex &&
    (cd $T && zip -q a.apk classes.dex classes2.dex classes3.dex && "$BT/zipalign" -f 4 a.apk b.apk &&
      keytool -genkeypair -keystore k.jks -storepass ujian123 -alias u -keyalg RSA -dname CN=ujian >/dev/null 2>&1 &&
      "$BT/apksigner" sign --ks k.jks --ks-pass pass:ujian123 b.apk) &&
    timeout 60 "$ADB" install -r $T/b.apk || { echo "GAGAL: app uji kaca tidak dibina"; return 1; }
  adb logcat -c
  uji() {   # nama gambar, bilangan LULUS, komponen dan hujah
    local g=$1 n=$2 i; shift 2
    sh am force-stop $U; adb logcat -c; sh am start -W -n "$@" >/dev/null 2>&1
    for i in $(seq 12); do [ "$(adb logcat -d -s UjiKaca | grep -c "LULUS\|GAGAL")" -ge $n ] && break; sleep 1; done
    L=$(adb logcat -d -s UjiKaca CusRomGlass AndroidRuntime); echo "$L" | grep -v "^---" | cut -c1-200 | head -30
    gambar "$g"
    [ "$(echo "$L" | grep -c LULUS)" -ge $n ] && ! echo "$L" | grep -q "GAGAL\|FATAL\|W CusRomGlass" || { echo "GAGAL: uji kaca $g"; return 1; }
  }
  local R=0
  uji kaca_laci 3 $U/.LaciView || R=1
  sh cmd uimode night yes; sleep 2; uji kaca_laci_gelap 3 $U/.LaciView || R=1
  sh cmd uimode night no; sh settings put system user_rotation 1; sleep 3; uji kaca_laci_landskap 3 $U/.LaciView || R=1
  sh settings put system user_rotation 0; sleep 2
  # tiga permulaan tadi semuanya dimatikan sebelum 20 saat, sama seperti launcher yang ranap: kali keempat tanpa kaca
  uji kaca_pelindung 3 $U/.LaciView --ez kaca false || R=1
  sleep 1; sh rm -f /data/data/$U/no_backup/kaca-cuba
  sh settings put global cusrom_glass 0; uji kaca_dimatikan 3 $U/.LaciView --ez kaca false || R=1
  sh settings put global cusrom_glass 1
  # hidup lebih 20 saat: kiraan dibuang
  uji kaca_semula 3 $U/.LaciView || R=1; sleep 16
  sh ls /data/data/$U/no_backup/ | grep -q kaca-cuba && { echo "GAGAL: kiraan percubaan tidak dibuang"; R=1; }
  uji kaca_galeri 1 $U/.Galeri || R=1
  adb uninstall $U >/dev/null
  return $R
}
