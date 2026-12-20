#!/bin/bash
# Mengambil proot buatan Termux (dikompilasi untuk Android, teruji di banyak HP dan tablet) beserta loader dan libtalloc.
set -euxo pipefail
A=app/src/main/assets
B=https://packages.termux.dev/apt/termux-main
T=/tmp/tp; rm -rf "$T"; mkdir -p "$T"
curl -fsSL "$B/dists/stable/main/binary-aarch64/Packages" -o "$T/Packages"
fn() { awk -v p="$1" '$1=="Package:"{x=($2==p)} x&&$1=="Filename:"{print $2; exit}' "$T/Packages"; }
for pkg in proot libtalloc libandroid-shmem; do
  f=$(fn $pkg); echo "$pkg -> $f"; [ -n "$f" ]
  curl -fsSL "$B/$f" -o "$T/$pkg.deb"
  dpkg-deb -x "$T/$pkg.deb" "$T/x"
done
U=$T/x/data/data/com.termux/files/usr
ls -la "$U/bin" "$U/libexec/proot" "$U/lib" | head -40
cp "$U/bin/proot" "$A/proot"
cp "$U/libexec/proot/loader" "$A/proot-loader"
cp -L "$U/lib/libtalloc.so.2" "$A/libtalloc.so.2"
cp -L "$U/lib/libandroid-shmem.so" "$A/libandroid-shmem.so"
for l in "$A/libtalloc.so.2" "$A/libandroid-shmem.so"; do readelf -d "$l" | grep NEEDED || true; done
file "$A/proot" "$A/proot-loader" "$A/libtalloc.so.2" || true
readelf -d "$A/proot" | grep -E "NEEDED|RUNPATH" || true
readelf -l "$A/proot" | grep -i interpreter || true
grep -A1 "^Package: proot$" -m1 "$T/Packages"; awk '$1=="Package:"&&$2=="proot"{x=1} x&&$1=="Version:"{print "versi proot Termux", $2; exit}' "$T/Packages"
