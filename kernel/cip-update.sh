#!/usr/bin/env bash
# ProjectSiKucing: bawa kernel ke keluaran CIP 4.19 SLTS terkini (linux-4.19.y-st).
# Kernel LineageOS sudah menggabungkan CIP sehingga localversion-st (cth -st20). Skrip ini
# mengambil tampalan selepas tag itu dan menggunakannya satu demi satu:
#   - sudah ada (boleh diterbalikkan)  -> langkau
#   - boleh digunakan bersih            -> guna
#   - konflik                           -> langkau & catat (tak pernah separuh guna)
# Guna: cip-update.sh <folder-kernel>     Keluaran: <folder>/.cip-update.txt
set -uo pipefail
K="$(cd "$1" && pwd)"
CIP=https://gitlab.com/cip-project/cip-kernel/linux-cip.git
cur=$(tr -d ' \n-' < "$K/localversion-st" 2>/dev/null)          # cth st20
[ -z "$cur" ] && { echo "[cip] tiada localversion-st — langkau"; exit 0; }
n=${cur#st}; prev="v4.19-st$((n-1))"; base="v4.19-$cur"
latest=$(git ls-remote --tags "$CIP" | grep -o 'refs/tags/v4\.19-st[0-9]*$' | sed 's|refs/tags/||' | sort -V | tail -1)
echo "[cip] kernel: $cur  terkini: ${latest#v4.19-}"
[ "$latest" = "$base" ] && { echo "[cip] sudah terkini"; exit 0; }

W=$(mktemp -d)
git -C "$W" init -q
git -C "$W" fetch -q --shallow-exclude="$prev" "$CIP" "refs/tags/$latest:refs/tags/$latest" "refs/tags/$base:refs/tags/$base" || { echo "[cip] gagal ambil — langkau"; exit 0; }
git -C "$W" format-patch -q -o "$W/p" --no-merges "$base..$latest"
ok=0; have=0; bad=0
mkdir -p "$K/.cip-applied"
for p in "$W"/p/*.patch; do
  # Semak "sudah ada" DAHULU: tampalan yang sudah wujud boleh juga "guna bersih" di lokasi lain
  # (konteks sama berulang) -> kod pendua. Jadi jika boleh diterbalikkan, anggap sudah ada.
  if git -C "$K" apply -R --check "$p" 2>/dev/null; then
    have=$((have+1))
  elif git -C "$K" apply --check --whitespace=nowarn "$p" 2>/dev/null; then
    git -C "$K" apply --whitespace=nowarn "$p" && ok=$((ok+1)) && cp "$p" "$K/.cip-applied/"
  else
    bad=$((bad+1)); echo "SKIP $(sed -n 's/^Subject: //p' "$p" | head -1)" >> "$K/.cip-update.txt"
  fi
done
# Format asal Lineage: "-stNN". Jika ada tampalan konflik yang dilangkau, tanda versi supaya
# nama kernel/manifest tidak mendakwa CIP penuh (contoh -st22+3skip).
suffix=""; [ "$bad" -gt 0 ] && suffix="+${bad}skip"
echo "-${latest#v4.19-}${suffix}" > "$K/localversion-st"
echo "[cip] ${latest#v4.19-}: diguna=$ok sudah_ada=$have konflik_dilangkau=$bad" | tee -a "$K/.cip-update.txt"
rm -rf "$W"
