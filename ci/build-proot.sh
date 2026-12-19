#!/bin/bash
# Membangun proot statis ARM64 dari sumbernya. Dijalankan di runner ARM64 GitHub.
set -euxo pipefail
mkdir -p out
sudo apt-get update
sudo apt-get install -y build-essential libtalloc-dev git file
rm -rf /tmp/proot-src
git clone --depth 1 https://github.com/proot-me/proot.git /tmp/proot-src
cd /tmp/proot-src/src
ls
grep -n "LDFLAGS\|LDLIBS\|talloc" GNUmakefile | head -30 || true

build() { make clean >/dev/null 2>&1 || true; make -j2 proot "$@"; }

ok=0
# Percobaan 1, semua flag dikirim lewat LDFLAGS
if build LDFLAGS="-static -ltalloc -Wl,-z,noexecstack" CFLAGS="-O2 -D_FILE_OFFSET_BITS=64 -D_GNU_SOURCE -I. -I../src"; then ok=1; fi
# Percobaan 2, sisipkan -static langsung ke makefile
if [ $ok = 0 ]; then
  sed -i 's/^LDFLAGS\(.*\)+=/LDFLAGS\1+= -static/' GNUmakefile
  if build; then ok=1; fi
fi
[ $ok = 1 ]
file proot
if ldd proot 2>&1 | grep -q "not a dynamic executable\|statically linked"; then echo STATIS; else ldd proot || true; file proot | grep -q "statically linked"; fi
strip proot
cp proot "$GITHUB_WORKSPACE/out/proot"
ls -la "$GITHUB_WORKSPACE/out"
