#!/bin/bash
# Kompil krat penuh dan semak objeknya: tiada x18 (ShadowCallStack), tiada FP/SIMD, dan tiada alamat fungsi
# Rust diserahkan terus (CFI): hanya lompatan dalam C (cmt_*) boleh menjadi penunjuk fungsi.
# Guna: semak-objek.sh <pembalut rustc> <folder krat> <folder bin llvm>
set -euo pipefail
W=$1; K=$2; B=$3; D=$(mktemp -d); trap 'rm -rf "$D"' EXIT; c=()
for u in $(grep -o 'cfg(unit_[a-z0-9_]*' "$K/cusrom_mali.rs" | sed 's/cfg(//' | sort -u); do c+=(--cfg "$u"); done
"$W" "${c[@]}" -Awarnings -o "$D/o.o" "$K/cusrom_mali.rs"
"$B/llvm-objdump" -d --no-show-raw-insn "$D/o.o" | sed -n 's/^ *[0-9a-f]*:[[:space:]]*//p' > "$D/asm"
gagal() { echo "::error::krat Mali: $1"; exit 1; }
[ "$(wc -l < "$D/asm")" -gt 50000 ] || gagal "objek terlalu kecil ($(wc -l < "$D/asm") arahan)"
grep -E '\b[wx]18\b' "$D/asm" | head -3 | grep . && gagal "guna x18"
grep -E '(^|[ ,{\[])[bhsdqv][0-9]+(\b|\.)' "$D/asm" | head -3 | grep . && gagal "guna FP/SIMD"
"$B/llvm-nm" "$D/o.o" | awk '$2 ~ /^[tT]$/{print $3}' > "$D/fungsi"
"$B/llvm-readelf" -rW "$D/o.o" | awk 'NR==FNR{f[$1]=1; next} $3 ~ /^R_AARCH64_(ABS|PREL|ADR|ADD|MOVW)/ && ($5 in f || $5 ~ /^\.text/)' "$D/fungsi" - |
  head -3 | grep . && gagal "alamat fungsi Rust diambil"
echo "krat OK: ${#c[@]} hujah cfg, $(wc -l < "$D/asm") arahan"
