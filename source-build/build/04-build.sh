#!/usr/bin/env bash
# Build ROM / kernel.
#   ./build/04-build.sh rom      -> ROM penuh (zip untuk sideload) + recovery.img
#   ./build/04-build.sh kernel   -> boot.img + dtbo.img sahaja (cepat, untuk test kernel)
#   ./build/04-build.sh clean    -> buang folder out/ (build seterusnya dari kosong)
set -e
source "$(dirname "$0")/common.sh"
need_src
MODE="${1:-rom}"
P="$SRC_DIR/out/target/product/$DEVICE"

"$WS_DIR/build/03-apply-custom.sh" >/dev/null

cd "$SRC_DIR"
export USE_CCACHE=1 CCACHE_EXEC=/usr/bin/ccache
[ "$GAPPS" = "mindthegapps" ] && export WITH_MTG=true

set +e   # envsetup tak suka 'set -e'
source build/envsetup.sh >/dev/null
breakfast "$DEVICE" "$BUILD_VARIANT" || die "breakfast gagal"
set -e

START=$(date +%s)
case "$MODE" in
  rom)    c_info "Build ROM penuh (kali pertama: beberapa jam)..."; m bacon -j"$JOBS" ;;
  kernel) c_info "Build kernel sahaja..."; m bootimage dtboimage -j"$JOBS" ;;
  clean)  m clobber; c_ok "out/ dibuang."; exit 0 ;;
  *) die "Mod tak dikenali: $MODE (guna rom | kernel | clean)" ;;
esac
MIN=$(( ($(date +%s) - START) / 60 ))

STAMP=$(date +%Y%m%d-%H%M)
OUT="$RELEASE_DIR/$STAMP-$MODE"
mkdir -p "$OUT"
for f in boot.img dtbo.img recovery.img vbmeta.img; do [ -f "$P/$f" ] && cp "$P/$f" "$OUT/"; done
if [ "$MODE" = "rom" ]; then
  ZIP=$(ls -t "$P"/lineage-*-"$DEVICE".zip 2>/dev/null | head -1)
  [ -n "$ZIP" ] || die "Zip ROM tak dijumpai dalam $P"
  cp "$ZIP" "$OUT/"
fi
( cd "$OUT" && sha256sum * > SHA256SUMS.txt )
echo "$MODE" > "$OUT/BUILD_TYPE.txt"
ln -sfn "$OUT" "$RELEASE_DIR/latest"

if [ -n "$WINDOWS_COPY_DIR" ]; then
  mkdir -p "$WINDOWS_COPY_DIR/$STAMP-$MODE"
  cp "$OUT"/* "$WINDOWS_COPY_DIR/$STAMP-$MODE/"
  c_ok "Disalin ke Windows: $WINDOWS_COPY_DIR/$STAMP-$MODE"
fi
c_ok "Build $MODE siap dalam ${MIN} minit -> $OUT"
ls -lh "$OUT"
