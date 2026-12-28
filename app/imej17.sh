# `source app/imej17.sh`: tetapkan EMU_IMG kepada imej emulator Android 17 (asas ROM) dan EMU_OPT untuk menampal app sistem.
# Imej "default" sahaja: SystemUI dan launcher dalam google_apis dikaburkan. `imej_lain` mengulang ujian dengan versi 17 seterusnya.
SM="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"
IMEJ_SENARAI="$("$SM" --list 2>/dev/null | grep -oE "system-images;android-3[7-9][0-9.]*;default;x86_64" | sort -Vu)"
IMEJ_KE="${IMEJ_KE:-1}"; EMU_IMG="$(sed -n "${IMEJ_KE}p" <<<"$IMEJ_SENARAI")"
[ -n "$EMU_IMG" ] || { echo "tiada lagi imej Android 17 (cubaan $IMEJ_KE):" $IMEJ_SENARAI; exit 1; }
# Pemeta grafik imej 17 ranap jika hos tidak menawarkan hasReadColorBufferDma, dan menarik seluruh sistem setiap kali skrin dibaca.
# Hos (gfxstream) menawarkannya hanya bila dua ciri di bawah hidup serentak. Pilihan lain dicuba jika tangkapan skrin masih gagal.
GRAFIK=("-feature GLDirectMem,HasSharedSlotsHostMemoryAllocator" "-feature GLDirectMem,HasSharedSlotsHostMemoryAllocator,GLDMA,GLDMA2" "-gpu guest" "-gpu swangle_indirect -feature GLDirectMem,HasSharedSlotsHostMemoryAllocator")
GRAFIK_KE="${GRAFIK_KE:-0}"
export EMU_IMG EMU_OPT="-writable-system -partition-size 6144 ${GRAFIK[$GRAFIK_KE]}"; echo "grafik: ${GRAFIK[$GRAFIK_KE]}"; echo "guna $EMU_IMG"
imej_lain() {
  [ -n "$(sed -n "$((IMEJ_KE + 1))p" <<<"$IMEJ_SENARAI")" ] || return 1
  echo "cuba imej seterusnya"; IMEJ_KE=$((IMEJ_KE + 1)) mula_lagi
}
mula_lagi() {
  "$ADB" emu kill >/dev/null 2>&1; sleep 8; kill -9 "$EMU" 2>/dev/null; "$ADB" kill-server
  export IMEJ_KE GRAFIK_KE; exec bash "$0" "${ARG17[@]}"
}
# dipanggil selepas imej dipilih: skrin mesti boleh dibaca, jika tidak hidupkan semula dengan pilihan grafik seterusnya
uji_grafik() {
  sleep 5; adb exec-out "screencap -p 2>/dev/null" > /tmp/s.png; png && { echo "grafik baik: ${GRAFIK[$GRAFIK_KE]}"; return; }
  echo "skrin tidak boleh dibaca dengan: ${GRAFIK[$GRAFIK_KE]}"
  [ $((GRAFIK_KE + 1)) -lt ${#GRAFIK[@]} ] || { echo "tiada pilihan grafik lagi"; exit 1; }
  GRAFIK_KE=$((GRAFIK_KE + 1)); mula_lagi
}
# kelas berkaitan yang ada dalam app emulator, untuk melog kenapa ia tidak sepadan: kelas_ada <apk> <regex>
kelas_ada() {
  python3 - "$1" "$2" <<'PY'
import re, sys, zipfile
z = zipfile.ZipFile(sys.argv[1]); d = b''.join(z.read(n) for n in z.namelist() if n.endswith('.dex'))
k = sorted({x.decode() for x in re.findall(rb'L[\w/$]*(?:' + sys.argv[2].encode() + rb')[\w$]*;', d)})
print(len(d) >> 20, 'MB dex; kelas:', *k[:30])
PY
}
# ranap grafik emulator (bukan app): bilangan sejak log dibersihkan
ranap_grafik() { "$ADB" logcat -d -b crash | grep -c "Abort message.*hasReadColorBufferDma"; }
lapor_ranap() { echo "ranap grafik emulator: $(ranap_grafik)"; "$ADB" logcat -d -b crash | grep -E " DEBUG .*(Abort message|>>>)|FATAL EXCEPTION IN SYSTEM" | cut -c1-220 | head -12; }
