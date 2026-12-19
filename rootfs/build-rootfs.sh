#!/bin/bash
# Membangun rootfs Debian ARM64 berisi XFCE bertema macOS. Dijalankan di runner ARM64 GitHub.
set -euxo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
OUT=${OUT:-$PWD/out}
R=$PWD/rootfs-build
mkdir -p "$OUT"
sudo apt-get update
sudo apt-get install -y debootstrap python3-pil xz-utils

sudo rm -rf "$R"
sudo debootstrap --variant=minbase --arch=arm64 --include=ca-certificates,dbus,sudo bookworm "$R" http://deb.debian.org/debian

sudo mount -t proc proc "$R/proc"
sudo mount --bind /dev "$R/dev"
sudo mount --bind /dev/pts "$R/dev/pts"
sudo mount -t sysfs sys "$R/sys"
sudo cp /etc/resolv.conf "$R/etc/resolv.conf"
printf '#!/bin/sh\nexit 101\n' | sudo tee "$R/usr/sbin/policy-rc.d" >/dev/null
sudo chmod +x "$R/usr/sbin/policy-rc.d"

cat <<'SETUP' | sudo tee "$R/tmp/setup.sh" >/dev/null
#!/bin/bash
set -ex
export DEBIAN_FRONTEND=noninteractive
apt-get update
apt-get install -y --no-install-recommends \
  xfwm4 xfdesktop4 xfce4-session xfce4-settings xfconf libxfce4ui-utils thunar xfce4-terminal \
  mousepad xfce4-appfinder xfce4-notifyd firefox-esr tigervnc-standalone-server \
  websockify python3 dbus-x11 x11-xserver-utils x11-utils scrot xdg-utils \
  fonts-inter fonts-dejavu-core fonts-noto-color-emoji librsvg2-common gtk2-engines-murrine \
  gnome-themes-extra adwaita-icon-theme libgl1-mesa-dri libglib2.0-bin \
  git curl wget nano less procps psmisc build-essential python3-pip python3-venv \
  tar xz-utils unzip file sassc libglib2.0-dev-bin libxml2-utils
# Tema bergaya Windows 11 (Fluent, GPL) dipasang dari sumbernya
cd /tmp
git clone --depth 1 https://github.com/vinceliuice/Fluent-gtk-theme.git ws-gtk
(cd ws-gtk && ./install.sh -d /usr/share/themes -c light -t default --tweaks round) || (cd ws-gtk && ./install.sh -d /usr/share/themes -c light -t default) || echo "GAGAL tema GTK"
git clone --depth 1 https://github.com/vinceliuice/Fluent-icon-theme.git ws-icon
(cd ws-icon && ./install.sh -d /usr/share/icons) || echo "GAGAL ikon"
if [ -d ws-icon/cursors/dist ]; then cp -r ws-icon/cursors/dist /usr/share/icons/Fluent-cursors; fi
ls /usr/share/themes | grep -i fluent || true
ls /usr/share/icons | grep -i fluent || true
rm -rf /tmp/ws-gtk /tmp/ws-icon
# Bersih-bersih supaya kecil
apt-get purge -y sassc libglib2.0-dev-bin || true
apt-get autoremove -y --purge || true
apt-get clean
rm -rf /var/lib/apt/lists/* /usr/share/doc/* /usr/share/man/* /usr/share/info/* /var/cache/* /var/log/*
find /usr/share/locale -mindepth 1 -maxdepth 1 ! -name 'en*' ! -name 'id*' ! -name 'locale.alias' -exec rm -rf {} + || true
rm -f /usr/sbin/policy-rc.d /etc/resolv.conf
printf 'nameserver 1.1.1.1\nnameserver 8.8.8.8\n' > /etc/resolv.conf
echo linuxtab > /etc/hostname
printf '127.0.0.1 localhost linuxtab\n' > /etc/hosts
SETUP
sudo chroot "$R" /bin/bash /tmp/setup.sh 2>&1 | tail -n 400
sudo rm -f "$R/tmp/setup.sh"

# Berkas milik kita (skrip start, konfigurasi tema, wallpaper)
sudo cp -a "$HERE/overlay/." "$R/"
sudo mkdir -p "$R/usr/share/backgrounds"
python3 "$HERE/make-wallpaper.py" /tmp/linuxtab.png
sudo cp /tmp/linuxtab.png "$R/usr/share/backgrounds/linuxtab.png"
sudo chmod +x "$R/usr/local/bin/start-desktop" "$R/usr/local/bin/start-x"
# Pilih nama tema yang benar-benar terpasang
GTK=$(ls "$R/usr/share/themes" | grep -i '^Fluent' | grep -i light | grep -vi dark | head -1); GTK=${GTK:-Adwaita}
ICON=$(ls "$R/usr/share/icons" | grep -i '^Fluent$' | head -1); ICON=${ICON:-$(ls "$R/usr/share/icons" | grep -i '^Fluent' | grep -vi 'cursor\|dark' | head -1)}; ICON=${ICON:-Adwaita}
CUR=$(ls "$R/usr/share/icons" | grep -i 'Fluent.*cursor' | head -1); CUR=${CUR:-Adwaita}
echo "TEMA gtk=$GTK ikon=$ICON kursor=$CUR"
for f in $(sudo grep -rl '@GTK@\|@ICON@\|@CURSOR@' "$R/root"); do
  sudo sed -i "s/@GTK@/$GTK/g; s/@ICON@/$ICON/g; s/@CURSOR@/$CUR/g" "$f"
done
echo "gtk=$GTK ikon=$ICON kursor=$CUR" | sudo tee "$R/etc/linuxtab-tema" >/dev/null

sudo umount "$R/sys" "$R/dev/pts" "$R/dev" "$R/proc"
sudo rm -rf "$R"/tmp/* "$R"/run/* "$R/var/tmp"/* || true
sudo du -sh "$R" || true
sudo tar --numeric-owner --exclude="./dev/*" -C "$R" -cf - . | xz -T0 -6 > "$OUT/rootfs.tar.xz"
ls -la "$OUT"
