#!/bin/bash
# Seluruh driver Mali r32p1 dalam Rust. Salin krat ke pokok kernel dan sediakan pembalut rustc.
# Tiada laluan ke driver C: kegagalan menggagalkan build.
# Guna: apply.sh <kernel-src> <pembalut>   lalu: make CUSROM_MALI_RUSTC=... CUSROM_MALI_PENUHC=<pembalut>
set -euo pipefail
SRC=$(realpath "$1"); WRAP=$(realpath -m "$2"); H=$(dirname "$(realpath "$0")")
M=$SRC/drivers/gpu/mediatek/gpu_mali/mali_valhall/mali-r32p1/drivers/gpu/arm/midgard
[ -f "$M/cusrom_mali_glue.c" ] || { echo "::error::tampalan 0005/0006 tiada dalam kernel"; exit 1; }
# Krat ini diterjemah daripada fail C yang tepat ini (sumber.tar.xz). Jika LineageOS atau CIP mengubahnya, kernel
# baharu tetap dipakai tetapi sumber driver dikembalikan kepada versi yang diterjemah (krat dan glue mesti
# sepadan), dan perubahannya disimpan supaya boleh diterjemah: semak dengan alat/, kemudian kemas kini
# rust/, sumber.sha256 dan sumber.tar.xz. tidak-dikompil.txt: fail yang tidak masuk kernel lancelot (CSF, platform lain, ujian).
beza="$SRC/.cusrom-mali-beza.patch"; rm -f "$beza" "$SRC/.cusrom-mali-beza.txt"
lama=$( (cd "$M" && sha256sum -c --quiet "$H/sumber.sha256" 2>/dev/null) | sed -n 's/: FAILED.*//p' || true)
baharu=$( (cd "$M" && find . -name '*.[ch]' ! -path './rust/*' | LC_ALL=C sort) | grep -vxFf <(awk '{print $2}' "$H/sumber.sha256"; cat "$H/tidak-dikompil.txt") || true)
if [ -n "$lama$baharu" ]; then
  T=$(mktemp -d); mkdir "$T/a"; tar -xJf "$H/sumber.tar.xz" -C "$T/a"
  for f in $lama $baharu; do
    diff -uN --label "a/$f" --label "b/$f" "$T/a/$f" "$M/$f" >> "$beza" || true
  done
  for f in $lama; do install -D -m644 "$T/a/$f" "$M/$f"; done
  rm -rf "$T"
  echo $lama $baharu | wc -w > "$SRC/.cusrom-mali-beza.txt"
  echo "::warning::Driver Mali LineageOS berubah, perlu diterjemah ke Rust: $(echo $lama $baharu)"
  (cd "$M" && sha256sum -c --quiet "$H/sumber.sha256")
fi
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
