#!/bin/bash
# kompil.sh <krat> <keluar.o> [unit...]: semua unit jika tiada nama
k=$1; o=$2; shift 2; u=("$@"); [ ${#u[@]} = 0 ] && u=($(grep -o "cfg(unit_[a-z0-9_]*" $k/cusrom_mali.rs | sed 's/cfg(unit_//'))
c=(); for x in "${u[@]}"; do c+=(--cfg unit_$x); done
RUSTC_BOOTSTRAP=1 rustc --edition 2021 --crate-type lib --crate-name cusrom_mali_penuh --target aarch64-unknown-none-softfloat -Cno-prepopulate-passes -Zmir-opt-level=0 --emit llvm-ir=$o -O -Cpanic=abort -Coverflow-checks=off -Cdebug-assertions=off -Ccodegen-units=1 -Cforce-frame-pointers=yes -Zfixed-x18 -Cunsafe-allow-abi-mismatch=fixed-x18 -Cjump-tables=no -Zmutable-noalias=no "${c[@]}" ${RF:-} $k/cusrom_mali.rs
