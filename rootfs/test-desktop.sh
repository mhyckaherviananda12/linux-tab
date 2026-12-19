#!/bin/bash
# Menjalankan desktop persis seperti di aplikasi (proot + start-desktop), lalu mengambil tangkapan layar.
# Memakai proot statis hasil build sendiri, jadi ini menguji rootfs dan skrip, bukan kernel Android.
set -x
W=$PWD/work; SH=$PWD/shots
rm -rf "$W" "$SH"; mkdir -p "$W/rootfs" "$W/run" "$W/shm" "$W/ptmp" "$SH"
PROOT=$PWD/out/proot; chmod +x "$PROOT"
tar --no-same-owner --exclude="./dev/*" -xJf out/rootfs.tar.xz -C "$W/rootfs" || exit 1
chmod -R u+rwX "$W/rootfs" 2>/dev/null
export PROOT_TMP_DIR="$W/ptmp" TMPDIR="$W/ptmp"
P0() { "$PROOT" --link2symlink -0 --kill-on-exit -r "$W/rootfs" -b /dev -b /proc -b /sys \
        -b "$W/shm:/dev/shm" -b "$W/run:/run/linuxtab" -w /root "$@"; }
P() { "$PROOT" --link2symlink --kill-on-exit -r "$W/rootfs" -b /dev -b /proc -b /sys \
        -b "$W/shm:/dev/shm" -b "$W/run:/run/linuxtab" -w /root "$@"; }
HASIL=$SH/hasil.txt; : > "$HASIL"
lulus() { echo "LULUS $1" | tee -a "$HASIL"; }
gagal() { echo "GAGAL $1" | tee -a "$HASIL"; }

P0 /usr/bin/env -i HOME=/root GEOM=1600x1000 DPI=120 PATH=/usr/local/bin:/usr/bin:/bin /usr/local/bin/start-x > "$SH/x.log" 2>&1 &
sleep 3
{ echo "== root palsu"; P0 /usr/bin/env -i PATH=/usr/bin:/bin xset -display :1 q 2>&1 | head -3
  echo "== uid asli"; P /usr/bin/env -i PATH=/usr/bin:/bin bash -c 'id; ls -la /tmp/.X11-unix; xset -display :1 q 2>&1 | head -3'
  ps aux | grep -i -E "xtigervnc|start-x" | grep -v grep; } > "$SH/xdebug.txt" 2>&1
P /usr/bin/env -i HOME=/root LANG=C.UTF-8 PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin \
  GEOM=1600x1000 DPI=120 /usr/local/bin/start-desktop > "$SH/desktop.log" 2>&1 &
PID=$!
UP=0
for i in $(seq 1 120); do
  if (exec 3<>/dev/tcp/127.0.0.1/6080) 2>/dev/null; then UP=1; break; fi
  kill $PID 2>/dev/null; pkill -f start-x 2>/dev/null; pkill -f Xtigervnc 2>/dev/null || break
  sleep 2
done
[ $UP = 1 ] && lulus "port WebSocket 6080 terbuka" || gagal "port WebSocket 6080 tidak terbuka"
sleep 8
snap() { P /usr/bin/env -i HOME=/root DISPLAY=:1 PATH=/usr/bin:/bin scrot -o "/run/linuxtab/$1.png"; cp "$W/run/$1.png" "$SH/" 2>/dev/null && lulus "tangkapan $1" || gagal "tangkapan $1"; }
snap 1-desktop
for app in "xfce4-terminal" "thunar" ; do
  echo "$app" > "$W/run/cmd.fifo"; sleep 10
done
snap 2-aplikasi
P /usr/bin/env -i HOME=/root DISPLAY=:1 PATH=/usr/bin:/bin MOZ_DISABLE_CONTENT_SANDBOX=1 MOZ_FAKE_NO_SANDBOX=1 \
  timeout 90 firefox-esr --headless --screenshot /run/linuxtab/ff.png about:blank > "$SH/firefox.log" 2>&1
[ -f "$W/run/ff.png" ] && lulus "Firefox jalan" || gagal "Firefox tidak jalan"
P /usr/bin/env -i PATH=/usr/bin:/bin python3 --version >> "$HASIL" 2>&1
P /usr/bin/env -i PATH=/usr/bin:/bin ls /usr/share/themes /usr/share/icons > "$SH/tema.txt" 2>&1
grep -qi fluent "$SH/tema.txt" && lulus "tema Fluent terpasang" || gagal "tema Fluent tidak ada"
cp "$W/rootfs/etc/linuxtab-tema" "$SH/"; cp "$W/rootfs/tmp/dbus.log" "$SH/" 2>/dev/null 2>/dev/null
echo "RINGKASAN selesai" >> "$HASIL"
kill $PID 2>/dev/null; pkill -f start-x 2>/dev/null; pkill -f Xtigervnc 2>/dev/null
grep -q "^GAGAL port" "$HASIL" && exit 1
exit 0
