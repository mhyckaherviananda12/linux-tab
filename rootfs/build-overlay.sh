#!/bin/bash
# Lapisan MhyOs di atas Linux dasar, yaitu skrip, setelan, wallpaper, dan pustaka kecil yang dikompilasi. Ikut di dalam APK.
set -euxo pipefail
HERE=$(cd "$(dirname "$0")" && pwd); OUT=${OUT:-$PWD/out}; R=$PWD/rootfs-build; L=$PWD/lapisan
sudo rm -rf "$R" "$L"; mkdir -p "$R" "$L"
sudo tar --numeric-owner --exclude="./dev/*" -xJf "$OUT/rootfs.tar.xz" -C "$R"
sudo mkdir -p "$R/dev"; sudo mount --bind /dev "$R/dev"; sudo mount -t proc proc "$R/proc"
cp -a "$HERE/overlay/." "$L/"
chmod +x "$L"/usr/local/bin/*; chmod 755 "$L/usr/lib/cups/backend/mhyos"
. "$R/etc/linuxtab-tema"
for f in $(grep -rl '@GTK@\|@ICON@\|@CURSOR@' "$L/root"); do sed -i "s/@GTK@/$GTK/g; s/@ICON@/$ICON/g; s/@CURSOR@/$CURSOR/g" "$f"; done
python3 -c "import numpy, PIL" 2>/dev/null || sudo apt-get install -y python3-numpy python3-pil
python3 "$HERE/make-wallpaper.py" /tmp/wallpapers 2560 1600
mkdir -p "$L/usr/share/backgrounds" "$L/usr/local/lib"; cp /tmp/wallpapers/mhyos-*.jpg "$L/usr/share/backgrounds/"; ln -sf mhyos-aurora.jpg "$L/usr/share/backgrounds/linuxtab.png"
sudo cp -a "$L/usr" "$R/"
sudo chroot "$R" gcc -O2 -shared -fPIC -o /usr/local/lib/libserialshim.so /usr/local/src/serialshim.c -ldl
sudo chroot "$R" gcc -O2 -shared -fPIC -o /usr/local/lib/mhyos-v4l2.so /usr/local/src/mhyos-v4l2.c -ldl -ljpeg -lpthread
sudo chroot "$R" glib-compile-schemas /usr/share/glib-2.0/schemas
sudo cp "$R"/usr/local/lib/{libserialshim,mhyos-v4l2}.so "$L/usr/local/lib/"
sudo cp "$R/usr/share/glib-2.0/schemas/gschemas.compiled" "$L/usr/share/glib-2.0/schemas/"
sudo chown -R "$(id -u):$(id -g)" "$L"
python3 "$HERE/export-icons.py" "$R" "$HERE/../app/src/main/assets/apps.json" "$OUT/icons" "$ICON"
sudo umount "$R/proc" "$R/dev"; sudo rm -rf "$R"
tar --numeric-owner --owner=0 --group=0 -C "$L" -cf - . | xz -6 > "$OUT/overlay.tar.xz"
python3 - "$OUT" "$HERE/dasar.json" <<'PY'
import json, sys
d = json.load(open(sys.argv[1] + '/dasar.json')); d['cocok'] = json.load(open(sys.argv[2]))['cocok']
json.dump(d, open(sys.argv[1] + '/base.json', 'w'), indent=1)
PY
ls -la "$OUT"
