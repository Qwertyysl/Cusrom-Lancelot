#!/bin/bash
# ulang.sh <w> <nama...>: sedia dan terjemah semula
w=$1; shift; printf '%s\n' "$@" | xargs -P4 -I{} sh -c "python3 bersih.py $w {} >/dev/null && ./terjemah.sh $w {}"
