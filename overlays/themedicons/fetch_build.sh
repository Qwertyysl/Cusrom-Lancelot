#!/usr/bin/env bash
# Muat turun pek ikon (commit dikunci, sources.txt) & jana sumber overlay ikon bertema ke <src>.
# Fail-soft: pek yang gagal dilangkau; ROM tetap dibina tanpanya.
# Guna: fetch_build.sh <folder-src-overlay>
set -uo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
SRC="$1"
W="$(mktemp -d)"
python3 -m venv "$W/venv" && "$W/venv/bin/pip" -q install svgelements==1.9.6 cairosvg==2.7.1 pillow numpy \
  || { echo "AMARAN: pip gagal -> tiada ikon bertema"; exit 0; }
# cairosvg perlu libcairo2 (pengesahan piksel)
"$W/venv/bin/python" -c "import cairosvg" 2>/dev/null \
  || { command -v sudo >/dev/null && sudo apt-get install -y -qq libcairo2 >/dev/null 2>&1; true; }
"$W/venv/bin/python" -c "import cairosvg" 2>/dev/null \
  || { echo "AMARAN: libcairo tiada -> tiada ikon bertema"; exit 0; }
grep -v '^#' "$HERE/sources.txt" | while read -r id label repo sha dir af; do
  [ -n "$id" ] || continue
  d="$W/$id"
  ok=0
  for i in 1 2 3; do
    rm -rf "$d"; mkdir -p "$d"
    if (cd "$d" && git init -q && git remote add origin "$repo" && git sparse-checkout set --no-cone "/$dir/" "/$af" \
        && git fetch -q --depth 1 origin "$sha" && git checkout -q FETCH_HEAD); then ok=1; break; fi
    sleep $((i * 10))
  done
  if [ $ok = 1 ]; then
    "$W/venv/bin/python" -I "$HERE/build.py" "$id" "$label" "$d/$dir" "$d/$af" "$SRC" \
      || { echo "AMARAN: $label gagal dijana"; rm -rf "$SRC/CusRomThemed$label"; }
  else
    echo "AMARAN: $label gagal dimuat turun -> dilangkau"
  fi
  rm -rf "$d"
done
rm -rf "$W"
exit 0
