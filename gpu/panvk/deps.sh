#!/usr/bin/env bash
# Host packages for gpu/panvk/build.sh on ubuntu-24.04 (Mesa host codegen tools need LLVM + libclc).
set -euo pipefail
sudo apt-get update -qq
sudo apt-get install -y -qq ninja-build pkg-config bison flex glslang-tools python3-mako python3-yaml python3-ply \
  llvm-18-dev libclang-18-dev libclang-cpp18-dev libclc-18-dev libllvmspirvlib-18-dev spirv-tools \
  libspirv-tools-dev 2>/dev/null || sudo apt-get install -y -qq ninja-build pkg-config bison flex glslang-tools \
  python3-mako python3-yaml python3-ply llvm-18-dev libclang-18-dev libclang-cpp18-dev libclc-18-dev \
  libllvmspirvlib-18-dev spirv-tools
pip3 install --user -q 'meson>=1.7'
echo "$HOME/.local/bin" >> "${GITHUB_PATH:-/dev/null}"
