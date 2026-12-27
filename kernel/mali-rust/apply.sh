#!/bin/bash
# UJIAN: seluruh driver Mali r32p1 dalam Rust. Salin krat ke pokok kernel dan sediakan pembalut rustc.
# Hanya untuk input workflow mali_rust. Tiada laluan sandaran: sebarang kegagalan mesti menggagalkan
# build, supaya ROM berlabel Rust tidak pernah mengandungi driver C.
# Guna: apply.sh <kernel-src> <pembalut>   lalu: make CUSROM_MALI_RUSTC=... CUSROM_MALI_PENUHC=<pembalut>
set -euo pipefail
SRC=$(realpath "$1"); WRAP=$(realpath -m "$2"); H=$(dirname "$(realpath "$0")")
M=$SRC/drivers/gpu/mediatek/gpu_mali/mali_valhall/mali-r32p1/drivers/gpu/arm/midgard
[ -f "$M/cusrom_mali_glue.c" ] || { echo "::error::tampalan 0005/0006 tiada dalam kernel"; exit 1; }
# Krat ini diterjemah daripada fail C yang tepat ini. Jika LineageOS atau CIP mengubahnya, krat sudah lapuk.
(cd "$M" && sha256sum -c --quiet "$H/sumber.sha256") ||
  { echo "::error::sumber C driver Mali berubah sejak diterjemah; terjemah semula dahulu"; exit 1; }
mkdir -p "$M/rust"; cp "$H"/rust/* "$M/rust/"
grep -q CUSROM_MALI_PENUHC "$M/Kbuild" || cat >> "$M/Kbuild" <<'K'

ifdef CUSROM_MALI_PENUHC
ifndef CUSROM_MALI_RUSTC
$(error CUSROM_MALI_PENUHC perlukan CUSROM_MALI_RUSTC)
endif
include $(src)/rust/cusrom_mali_unit.mk
endif
K
V=1.97.0
rustup toolchain install "$V" --profile minimal --target aarch64-unknown-none-softfloat >/dev/null
RUSTC=$(rustup which --toolchain "$V" rustc)
# flag sama seperti binaan yang diuji dalam QEMU (kernel/tests/mali-boot)
cat > "$WRAP" <<E2
#!/bin/sh
unset MAKEFLAGS MFLAGS
export RUSTC_BOOTSTRAP=1
exec "$RUSTC" --edition=2021 --crate-type=lib --crate-name=cusrom_mali_penuh --emit=obj --target=aarch64-unknown-none-softfloat -Copt-level=2 -Cpanic=abort -Crelocation-model=static -Ccodegen-units=1 -Cforce-unwind-tables=no -Coverflow-checks=off -Cdebug-assertions=off -Cforce-frame-pointers=yes -Zfixed-x18 -Cunsafe-allow-abi-mismatch=fixed-x18 -Cjump-tables=no -Zmutable-noalias=no "\$@"
E2
chmod +x "$WRAP"
echo "Driver Mali Rust penuh dipasang: $("$RUSTC" --version)"
