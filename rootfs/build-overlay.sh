#!/bin/bash
# Lapisan MhyOs di atas Linux dasar, yaitu skrip, setelan, wallpaper, dan pustaka kecil yang dikompilasi. Ikut di dalam APK.
set -euxo pipefail
HERE=$(cd "$(dirname "$0")" && pwd); OUT=${OUT:-$PWD/out}; R=$PWD/rootfs-build; L=$PWD/lapisan
sudo rm -rf "$R" "$L"; mkdir -p "$R" "$L"
sudo tar --numeric-owner --exclude="./dev/*" -xJf "$OUT/rootfs.tar.xz" -C "$R"
sudo mkdir -p "$R/dev"; sudo mount --bind /dev "$R/dev"; sudo mount -t proc proc "$R/proc"
cp -a "$HERE/overlay/." "$L/"
# Program kecil di luar Linux dasar, yaitu suara (PulseAudio), Catatan Tangan (Xournal++), dan Lukis (MyPaint). Isi paketnya
# diambil langsung supaya ikut di APK dan pengguna tidak perlu mengunduh ulang Linux dasar.
sudo cp /etc/resolv.conf "$R/etc/resolv.conf" || true
sudo chroot "$R" bash -c 'apt-get update -q && rm -f /var/cache/apt/archives/*.deb && apt-get install -y -q --no-install-recommends --download-only pulseaudio pulseaudio-utils libasound2-plugins xournalpp mypaint'
mkdir -p debs; cp "$R"/var/cache/apt/archives/*.deb debs/; ls -la debs
for d in debs/*.deb; do
  n=$(dpkg-deb -f "$d" Package)
  # Paket yang sudah ada di Linux dasar tidak ditimpa
  if sudo chroot "$R" dpkg-query -W -f='${Status}' "$n" 2>/dev/null | grep -q 'ok installed'; then echo "lewati $n"; continue; fi
  dpkg-deb -x "$d" isi-deb
done
rm -rf isi-deb/usr/share/{doc,man,info,lintian,bash-completion,zsh,help} isi-deb/usr/share/metainfo isi-deb/etc/{init.d,xdg,dbus-1,apparmor.d} isi-deb/lib/systemd isi-deb/usr/lib/systemd isi-deb/lib/udev
find isi-deb/usr/share/locale -mindepth 1 -maxdepth 1 ! -name id ! -name 'en*' -exec rm -rf {} + 2>/dev/null || true
rm -rf isi-deb/usr/share/mypaint-data/*/backgrounds/{01_kevin,02_check1.png}* 2>/dev/null || true
# Di Linux dasar /lib, /bin, dan /sbin adalah tautan ke /usr, jadi isinya dipindah supaya tautannya tidak tertimpa folder
for f in lib bin sbin; do if [ -d "isi-deb/$f" ]; then mkdir -p "isi-deb/usr/$f"; cp -a "isi-deb/$f/." "isi-deb/usr/$f/"; rm -rf "isi-deb/$f"; fi; done
rm -rf isi-deb/usr/lib/systemd isi-deb/usr/lib/udev isi-deb/var
cp -a -n isi-deb/. "$L/"; ls "$L"; du -sh isi-deb
# X server dengan dukungan pena
TV=3.2.1; curl -fsSL -o turbo.deb "https://github.com/TurboVNC/turbovnc/releases/download/$TV/turbovnc_${TV}_arm64.deb"
dpkg-deb -x turbo.deb isi-turbo; install -m 755 isi-turbo/opt/TurboVNC/bin/Xvnc "$L/usr/local/bin/Xturbo"; mkdir -p "$L/usr/local/share/lisensi"; cp isi-turbo/usr/share/doc/turbovnc*/LICENSE* "$L/usr/local/share/lisensi/turbovnc.txt" 2>/dev/null || true
strip "$L/usr/local/bin/Xturbo" || true
chmod +x "$L"/usr/local/bin/*; chmod 755 "$L/usr/lib/cups/backend/mhyos"
. "$R/etc/linuxtab-tema"
for f in $(grep -rl '@GTK@\|@ICON@\|@CURSOR@' "$L/root"); do sed -i "s/@GTK@/$GTK/g; s/@ICON@/$ICON/g; s/@CURSOR@/$CURSOR/g" "$f"; done
python3 -c "import numpy, PIL" 2>/dev/null || sudo apt-get install -y python3-numpy python3-pil
python3 "$HERE/make-wallpaper.py" /tmp/wallpapers 2560 1600
mkdir -p "$L/usr/share/backgrounds" "$L/usr/local/lib"; cp /tmp/wallpapers/mhyos-*.jpg "$L/usr/share/backgrounds/"; ln -sf mhyos-aurora.jpg "$L/usr/share/backgrounds/linuxtab.png"
sudo cp -a "$L/usr" "$L/etc" "$R/"
sudo chroot "$R" ldd /usr/local/bin/Xturbo /usr/bin/xournalpp /usr/bin/pulseaudio | tee ldd.txt; ! grep 'not found' ldd.txt
sudo chroot "$R" python3 -c 'import gi; gi.require_foreign("cairo")'
sudo chroot "$R" env PYTHONPATH=/usr/lib/python3/dist-packages:/usr/lib/mypaint python3 -c 'import numpy; print("numpy", numpy.__version__); from lib import mypaintlib; print("mypaintlib siap")'
sudo chroot "$R" gcc -O2 -shared -fPIC -o /usr/local/lib/libserialshim.so /usr/local/src/serialshim.c -ldl
sudo chroot "$R" gcc -O2 -shared -fPIC -o /usr/local/lib/mhyos-v4l2.so /usr/local/src/mhyos-v4l2.c -ldl -ljpeg -lpthread
sudo chroot "$R" glib-compile-schemas /usr/share/glib-2.0/schemas
# Cache ikon dan jenis berkas ikut diperbarui, kalau tidak ikon dan berkas milik program di lapisan tidak dikenali
sudo chroot "$R" gtk-update-icon-cache -q -f /usr/share/icons/hicolor; sudo chroot "$R" update-desktop-database -q /usr/share/applications; sudo chroot "$R" update-mime-database /usr/share/mime
mkdir -p "$L/usr/share/mime" "$L/usr/share/icons/hicolor" "$L/usr/share/applications"
sudo cp "$R/usr/share/icons/hicolor/icon-theme.cache" "$L/usr/share/icons/hicolor/"; sudo cp "$R/usr/share/applications/mimeinfo.cache" "$L/usr/share/applications/"
(cd "$R/usr/share/mime" && find . -maxdepth 1 -type f -exec sudo cp {} "$L/usr/share/mime/" \;)
grep -c mypaint-brush-symbolic "$L/usr/share/icons/hicolor/icon-theme.cache"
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
bash "$HERE/ambil-paket.sh"
ls -la "$OUT"
