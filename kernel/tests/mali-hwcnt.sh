#!/bin/bash
# Bandingkan cusrom_mali_hwcnt.rs dengan fail C asal driver Mali pada mesin ini.
# Guna: mali-hwcnt.sh <folder midgard asal> <cusrom_mali.rs> [pusingan] [ukur]
#   RUST_O=<objek> CC=<compiler silang> RUN=<emulator>: uji objek yang sudah dibina
set -euo pipefail
SRC=$1; T=$(cd "$(dirname "$0")" && pwd); D=$(mktemp -d); trap 'rm -rf "$D"' EXIT
mkdir "$D/linux"
for h in bitops kernel string types slab bug err; do echo '#include "mali-hwcnt.h"' > "$D/linux/$h.h"; done
cp "$SRC"/mali_kbase_hwcnt_{types,gpu}.{c,h} "$D/"
C="${CC:-cc} -std=gnu11 -O2 -fno-strict-aliasing -w ${CFLAGS:-} -I$T -I$D"
$C -DASAL_C -c -o "$D/t.o" "$D/mali_kbase_hwcnt_types.c"
$C -DASAL_C -c -o "$D/g.o" "$D/mali_kbase_hwcnt_gpu.c"
if [ -z "${RUST_O:-}" ]; then
  RUST_O=$D/r.o
  rustc --edition=2021 --crate-type=lib --emit=obj -Copt-level=2 -Cpanic=abort -Ccodegen-units=1 -o "$RUST_O" "$2"
fi
$C -o "$D/uji" "$T/mali-hwcnt.c" "$D/t.o" "$D/g.o" "$RUST_O"
${RUN:-} "$D/uji" "${@:3}"
