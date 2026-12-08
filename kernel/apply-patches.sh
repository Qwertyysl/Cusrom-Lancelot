#!/bin/bash
# Kenakan tampalan CusRom pada source kernel: kernel/patches/*.patch + fail tambahan (kernel/optional).
# git apply sahaja (atomik, tanpa fuzz): tampalan sama ada masuk sepenuhnya atau langsung tidak.
# Guna: apply-patches.sh <kernel-src> <fail-senarai> [tampalan-tambahan...]
set -u
SRC=$1; LIST=$2; shift 2
shopt -s nullglob
: > "$LIST"
for p in kernel/patches/*.patch "$@"; do
  [ -f "$p" ] || continue
  if git -C "$SRC" apply "$PWD/$p"; then
    basename "$p" >> "$LIST"
  else
    echo "::warning::Tampalan $(basename "$p") gagal dikenakan — ciri itu tiada dalam kernel ini"
  fi
done
cat "$LIST"
