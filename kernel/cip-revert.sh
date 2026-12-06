#!/usr/bin/env bash
# Bila compile gagal selepas tampalan CIP: cari fail yang ralat dalam log make, terbalikkan
# (git apply -R) tampalan CIP yang menyentuh fail itu — dari yang terbaru ke terlama.
# Guna: cip-revert.sh <folder-kernel> <make.log>     Keluar 0 jika ada yang diterbalikkan.
set -uo pipefail
K="$(cd "$1" && pwd)"; LOG="$2"
files=$(grep -oE "kernel-src/[A-Za-z0-9_./-]+\.[ch]:[0-9]+:[0-9]+: error" "$LOG" | sed 's|kernel-src/||; s|:.*||' | sort -u)
[ -z "$files" ] && { echo "[cip] tiada fail ralat dikenal pasti"; exit 1; }
n=0
for p in $(ls -r "$K"/.cip-applied/*.patch 2>/dev/null); do
  for f in $files; do
    if grep -q "^+++ b/$f$" "$p"; then
      if git -C "$K" apply -R --whitespace=nowarn "$p" 2>/dev/null; then
        n=$((n+1)); echo "[cip] terbalikkan: $(sed -n 's/^Subject: //p' "$p" | head -1)"
        echo "REVERT $(sed -n 's/^Subject: //p' "$p" | head -1)" >> "$K/.cip-update.txt"
        rm -f "$p"
      fi
      break
    fi
  done
done
[ "$n" -gt 0 ]
