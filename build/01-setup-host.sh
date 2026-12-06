#!/usr/bin/env bash
# Sediakan PC (Ubuntu 22.04/24.04 atau WSL2 Ubuntu) untuk build Android.
# Run sekali sahaja:  ./build/01-setup-host.sh
set -e
source "$(dirname "$0")/common.sh"

c_info "Semak spesifikasi PC..."
RAM_GB=$(awk '/MemTotal/ {printf "%d", $2/1024/1024}' /proc/meminfo)
SWAP_GB=$(awk '/SwapTotal/ {printf "%d", $2/1024/1024}' /proc/meminfo)
mkdir -p "$SRC_DIR"
DISK_GB=$(df -BG --output=avail "$SRC_DIR" | tail -1 | tr -dc '0-9')
echo "    RAM: ${RAM_GB}GB | Swap: ${SWAP_GB}GB | Ruang kosong di $SRC_DIR: ${DISK_GB}GB | CPU: $(nproc) thread"
[ "$RAM_GB" -lt 16 ] && c_warn "RAM < 16GB: build akan sangat perlahan / gagal. Tambah swap (lihat README)."
[ $((RAM_GB + SWAP_GB)) -lt 32 ] && c_warn "RAM + swap < 32GB. Disyorkan sekurang-kurangnya 32GB gabungan."
[ "$DISK_GB" -lt 300 ] && c_warn "Ruang kosong < 300GB. Source + build perlu ~300GB."
if grep -qi microsoft /proc/version; then
  case "$SRC_DIR" in /mnt/*) die "SRC_DIR di /mnt/* (drive Windows). Tukar ke folder Linux contoh \$HOME/lancelot/src.";; esac
  c_info "WSL2 dikesan — OK."
fi

c_info "Pasang pakej yang diperlukan (perlu sudo)..."
sudo apt-get update
sudo apt-get install -y \
  bc bison build-essential ccache curl flex g++-multilib gcc-multilib git git-lfs gnupg gperf \
  imagemagick protobuf-compiler python3-protobuf lib32readline-dev lib32z1-dev libdw-dev libelf-dev \
  lz4 libsdl1.2-dev libssl-dev libxml2 libxml2-utils lzop pngcrush rsync schedtool squashfs-tools \
  xsltproc zip unzip zlib1g-dev python-is-python3 openjdk-17-jdk-headless
git lfs install

c_info "Pasang tool 'repo'..."
mkdir -p "$HOME/bin"
curl -fsSL https://storage.googleapis.com/git-repo-downloads/repo -o "$HOME/bin/repo"
chmod a+x "$HOME/bin/repo"
if ! grep -q 'HOME/bin' "$HOME/.profile" 2>/dev/null; then
  echo 'if [ -d "$HOME/bin" ] ; then PATH="$HOME/bin:$PATH"; fi' >> "$HOME/.profile"
fi
export PATH="$HOME/bin:$PATH"

c_info "Tetapan ccache (${CCACHE_SIZE})..."
ccache -M "$CCACHE_SIZE" >/dev/null
grep -q 'USE_CCACHE' "$HOME/.bashrc" || cat >> "$HOME/.bashrc" <<'EOF'
export USE_CCACHE=1
export CCACHE_EXEC=/usr/bin/ccache
EOF

if [ -z "$(git config --global user.email)" ]; then
  c_warn "Git belum ada identiti. Isi sekarang (boleh guna apa-apa):"
  read -rp "  Nama: " GN; read -rp "  Email: " GE
  git config --global user.name "$GN"; git config --global user.email "$GE"
fi
git config --global color.ui auto

c_ok "PC dah sedia. Tutup & buka semula terminal, kemudian run: ./build/02-sync.sh"
