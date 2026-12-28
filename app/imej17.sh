# `source app/imej17.sh`: tetapkan EMU_IMG kepada imej emulator Android 17 (asas ROM) dan EMU_OPT untuk menampal app sistem.
# Imej "default" sahaja: SystemUI dan launcher dalam google_apis dikaburkan. `imej_lain` mengulang ujian dengan versi 17 seterusnya.
SM="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"
L="$("$SM" --list 2>/dev/null | grep -oE "system-images;android-3[7-9][0-9.]*;default;x86_64" | sort -Vur)"
IMEJ_KE="${IMEJ_KE:-1}"; EMU_IMG="$(sed -n "${IMEJ_KE}p" <<<"$L")"
[ -n "$EMU_IMG" ] || { echo "tiada lagi imej Android 17 (cubaan $IMEJ_KE):" $L; exit 1; }
export EMU_IMG EMU_OPT="-writable-system -partition-size 6144"; echo "guna $EMU_IMG"
imej_lain() {
  [ -n "$(sed -n "$((IMEJ_KE + 1))p" <<<"$L")" ] || return 1
  echo "cuba imej seterusnya"; "$ADB" emu kill >/dev/null 2>&1; sleep 8; kill -9 "$EMU" 2>/dev/null; "$ADB" kill-server
  IMEJ_KE=$((IMEJ_KE + 1)) exec bash "$0" "${ARG17[@]}"
}
