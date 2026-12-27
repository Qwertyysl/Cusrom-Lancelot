#!/bin/bash
# terjemah.sh <w> <nama>
w=$1; n=$2; timeout 100 ../c2r/bin/c2rust transpile $w/db_$n/compile_commands.json -o $w/rs_$n --overwrite-existing > $w/$n.log 2>&1; k=$?
f=$(ls $w/rs_$n/src/*.rs 2>/dev/null | head -1); echo "$k $(cat $f 2>/dev/null | wc -l) $n"
