#!/bin/bash
S=/tmp/claude-0/s/113542240247/scratchpad; M=$S/kclean/drivers/gpu/mediatek/gpu_mali/mali_valhall/mali-r32p1/drivers/gpu/arm/midgard
CC=aarch64-linux-gnu-gcc; R=rd; [ "$1" = 32 ] && { CC="arm-linux-gnueabihf-gcc -D_FILE_OFFSET_BITS=64"; R=rd32; cp -an $S/port/q/rd/. $S/port/q/rd32 2>/dev/null; }
$CC -static -pthread -O1 -g0 -w '-DIS_ENABLED(x)=0' -DMALI_USE_CSF=0 -o $S/port/q/$R/init /home/user/Cusrom-Lancelot/kernel/tests/mali-boot/uji.c -I$M/include/uapi/gpu/arm/midgard -I$M/include -I$M/include/uapi || exit 1
cd $S/port/q/$R && echo init | cpio -o -H newc --quiet | gzip > ../$R.gz
