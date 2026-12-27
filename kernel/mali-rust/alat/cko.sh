#!/bin/bash
# ck.sh <fail.c>: kompil fail C sokongan dengan flag kernel sebenar (tanpa LTO/CFI)
S=/tmp/claude-0/s/113542240247/scratchpad; python3 - "$1" <<'P'
import json,subprocess,sys
a=[x for x in json.load(open('/tmp/claude-0/s/113542240247/scratchpad/port/all.json')) if x['file'].endswith('/mali_kbase_core_linux.c')][0]
g=a['arguments']; i=g.index('-o'); g=g[:i]+['-c','-o','/tmp/claude-0/s/113542240247/scratchpad/port/ck.o','-fno-lto','-fno-sanitize=cfi']+['-I/tmp/claude-0/s/113542240247/scratchpad/port/csrc','-I/tmp/claude-0/s/113542240247/scratchpad/kclean/drivers/gpu/mediatek/gpu_mali/mali_valhall/mali-r32p1/drivers/gpu/arm/midgard/platform/mt6768','-ferror-limit=0']+[sys.argv[1]]
g[0]='/usr/lib/llvm-18/bin/clang'; r=subprocess.run(g,cwd=a['directory'],capture_output=True,text=True); print(r.stderr[:200000]); print('kod',r.returncode)
P
