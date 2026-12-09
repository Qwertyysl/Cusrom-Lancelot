#!/bin/bash
# Driver GPU Mali Bifrost r49p1 (kernel) untuk MT6768 — UJIAN, hanya bila input workflow gpu_r49p1.
# Sumber: port r49p1 oleh Dracen-W untuk merlin (kernel LineageOS mt6768 lineage-24.0, sama asas
# dengan lancelot), dikunci pada satu commit. Driver Arm dalam satu folder + pilihan Kconfig
# MTK_GPU_MFG_COUNTER. Userspace vendor TIDAK diubah di sini (peringkat 1: kernel sahaja; pembuat
# port menyatakan kbase r49p1 ini masih serasi dengan blob r32p1 asal).
#
# Syarat keselamatan: CVE-2026-19095 (use-after-free kbase Bifrost r43p0..r49p5). Pembetulan rasmi
# Arm mesti ada dalam kernel/r49p1/cve/*.patch (beza sumber rasmi Arm r49p1 -> versi r49 yang tidak
# terjejas). Tanpa tampalan itu skrip GAGAL dan kernel dibina dengan driver asal.
# Guna: apply.sh <kernel-src>
set -euo pipefail
SRC=$(cd "$1" && pwd)
HERE=$(cd "$(dirname "$0")" && pwd)
REPO=https://github.com/Dracen-W/android_kernel_xiaomi_mt6768_S
PIN=de56d7efa1a3c409c90d067425540bdf95c9e0ef
DIR=drivers/gpu/mediatek/gpu_mali/mali_bifrost/mali-r49p1

shopt -s nullglob
cves=("$HERE"/cve/*.patch)
if [ ${#cves[@]} -eq 0 ]; then
  echo "::error::r49p1: tiada tampalan CVE-2026-19095 dalam kernel/r49p1/cve — driver r49p1 tidak dipasang"
  exit 2
fi

W=$(mktemp -d)
git -C "$W" init -q
git -C "$W" remote add o "$REPO"
git -C "$W" fetch -q --depth=1 o "$PIN"
git -C "$W" checkout -q FETCH_HEAD
[ "$(git -C "$W" rev-parse HEAD)" = "$PIN" ] || { echo "::error::r49p1: commit tidak sepadan"; exit 1; }

[ -d "$SRC/$DIR" ] && { echo "::error::r49p1: $DIR sudah wujud"; exit 1; }
cp -a "$W/$DIR" "$SRC/$DIR"
git -C "$SRC" apply "$HERE/kconfig.patch"
for p in "${cves[@]}"; do
  echo "r49p1: tampalan keselamatan $(basename "$p")"
  git -C "$SRC" apply --directory="$DIR" "$p"
done
rm -rf "$W"
cp "$HERE/r49p1.config" "$SRC/.cusrom-gpu.config"
echo "r49p1: driver dipasang ($PIN)"
