#!/bin/bash
# KernelSU-Next (cabang legacy, untuk kernel non-GKI seperti 4.19) dibina terus dalam kernel.
# Hook: patch sys_call_table (tiada kprobes, tiada tampalan pada fail kernel).
# Komit dipin supaya build boleh diulang; naikkan KSU_REF selepas menyemak perubahan upstream.
# Guna: apply.sh <kernel-src>
set -eu
SRC=$(cd "$1" && pwd)
KSU_REF=e5f5ec998de88b9fc43c62cff8f7ae12d3f4800a     # legacy, 2026-11-09
KSU_DIR="$(dirname "$SRC")/kernelsu-next"

if [ ! -d "$KSU_DIR/.git" ]; then
  # sejarah penuh: versi KernelSU dikira dari bilangan komit (manager membandingkannya)
  git clone -q -b legacy https://github.com/KernelSU-Next/KernelSU-Next "$KSU_DIR"
fi
git -C "$KSU_DIR" checkout -q -f "$KSU_REF"
echo "KernelSU-Next legacy @ $(git -C "$KSU_DIR" rev-parse --short HEAD), $(git -C "$KSU_DIR" rev-list --count HEAD) komit"

# Kernel lancelot (CIP 4.19) sudah backport copy_to_kernel_nofault(): makro serasi 4.19 dalam
# KernelSU merosakkan pengisytiharan dalam uaccess.h. Matikan makro itu hanya jika fungsi wujud.
if grep -q "copy_to_kernel_nofault" "$SRC/include/linux/uaccess.h"; then
  perl -0pi -e 's/#if LINUX_VERSION_CODE < KERNEL_VERSION\(5, 8, 0\)\n(#define copy_to_kernel_nofault)/#if 0 \/\* CusRom: kernel ada copy_to_kernel_nofault \*\/\n$1/' \
    "$KSU_DIR/kernel/hook/patch_memory.c"
  grep -q "CusRom: kernel ada copy_to_kernel_nofault" "$KSU_DIR/kernel/hook/patch_memory.c" ||
    echo "::warning::makro copy_to_kernel_nofault KernelSU tidak ditemui (upstream berubah?)"
fi

D="$SRC/drivers"
ln -sfn "$KSU_DIR/kernel" "$D/kernelsu"
grep -q "kernelsu/" "$D/Makefile" || printf '\nobj-$(CONFIG_KSU) += kernelsu/\n' >> "$D/Makefile"
grep -q 'drivers/kernelsu/Kconfig' "$D/Kconfig" || sed -i '/^endmenu/i source "drivers/kernelsu/Kconfig"' "$D/Kconfig"

# fragment config: digabung oleh langkah compile (sama seperti .cusrom-gpu.config)
cat > "$SRC/.cusrom-ksu.config" <<'CFG'
CONFIG_KSU=y
# CONFIG_KSU_MANUAL_HOOK is not set
# CONFIG_KSU_KPROBES_HOOK is not set
CONFIG_KSU_SYSCALL_TABLE_HOOK=y
# CONFIG_KSU_DEBUG is not set
CONFIG_KALLSYMS=y
CONFIG_KALLSYMS_ALL=y
CFG
echo "KernelSU-Next disediakan"
