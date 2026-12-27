#!/bin/bash
S=/tmp/claude-0/s/113542240247/scratchpad; M=$S/kclean/drivers/gpu/mediatek/gpu_mali/mali_valhall/mali-r32p1/drivers/gpu/arm/midgard
aarch64-linux-gnu-gcc -static -pthread -O1 -g0 -w '-DIS_ENABLED(x)=0' -DMALI_USE_CSF=0 -o $S/port/q/rd/init /home/user/Cusrom-Lancelot/kernel/tests/mali-boot/uji.c -I$M/include/uapi/gpu/arm/midgard -I$M/include -I$M/include/uapi || exit 1
cd $S/port/q/rd && echo init | cpio -o -H newc --quiet | gzip > ../rd.gz
