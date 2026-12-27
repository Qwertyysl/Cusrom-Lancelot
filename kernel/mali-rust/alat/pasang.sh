#!/bin/bash
# pasang.sh <midgard>: salin krat + C ke pokok kernel
M=$1; S=/tmp/claude-0/s/113542240247/scratchpad; mkdir -p $M/rust; rm -f "${M:?}"/rust/*; cp $S/port/krat/*.rs $S/port/csrc/* $M/rust/
grep -q CUSROM_MALI_PENUHC $M/Kbuild || cat >> $M/Kbuild <<'K'

ifdef CUSROM_MALI_PENUHC
include $(src)/rust/cusrom_mali_unit.mk
endif
K
