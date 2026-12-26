#!/system/bin/sh
# Ukur kuasa GPU pada phone (perlu adb root). Kira-kira 90 saat, USB dicabut, skrin hidup.
# Skrol automatik yang sama diulang dengan tiga tetapan, urutan A B C C B A supaya kesan
# suhu saling menolak:
#   A  tetapan sekarang
#   B  bila beban tinggi GPU naik 4 tangga setiap kali, bukan terus ke maksimum
#   C  siling GPU kira-kira 716 MHz
# Semua tetapan dipulihkan pada akhir, atau bila skrip dihentikan. Reboot pun memulihkannya.
# R ialah awalan laluan untuk ujian pada komputer; kosong pada phone.
R=${R:-}
SAAT=${SAAT:-10}
H=$R/sys/kernel/ged/hal
B=$R/sys/class/power_supply/battery
O=$R/data/local/tmp/ukur-gpu
FASA="A B C C B A"

gagal() { echo "GAGAL: $1" | tee "$O.txt"; exit 1; }
baca() { v=; read -r v < "$1" 2>/dev/null; echo "$v"; }

for f in "$H/current_freqency" "$H/gpu_utilization" "$H/custom_boost_gpu_freq" \
         "$H/custom_upbound_gpu_freq" "$H/loading_base_dvfs_step" "$B/current_now" "$B/status" \
         "$R/proc/gpufreq/gpufreq_opp_dump"; do
    [ -r "$f" ] || gagal "tak boleh baca $f (adb root dah dibuat?)"
done
[ -w "$H/loading_base_dvfs_step" ] || gagal "tiada akses tulis (adb root dah dibuat?)"

STEP0=$(baca "$H/loading_base_dvfs_step")
ATAS0=$(baca "$H/custom_upbound_gpu_freq")
case "$STEP0$ATAS0" in ''|*[!0-9]*) gagal "nilai asal pelik: '$STEP0' '$ATAS0'";; esac
SILING=$(sed -n 's/^\[\([0-9]*\)\] freq = \([0-9]*\),.*/\1 \2/p' "$R/proc/gpufreq/gpufreq_opp_dump" |
         awk '$2 <= 720000 { print $1; exit }')
[ -n "$SILING" ] || gagal "jadual frekuensi GPU tak difahami"

SKROL=
pulih() {
    echo "$STEP0" > "$H/loading_base_dvfs_step"
    echo "$ATAS0" > "$H/custom_upbound_gpu_freq"
}
tamat() { [ -n "$SKROL" ] && kill "$SKROL" 2>/dev/null; pulih; }
trap tamat EXIT
trap 'exit 1' INT TERM HUP

echo "Cabut kabel USB sekarang, biar skrin hidup dan jangan sentuh."
n=0
while [ "$(baca "$B/status")" != Discharging ]; do
    n=$((n + 1)); [ $n -gt 90 ] && gagal "kabel tak dicabut dalam 90 saat"
    sleep 1
done
sleep 3
dumpsys power | grep -q 'mWakefulness=Awake' || gagal "skrin mati"

set -- $(wm size | tail -n 1 | tr -dc '0-9x' | tr x ' ')
X=$(($1 / 2)); Y1=$(($2 * 3 / 4)); Y2=$(($2 / 4))
am start -a android.settings.SETTINGS >/dev/null 2>&1
sleep 2
skrol() {
    while :; do
        input swipe $X $Y1 $X $Y2 250
        input swipe $X $Y1 $X $Y2 250
        input swipe $X $Y2 $X $Y1 250
        input swipe $X $Y2 $X $Y1 250
    done
}
skrol & SKROL=$!

: > "$O.csv"; : > "$O.frame"
g=0
for f in $FASA; do
    g=$((g + 1))
    pulih
    case $f in
        B) echo 4 > "$H/loading_base_dvfs_step";;
        C) echo "$SILING" > "$H/custom_upbound_gpu_freq";;
    esac
    dumpsys gfxinfo com.android.settings reset >/dev/null 2>&1
    sleep 1
    akhir=$(($(date +%s) + SAAT))
    while [ "$(date +%s)" -lt $akhir ]; do
        read -r i k < "$H/current_freqency"
        read -r beban _ < "$H/gpu_utilization"
        read -r lantai < "$H/custom_boost_gpu_freq"
        read -r arus < "$B/current_now"
        echo "$f,$g,$i,$k,$beban,$lantai,$arus" >> "$O.csv"
        sleep 0.1
    done
    dumpsys gfxinfo com.android.settings 2>/dev/null |
        sed -n "s/^Total frames rendered: \([0-9]*\).*/$f jumlah \1/p;s/^Janky frames: \([0-9]*\).*/$f lambat \1/p" >> "$O.frame"
done
tamat; SKROL=

{
    echo "Siling C: indeks $SILING. Nilai asal: step=$STEP0 siling=$ATAS0. Status akhir: $(baca "$B/status")"
    awk '
        FILENAME == ARGV[1] { if (match($0, /gpufreq_power = [0-9]+/)) {
            p = substr($0, RSTART + 16) + 0; split($0, a, /[][]/); mw[a[2] + 0] = p } next }
        FILENAME == ARGV[2] { fr[$1 "," $2] += $3; next }
        { split($0, c, ","); f = c[1]; n[f]++; mhz[f] += c[4] / 1000; b[f] += c[5]
          w[f] += mw[c[3] + 0] * c[5] / 100
          if (c[3] + 0 == 0) atas[f]++
          if (c[6] + 0 == 0) lt[f]++
          x = c[7] + 0; if (x < 0) x = -x; ma[f] += x / 1000 }
        END { for (j = 1; j <= 3; j++) { f = substr("ABC", j, 1); if (!n[f]) continue
            printf "%s: sampel %d | GPU purata %.0f MHz | di frekuensi maksimum %.0f%% | lantai maksimum aktif %.0f%% | beban %.0f%% | anggaran GPU %.0f mW | bateri %.0f mA | frame lambat %d/%d\n",
                f, n[f], mhz[f]/n[f], 100*atas[f]/n[f], 100*lt[f]/n[f], b[f]/n[f], w[f]/n[f], ma[f]/n[f], fr[f ",lambat"], fr[f ",jumlah"] } }
    ' "$R/proc/gpufreq/gpufreq_opp_dump" "$O.frame" "$O.csv"
    echo "--- voltan sebenar cip"
    cat "$R/proc/gpufreq/gpufreq_opp_dump"
} > "$O.txt"
rm -f "$O.frame"
cat "$O.txt"
