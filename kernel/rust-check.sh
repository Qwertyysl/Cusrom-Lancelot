#!/bin/bash
# Kompil bahagian Rust kernel dan sahkan ia selamat dipaut ke kernel 4.19 (CFI + ShadowCallStack):
# tiada simbol luar, tiada data, tiada x18, tiada FP/SIMD, tiada panggilan tidak langsung.
# Lulus -> tulis pembalut rustc (dengan flag yang sama) untuk `make CUSROM_RUSTC=<pembalut>`
# (torch) atau `make CUSROM_MALI_RUSTC=<pembalut>` (mali).
# Gagal -> kod keluar bukan 0; kernel dibina dengan versi C fungsi yang sama.
# Guna: rust-check.sh <kernel-src> <folder bin clang> <pembalut> <torch|mali>
set -euo pipefail
SRC=$(realpath "$1"); BIN=$(realpath "$2"); WRAP=$3
case ${4:-} in
  torch) F=drivers/misc/mediatek/flashlight/cusrom_torch.rs
         SYMS="cusrom_torch_on_us cusrom_torch_parse" ;;
  mali)  F=drivers/gpu/mediatek/gpu_mali/mali_valhall/mali-r32p1/drivers/gpu/arm/midgard/cusrom_mali.rs
         SYMS="cusrom_mali_ate cusrom_mali_ate_is_valid cusrom_mali_count cusrom_mali_cycles \
cusrom_mali_invalidate cusrom_mali_lock_region cusrom_mali_pte_is_valid cusrom_mali_pte_to_phys \
cusrom_mali_set_count cusrom_mali_set_pte" ;;
  *) echo "bahagian tidak dikenali: ${4:-}" >&2; exit 1 ;;
esac
F=$SRC/$F
[ -f "$F" ] || { echo "tiada $(basename "$F")" >&2; exit 1; }
T=aarch64-unknown-none-softfloat
rustup target add $T
RUSTC=$(rustup which rustc)
FLAGS="--edition=2021 --crate-type=lib --emit=obj --target=$T -Copt-level=2 -Cpanic=abort \
-Crelocation-model=static -Ccodegen-units=1 -Cforce-unwind-tables=no -Coverflow-checks=off"
D=$(mktemp -d); trap 'rm -rf "$D"' EXIT
O=$D/o.o
printf '#!/bin/sh\nunset MAKEFLAGS MFLAGS\nexec "%s" %s "$@"\n' "$RUSTC" "$FLAGS" > "$D/rustc"; chmod +x "$D/rustc"
"$D/rustc" -o "$O" "$F"
gagal() { echo "Rust kernel ditolak: $1" >&2; exit 1; }
[ -z "$("$BIN/llvm-nm" -u "$O")" ] || gagal "simbol luar: $("$BIN/llvm-nm" -u "$O")"
[ "$("$BIN/llvm-nm" --defined-only -g "$O" | awk '{print $3}' | LC_ALL=C sort | xargs)" = "$SYMS" ] \
  || gagal "simbol tidak dijangka"
"$BIN/llvm-readelf" -SW "$O" | grep -E ' \.(text\.|data|bss|rodata|init_array|eh_frame)' >&2 \
  && gagal "seksyen selain .text"
"$BIN/llvm-objdump" -d --no-show-raw-insn "$O" | sed -n 's/^ *[0-9a-f]*:[[:space:]]*//p' > "$D/asm"
grep -qx "ret" "$D/asm" || gagal "nyahkompil kosong"
grep -E '\b[wx]18\b' "$D/asm" >&2 && gagal "guna x18 (ShadowCallStack)"
grep -E '\b[bhsdqv][0-9]+(\b|\.)' "$D/asm" >&2 && gagal "guna FP/SIMD"
grep -E '\b(blr|br)\b' "$D/asm" >&2 && gagal "panggilan tidak langsung (CFI)"
mv "$D/rustc" "$WRAP"
echo "Rust kernel OK ($4): $("$RUSTC" --version), $(wc -l < "$D/asm") arahan"
