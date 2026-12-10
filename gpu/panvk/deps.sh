#!/usr/bin/env bash
# Host packages for gpu/panvk/build.sh on ubuntu-24.04 (Mesa host codegen tools need LLVM + libclc).
set -euo pipefail
sudo apt-get update -qq
# Host (x86_64) Mesa build for codegen tools also needs native libdrm, zlib, expat, zstd and the
# full clang/LLVM 18 dev set (polly + clang resource headers are pulled in by llvm-config/libclc).
PKGS="ninja-build pkg-config bison flex glslang-tools python3-mako python3-yaml python3-ply python3-packaging
  libdrm-dev zlib1g-dev libexpat1-dev libzstd-dev libelf-dev
  llvm-18-dev llvm-18-tools libclang-18-dev libclang-cpp18-dev libclang-common-18-dev clang-18
  libpolly-18-dev libclc-18-dev libllvmspirvlib-18-dev spirv-tools"
# shellcheck disable=SC2086
sudo apt-get install -y -qq $PKGS libspirv-tools-dev 2>/dev/null || sudo apt-get install -y -qq $PKGS
pip3 install --user -q 'meson>=1.7'
echo "$HOME/.local/bin" >> "${GITHUB_PATH:-/dev/null}"
