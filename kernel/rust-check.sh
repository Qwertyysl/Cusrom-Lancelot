#!/bin/bash
# Kompil bahagian Rust kernel dan sahkan ia selamat dipaut ke kernel 4.19 (CFI + ShadowCallStack):
# hanya simbol luar yang disenaraikan, tiada data, tiada x18, tiada FP/SIMD, tiada panggilan tidak langsung.
# Lulus -> tulis pembalut rustc (dengan flag yang sama) untuk `make CUSROM_RUSTC=<pembalut>`
# (torch) atau `make CUSROM_MALI_RUSTC=<pembalut>` (mali).
# Gagal -> kod keluar bukan 0; kernel dibina dengan versi C fungsi yang sama.
# Guna: rust-check.sh <kernel-src> <folder bin clang> <pembalut> <torch|mali>
set -euo pipefail
SRC=$(realpath "$1"); BIN=$(realpath "$2"); WRAP=$3
case ${4:-} in
  torch) F=drivers/misc/mediatek/flashlight/cusrom_torch.rs
         SYMS="cusrom_torch_on_us cusrom_torch_parse"; EXT="" ;;
  mali)  F=drivers/gpu/mediatek/gpu_mali/mali_valhall/mali-r32p1/drivers/gpu/arm/midgard/cusrom_mali.rs
         SYMS="cusrom_mali_ate cusrom_mali_ate_is_valid cusrom_mali_count cusrom_mali_cycles \
cusrom_mali_invalidate cusrom_mali_lock_region cusrom_mali_pte_is_valid cusrom_mali_pte_to_phys \
cusrom_mali_set_count cusrom_mali_set_pte \
kbase_hwcnt_dump_buffer_accumulate kbase_hwcnt_dump_buffer_accumulate_strict \
kbase_hwcnt_dump_buffer_alloc kbase_hwcnt_dump_buffer_array_alloc kbase_hwcnt_dump_buffer_array_free \
kbase_hwcnt_dump_buffer_copy kbase_hwcnt_dump_buffer_copy_strict \
kbase_hwcnt_dump_buffer_copy_strict_narrow kbase_hwcnt_dump_buffer_free kbase_hwcnt_dump_buffer_zero \
kbase_hwcnt_dump_buffer_zero_non_enabled kbase_hwcnt_dump_buffer_zero_strict \
kbase_hwcnt_enable_map_alloc kbase_hwcnt_enable_map_free kbase_hwcnt_gpu_enable_map_from_physical \
kbase_hwcnt_gpu_enable_map_to_physical kbase_hwcnt_gpu_metadata_create_truncate_64 \
kbase_hwcnt_gpu_patch_dump_headers kbase_hwcnt_gpu_set_to_physical kbase_hwcnt_jm_dump_get \
kbase_hwcnt_jm_metadata_create kbase_hwcnt_jm_metadata_destroy kbase_hwcnt_metadata_create \
kbase_hwcnt_metadata_destroy"
         # cusrom_mali_glue.c, dan dua fungsi asm kernel yang dipanggil oleh kod janaan rustc
         EXT="cusrom_mali_alloc cusrom_mali_alloc_pages cusrom_mali_free cusrom_mali_free_pages \
cusrom_mali_warn memcpy memset" ;;
  *) echo "bahagian tidak dikenali: ${4:-}" >&2; exit 1 ;;
esac
F=$SRC/$F
[ -f "$F" ] || { echo "tiada $(basename "$F")" >&2; exit 1; }
T=aarch64-unknown-none-softfloat
rustup target add $T
RUSTC=$(rustup which rustc)
FLAGS="--edition=2021 --crate-type=lib --emit=obj --target=$T -Copt-level=2 -Cpanic=abort \
-Crelocation-model=static -Ccodegen-units=1 -Cforce-unwind-tables=no -Coverflow-checks=off -Cforce-frame-pointers=yes \
-Zfixed-x18 -Cunsafe-allow-abi-mismatch=fixed-x18 -Cjump-tables=no"
D=$(mktemp -d); trap 'rm -rf "$D"' EXIT
O=$D/o.o
# x18 milik ShadowCallStack. -Z perlukan RUSTC_BOOTSTRAP, sama seperti binaan kernel Linux sendiri. Beza ABI
# dengan `core` tidak penting: semakan simbol di bawah menolak objek yang memanggil kod `core` yang siap dibina.
printf '#!/bin/sh\nunset MAKEFLAGS MFLAGS\nexport RUSTC_BOOTSTRAP=1\nexec "%s" %s "$@"\n' "$RUSTC" "$FLAGS" > "$D/rustc"; chmod +x "$D/rustc"
"$D/rustc" -o "$O" "$F"
gagal() { echo "Rust kernel ditolak: $1" >&2; exit 1; }
for s in $("$BIN/llvm-nm" -u "$O" | awk '{print $2}'); do
  case " $EXT " in *" $s "*) ;; *) gagal "simbol luar: $s" ;; esac
done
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
