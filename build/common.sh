#!/usr/bin/env bash
# Fungsi kongsi untuk semua script build. Jangan run terus.

WS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=/dev/null
source "$WS_DIR/config.env"

c_ok()   { printf '\033[1;32m[OK]\033[0m %s\n' "$*"; }
c_info() { printf '\033[1;36m[..]\033[0m %s\n' "$*"; }
c_warn() { printf '\033[1;33m[!!]\033[0m %s\n' "$*"; }
c_err()  { printf '\033[1;31m[XX]\033[0m %s\n' "$*" >&2; }
die()    { c_err "$*"; exit 1; }

need_src() {
  [ -f "$SRC_DIR/build/envsetup.sh" ] || die "Source belum ada di $SRC_DIR. Run ./build/02-sync.sh dulu."
}
