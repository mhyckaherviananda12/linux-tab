#!/bin/bash
# Uji Pemasang dan VncClient di komputer. CP berisi commons-compress dan xz.
set -e
cd "$(dirname "$0")/.."; W=$(mktemp -d); O=$W/kelas; mkdir -p "$O" "$W/a/usr/bin" "$W/a/usr/lib/dri" "$W/a/root/Arduino" "$W/b/usr/bin" "$W/b/root"
CP=${CP:-/usr/share/java/commons-compress.jar:/usr/share/java/xz.jar:/usr/share/java/commons-io.jar:/usr/share/java/commons-lang3.jar}
echo halo > "$W/a/usr/bin/halo"; chmod 755 "$W/a/usr/bin/halo"; echo inti > "$W/a/usr/lib/dri/a.so"; ln "$W/a/usr/lib/dri/a.so" "$W/a/usr/lib/dri/b.so"; ln "$W/a/usr/lib/dri/a.so" "$W/a/usr/bin/jauh"
echo bawaan > "$W/a/root/.setelan"; echo b > "$W/a/root/Arduino/bawaan.txt"; head -c 3000000 /dev/urandom > "$W/a/usr/isi"
echo "versi dua" > "$W/b/usr/bin/halo"; echo bawaan2 > "$W/b/root/.setelan"; echo baru > "$W/b/root/.baru"
python3 - "$W" <<'PY'
import tarfile, sys, io
w = sys.argv[1]
t = tarfile.open(w + '/a.tar', 'w')
for n in ('usr/lib', 'usr/bin', 'root', 'usr/isi'): t.add(w + '/a/' + n, './' + n)
i = tarfile.TarInfo('../nakal'); i.size = 1; t.addfile(i, io.BytesIO(b'x')); t.close()
t = tarfile.open(w + '/b.tar.xz', 'w:xz'); t.add(w + '/b', '.'); t.close()
PY
xz -T2 --block-size=400000 "$W/a.tar"
javac -proc:none -cp "$CP" -d "$O" app/src/main/java/app/linuxtab/{Pemasang,VncClient}.java ci/java/UjiPemasang.java
java -cp "$O:$CP" app.linuxtab.UjiPemasang "$W/w$(mkdir -p "$W/w")" "$W/a.tar.xz" "$W/b.tar.xz"
rm -rf "$W"
