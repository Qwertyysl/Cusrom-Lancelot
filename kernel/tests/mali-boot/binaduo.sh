#!/bin/bash
# bina kernel ujian C dan Rust (satu demi satu, pokok sama)
S=/tmp/claude-0/s/113542240247/scratchpad; Q=$S/port/q
for v in ${@:-c rust}; do
  x=(); [ $v = c ] && x=(CUSROM_MALI_RUSTC= CUSROM_MALI_PENUHC=)
  $S/port/kmake.sh CUSROM_MALI_MODEL=1 "${x[@]}" Image > $Q/b_$v.log 2>&1; echo "$v kod $?"
  grep -E "error|\*\*\*|undefined" $Q/b_$v.log | cut -c1-200 | grep -v CCFLAG | head -5
  cp $S/kout2/arch/arm64/boot/Image $Q/Image.$v; /usr/lib/llvm-18/bin/llvm-nm -n $S/kout2/vmlinux > $Q/sym.$v
  grep -c " cmr_" $Q/sym.$v
done
