#!/bin/bash
# Bandingkan bahagian Rust driver Mali dengan kod C asal pada mesin ini.
# Guna: mali-parity.sh <cusrom_mali.rs> [pusingan] [ukur]
set -euo pipefail
D=$(mktemp -d); trap 'rm -rf "$D"' EXIT
rustc --edition=2021 --crate-type=lib --emit=obj -Copt-level=2 -Cpanic=abort -Ccodegen-units=1 -o "$D/r.o" "$1"
${CC:-cc} -O2 -fno-strict-aliasing -Wall -Wno-unused-function -o "$D/uji" "$(dirname "$0")/mali-parity.c" "$D/r.o"
"$D/uji" "${@:2}"
