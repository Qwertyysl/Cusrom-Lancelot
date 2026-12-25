#!/bin/bash
# Kompil bahagian Rust kernel dan sahkan ia selamat dipaut ke kernel 4.19 (CFI + ShadowCallStack):
# tiada simbol luar, tiada data, tiada x18, tiada FP/SIMD, tiada panggilan tidak langsung.
# Lulus -> tulis pembalut rustc (dengan flag yang sama) untuk `make CUSROM_RUSTC=<pembalut>`.
# Gagal -> kod keluar bukan 0; kernel dibina dengan versi C fungsi yang sama.
# Guna: rust-check.sh <kernel-src> <folder bin clang> <pembalut>
set -euo pipefail
SRC=$(realpath "$1"); BIN=$(realpath "$2"); WRAP=$3
F=$SRC/drivers/misc/mediatek/flashlight/cusrom_torch.rs
[ -f "$F" ] || { echo "tiada cusrom_torch.rs" >&2; exit 1; }
T=aarch64-unknown-none-softfloat
rustup target add $T
RUSTC=$(rustup which rustc)
FLAGS="--edition=2021 --crate-type=lib --emit=obj --target=$T -Copt-level=2 -Cpanic=abort \
-Crelocation-model=static -Ccodegen-units=1 -Cforce-unwind-tables=no -Coverflow-checks=off"
D=$(mktemp -d); trap 'rm -rf "$D"' EXIT
O=$D/cusrom_torch.o
printf '#!/bin/sh\nunset MAKEFLAGS\nexec "%s" %s "$@"\n' "$RUSTC" "$FLAGS" > "$D/rustc"; chmod +x "$D/rustc"
"$D/rustc" -o "$O" "$F"
gagal() { echo "Rust kernel ditolak: $1" >&2; exit 1; }
[ -z "$("$BIN/llvm-nm" -u "$O")" ] || gagal "simbol luar: $("$BIN/llvm-nm" -u "$O")"
[ "$("$BIN/llvm-nm" --defined-only -g "$O" | awk '{print $3}' | sort | xargs)" = "cusrom_torch_on_us cusrom_torch_parse" ] \
  || gagal "simbol tidak dijangka"
"$BIN/llvm-readelf" -SW "$O" | grep -E ' \.(text\.|data|bss|rodata|init_array|eh_frame)' >&2 \
  && gagal "seksyen selain .text"
"$BIN/llvm-objdump" -d --no-show-raw-insn "$O" | sed -n 's/^ *[0-9a-f]*:[[:space:]]*//p' > "$D/asm"
grep -qx "ret" "$D/asm" || gagal "nyahkompil kosong"
grep -E '\b[wx]18\b' "$D/asm" >&2 && gagal "guna x18 (ShadowCallStack)"
grep -E '\b[bhsdqv][0-9]+(\b|\.)' "$D/asm" >&2 && gagal "guna FP/SIMD"
grep -E '\b(blr|br)\b' "$D/asm" >&2 && gagal "panggilan tidak langsung (CFI)"
mv "$D/rustc" "$WRAP"
echo "Rust kernel OK: $("$RUSTC" --version), $(wc -l < "$D/asm") arahan"
