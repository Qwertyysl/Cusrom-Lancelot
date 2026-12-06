#!/usr/bin/env bash
# Muat turun / kemas kini source LineageOS + device lancelot.
# Kali pertama ambil masa lama (~100GB+ download).
set -e
source "$(dirname "$0")/common.sh"
export PATH="$HOME/bin:$PATH"
command -v repo >/dev/null || die "'repo' tiada. Run ./build/01-setup-host.sh dulu."

mkdir -p "$SRC_DIR"
cd "$SRC_DIR"

if [ ! -d .repo ]; then
  c_info "repo init LineageOS ($ROM_BRANCH)..."
  repo init -u https://github.com/LineageOS/android.git -b "$ROM_BRANCH" --git-lfs --no-clone-bundle
else
  c_info "Source sedia ada — buang customisasi lama sebelum sync..."
  "$WS_DIR/build/03-apply-custom.sh" --revert || true
fi

c_info "Pasang local manifest lancelot..."
mkdir -p .repo/local_manifests
if [ "$GAPPS" = "mindthegapps" ]; then
  sed "s/revision=\"cinnamonbun\"/revision=\"$MTG_BRANCH\"/" \
    "$WS_DIR/manifest/lancelot.xml" > .repo/local_manifests/lancelot.xml
else
  grep -v 'MindTheGapps' "$WS_DIR/manifest/lancelot.xml" > .repo/local_manifests/lancelot.xml
fi

c_info "repo sync (-j$JOBS)... sabar, ini lama."
repo sync -c -j"$JOBS" --force-sync --no-clone-bundle --no-tags --optimized-fetch --prune

c_ok "Sync siap."
"$WS_DIR/build/03-apply-custom.sh"
