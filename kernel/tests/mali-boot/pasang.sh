#!/bin/bash
# pasang.sh <kernel tree>: add the model to a scratch tree (never to a ROM tree)
set -e
K=$1; H=$(dirname "$(realpath "$0")"); M=$K/drivers/gpu/mediatek/gpu_mali/mali_valhall/mali-r32p1/drivers/gpu/arm/midgard
G=$K/drivers/gpu/mediatek/gpufreq/mt6768/mtk_gpufreq_core.c
cp "$H"/cusrom_model.[ch] "$M"/
grep -q CUSROM_MALI_MODEL "$M/Kbuild" || cat >> "$M/Kbuild" <<'K'

ifdef CUSROM_MALI_MODEL
ccflags-y += -include $(src)/cusrom_model.h
obj-y += cusrom_model.o
endif
K
# regulators and clocks do not exist in QEMU
python3 - "$G" <<'P'
import re,sys
p=sys.argv[1]; t=open(p).read()
if 'cusrom model' not in t:
    for f,r in (('mt_gpufreq_target','0'),('mt_gpufreq_enable_CG',''),('mt_gpufreq_disable_CG',''),('mt_gpufreq_enable_MTCMOS',''),('mt_gpufreq_disable_MTCMOS',''),('mt_gpufreq_voltage_enable_set','0')):
        t,n=re.subn(r'(?m)^((?:unsigned int|void) %s\([^)]*\)\n\{)'%f,r'\1\n\tif (1) /* cusrom model */\n\t\treturn %s;'%r,t); assert n==1,f
    open(p,'w').write(t)
P
