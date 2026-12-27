#!/bin/bash
# bina.sh: satukan, jana C, kompil krat
S=/tmp/claude-0/s/113542240247/scratchpad; M=$S/kclean/drivers/gpu/mediatek/gpu_mali/mali_valhall/mali-r32p1/drivers/gpu/arm/midgard
cd $S/port; mkdir -p csrc
(cd satukan && cargo build --release 2>&1 | grep -E "^error" -A8)
./satukan/target/release/satukan w3 krat > s.log 2>&1 || { tail -5 s.log; exit 1; }
grep -vE "^ENUM|percanggahan 0" s.log | cut -c1-220
python3 jenis_c.py w3 && python3 gen_c.py $S $M csrc || exit 1
./kompil.sh krat krat.o > k.log 2>&1; python3 ralat.py | head -${1:-40}
