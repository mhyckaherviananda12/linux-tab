#!/bin/bash
# Membangun proot statis ARM64. Utamakan fork Termux (teruji di Android), cadangannya proot-me upstream.
set -euxo pipefail
mkdir -p out
sudo apt-get update
sudo apt-get install -y build-essential libtalloc-dev git file pkg-config
# swig dan python membuat proot ikut menyertakan ekstensi python yang gagal ditautkan statis
sudo apt-get remove -y swig swig4.0 python3-dev libpython3-dev 2>/dev/null || true
hash -r

build() { make clean >/dev/null 2>&1 || true; make -j2 proot "$@"; }
coba() {  # $1 = url repo
  rm -rf /tmp/proot-src
  git clone --depth 1 "$1" /tmp/proot-src || return 1
  cd /tmp/proot-src/src
  build LDFLAGS="-static" || build LDFLAGS="-static -ltalloc" || { cd /; return 1; }
  file proot | grep -q "statically linked" || { cd /; return 1; }
  ./proot --version | head -3 || true
  strip proot
  cp proot "$GITHUB_WORKSPACE/out/proot"
  echo "$1" > "$GITHUB_WORKSPACE/out/proot-sumber.txt"
  cd /
}
coba https://github.com/termux/proot.git || coba https://github.com/proot-me/proot.git
cat "$GITHUB_WORKSPACE/out/proot-sumber.txt"
ls -la "$GITHUB_WORKSPACE/out"
