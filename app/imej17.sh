# `source app/imej17.sh`: tetapkan EMU_IMG kepada imej emulator Android 17 (asas ROM) dan EMU_OPT untuk menampal app sistem.
# Imej "default" sahaja: SystemUI dan launcher dalam google_apis dikaburkan. `imej_lain` mengulang ujian dengan versi 17 seterusnya.
SM="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"
IMEJ_SENARAI="$("$SM" --list 2>/dev/null | grep -oE "system-images;android-3[7-9][0-9.]*;default;x86_64" | sort -Vur)"
IMEJ_KE="${IMEJ_KE:-1}"; EMU_IMG="$(sed -n "${IMEJ_KE}p" <<<"$IMEJ_SENARAI")"
[ -n "$EMU_IMG" ] || { echo "tiada lagi imej Android 17 (cubaan $IMEJ_KE):" $IMEJ_SENARAI; exit 1; }
# SurfaceFlinger emulator ranap dalam RegionSampling (hasReadColorBufferDma) dan menarik seluruh sistem; ciri itu ditutup
export EMU_IMG EMU_OPT="-writable-system -partition-size 6144 -feature ${CIRI_MATI:--GLDirectMem}"; echo "guna $EMU_IMG"
imej_lain() {
  [ -n "$(sed -n "$((IMEJ_KE + 1))p" <<<"$IMEJ_SENARAI")" ] || return 1
  echo "cuba imej seterusnya"; "$ADB" emu kill >/dev/null 2>&1; sleep 8; kill -9 "$EMU" 2>/dev/null; "$ADB" kill-server
  IMEJ_KE=$((IMEJ_KE + 1)) exec bash "$0" "${ARG17[@]}"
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
