#!/usr/bin/env bash
# Pasang customisasi workspace ke dalam source tree.
#   ./build/03-apply-custom.sh            -> pasang
#   ./build/03-apply-custom.sh --revert   -> buang (supaya repo sync bersih)
# Selamat dirun berkali-kali.
set -e
source "$(dirname "$0")/common.sh"
need_src
cd "$SRC_DIR"

MARK="# lancelot-custom-kernel"
BOARD="device/xiaomi/lancelot/BoardConfig.mk"
KCFG="kernel/xiaomi/mt6768/arch/arm64/configs/vendor/custom.config"

revert() {
  [ -f "$BOARD" ] && sed -i "/$MARK/d" "$BOARD"
  rm -f "$KCFG"
  [ -d vendor/gapps/.git ] && git -C vendor/gapps checkout -q -- . || true
  rm -rf vendor/extra
}

if [ "${1:-}" = "--revert" ]; then
  revert; c_ok "Customisasi dibuang dari source."; exit 0
fi

revert   # mula dari keadaan bersih

# 1) vendor/extra -> dimuatkan automatik oleh LineageOS
mkdir -p vendor/extra
cp "$WS_DIR/vendor_extra/"* vendor/extra/
c_ok "vendor/extra dipasang"

# 2) Kernel custom
if [ "$KERNEL_CUSTOM" = "1" ]; then
  cp "$WS_DIR/../kernel/custom.config" "$KCFG"
  echo "TARGET_KERNEL_CONFIG += vendor/custom.config $MARK" >> "$BOARD"
  c_ok "Config kernel custom dipasang (kernel/custom.config)"
else
  c_info "KERNEL_CUSTOM=0 — guna kernel LineageOS asal"
fi

# 3) Debloat GApps
if [ "$GAPPS" = "mindthegapps" ]; then
  [ -d vendor/gapps ] || die "vendor/gapps tiada. Run ./build/02-sync.sh semula."
  python3 "$WS_DIR/build/patch_gapps.py" vendor/gapps "$GAPPS_REMOVE"
fi

c_ok "Customisasi siap. Seterusnya: ./build/04-build.sh rom"
