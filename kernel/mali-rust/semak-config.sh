#!/bin/bash
# Krat diterjemah daripada C yang sudah diproses, jadi setiap CONFIG_ dalam pemandu dan dalam header kernel
# beku pada nilai masa diterjemah. Tolak config yang berbeza (kecuali hasil kuar compiler).
# Guna: semak-config.sh <kout/.config>
set -euo pipefail
H=$(dirname "$(realpath "$0")")
tapis() { grep -E '^(CONFIG_|# CONFIG_)' "$1" | grep -vE 'CONFIG_(CC_|CLANG_VERSION|GCC_VERSION|LD_VERSION|LLD_VERSION|AS_|LD_|TOOLS_SUPPORT|HAVE_|ARCH_SUPPORTS)' | LC_ALL=C sort; }
diff <(xz -dc "$H/config.xz" | tapis /dev/stdin) <(tapis "$1") ||
  { echo "::error::config kernel berbeza daripada yang diterjemah ke Rust"; exit 1; }
echo "config sama seperti yang diterjemah"
