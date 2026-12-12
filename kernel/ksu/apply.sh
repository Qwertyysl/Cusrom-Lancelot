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
# Tampalan CusRom atas KernelSU (bukan kernel): mod sys_call_table asalnya untuk late-load sahaja.
# Kernel builtin perlu integrasi boot ksud (read/fstat init.rc, execve init & zygote) dan supercall
# reboot melalui jadual yang sama; tanpanya manager tidak pernah dikenali (lihat tampalan).
PDIR=$(cd "$(dirname "$0")" && pwd)
for p in "$PDIR"/0*.patch; do
  [ -e "$p" ] || continue
  git -C "$KSU_DIR" apply --whitespace=nowarn "$p" || {
    echo "::error::tampalan KernelSU $(basename "$p") gagal"
    printf '# CONFIG_KSU is not set\n' > "$SRC/.cusrom-ksu.config"
    exit 1
  }
  echo "tampalan KernelSU: $(basename "$p")"
done
echo "KernelSU-Next legacy @ $(git -C "$KSU_DIR" rev-parse --short HEAD), $(git -C "$KSU_DIR" rev-list --count HEAD) komit"

# Kernel lancelot (CIP 4.19) sudah backport copy_to_kernel_nofault(): makro serasi 4.19 dalam
# KernelSU merosakkan pengisytiharan dalam uaccess.h. Matikan makro itu hanya jika fungsi wujud.
if grep -q "copy_to_kernel_nofault" "$SRC/include/linux/uaccess.h"; then
  perl -0pi -e 's/#if LINUX_VERSION_CODE < KERNEL_VERSION\(5, 8, 0\)\n(#define copy_to_kernel_nofault)/#if 0 \/\* CusRom: kernel ada copy_to_kernel_nofault \*\/\n$1/' \
    "$KSU_DIR/kernel/hook/patch_memory.c"
  grep -q "CusRom: kernel ada copy_to_kernel_nofault" "$KSU_DIR/kernel/hook/patch_memory.c" ||
    echo "::warning::makro copy_to_kernel_nofault KernelSU tidak ditemui (upstream berubah?)"
fi

# Kernel 4.19 tiada pmd_leaf()/pud_leaf() (ditambah dalam 5.x). Tanpanya phys_from_virt() dalam
# patch_memory.c tidak mengenali pemetaan blok 2 MB imej kernel (pmd_bad() benar untuk blok) dan
# setiap tampalan sys_call_table gagal ("failed to find phy addr", "sth: 0/7 syscalls hooked"):
# manager tidak pernah mendapat fd dan memaparkan "Not integrated". arm64 4.19 ada pmd_sect/pud_sect.
PM="$KSU_DIR/kernel/hook/patch_memory.c"
if ! grep -q "CusRom: pmd_leaf" "$PM"; then
  perl -0pi -e 's|(#include "asm-generic/fixmap.h"\n)|$1\n/* CusRom: pmd_leaf/pud_leaf tiada dalam 4.19, guna pmd_sect/pud_sect arm64 */\n#include <asm/pgtable.h>\n#if !defined(pmd_leaf) && defined(pmd_sect)\n#define pmd_leaf(pmd) pmd_sect(pmd)\n#endif\n#if !defined(pud_leaf) && defined(pud_sect)\n#define pud_leaf(pud) pud_sect(pud)\n#endif\n|' "$PM"
fi
grep -q "CusRom: pmd_leaf" "$PM" ||
  echo "::warning::makro pmd_leaf KernelSU tidak ditambah (patch_memory.c berubah?)"

D="$SRC/drivers"
ln -sfn "$KSU_DIR/kernel" "$D/kernelsu"
grep -q "kernelsu/" "$D/Makefile" || printf '\nobj-$(CONFIG_KSU) += kernelsu/\n' >> "$D/Makefile"
grep -q 'drivers/kernelsu/Kconfig' "$D/Kconfig" || sed -i '/^endmenu/i source "drivers/kernelsu/Kconfig"' "$D/Kconfig"

# Kbuild KernelSU menyunting source kernel (path_umount dalam fs/namespace.c, struct seccomp)
# ketika make menurun ke drivers/kernelsu, iaitu selepas fs/ dan kernel/ sudah dicompil: simbol
# path_umount hilang semasa link dan susun atur task_struct berbeza antara objek. Jalankan
# bahagian Kbuild itu sekarang, sebelum compile, supaya semua objek nampak source yang sama.
PREP=$(mktemp)
printf 'ksu-prep:\n\t@:\n' > "$PREP"
( cd "$SRC" && make -s -f "$PREP" -f "$KSU_DIR/kernel/Kbuild" srctree="$SRC" objtree="$SRC" \
    src="$KSU_DIR/kernel" obj=drivers/kernelsu CONFIG_KSU=y CONFIG_KSU_SYSCALL_TABLE_HOOK=y ksu-prep ) |
  grep "KSU_NEXT" || true
rm -f "$PREP"
if ! grep -q "^int path_umount" "$SRC/fs/namespace.c" || ! grep -q "atomic_t filter_count;" "$SRC/include/linux/seccomp.h"; then
  echo "::warning::suntingan source KernelSU tidak berlaku sebelum compile"
  printf '# CONFIG_KSU is not set\n' > "$SRC/.cusrom-ksu.config"   # Kconfig KSU lalai y: matikan jelas
  exit 1
fi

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
