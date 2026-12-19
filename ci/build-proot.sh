#!/bin/bash
# Membangun proot statis ARM64 dari sumbernya. Dijalankan di runner ARM64 GitHub.
set -euxo pipefail
mkdir -p out
sudo apt-get update
sudo apt-get install -y build-essential libtalloc-dev git file pkg-config
# swig dan python membuat proot ikut menyertakan ekstensi python yang gagal ditautkan statis
sudo apt-get remove -y swig swig4.0 python3-dev libpython3-dev 2>/dev/null || true
hash -r; command -v swig || echo "swig tidak ada"
rm -rf /tmp/proot-src
git clone --depth 1 https://github.com/proot-me/proot.git /tmp/proot-src
cd /tmp/proot-src/src
ls
grep -n "LDFLAGS\|LDLIBS\|talloc" GNUmakefile | head -30 || true

build() { make clean >/dev/null 2>&1 || true; make -j2 proot "$@"; }

ok=0
if build LDFLAGS="-static"; then ok=1; fi
if [ $ok = 0 ]; then
  if build LDFLAGS="-static -ltalloc"; then ok=1; fi
fi
[ $ok = 1 ]
file proot
if ldd proot 2>&1 | grep -q "not a dynamic executable\|statically linked"; then echo STATIS; else ldd proot || true; file proot | grep -q "statically linked"; fi
strip proot
cp proot "$GITHUB_WORKSPACE/out/proot"
ls -la "$GITHUB_WORKSPACE/out"
