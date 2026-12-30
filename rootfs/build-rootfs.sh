#!/bin/bash
# Membangun Linux dasar (Debian ARM64, XFCE, dan semua aplikasi). Besar dan jarang berubah, jadi diterbitkan sekali per versi
# di rilis dasar-N. Naikkan versi di rootfs/dasar.json bila berkas ini diubah. Skrip dan tampilan MhyOs ada di build-overlay.sh.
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

# Unduh VSCodium dan Arduino IDE 2 (ARM64) dari rilis GitHub resminya, di luar chroot supaya bisa memakai token runner
DL=/tmp/dl; rm -rf "$DL"; mkdir -p "$DL"
url=$(gh api repos/VSCodium/vscodium/releases/latest --jq '.assets[] | select(.name|test("_arm64\\.deb$")) | .browser_download_url' | head -1 || true)
echo "VSCODIUM $url"
[ -n "$url" ] && curl -fsSL "$url" -o "$DL/codium.deb" || echo "GAGAL unduh VSCodium"
gh api repos/arduino/arduino-ide/releases/latest --jq '.assets[].name' || true
aurl=$(gh api repos/arduino/arduino-ide/releases/latest --jq '.assets[] | select(.name|test("(?i)linux.*(arm64|aarch64).*(appimage|zip)$")) | .browser_download_url' | head -1 || true)
echo "ARDUINO $aurl"
if [ -n "$aurl" ]; then
  case "$aurl" in
    *.zip|*.ZIP) curl -fsSL "$aurl" -o "$DL/a.zip" && (cd "$DL" && unzip -q a.zip -d ard && mv ard/* arduino-ide 2>/dev/null || mv ard arduino-ide) ;;
    *) curl -fsSL "$aurl" -o "$DL/a.AppImage" && chmod +x "$DL/a.AppImage" && (cd "$DL" && ./a.AppImage --appimage-extract >/dev/null && mv squashfs-root arduino-ide) ;;
  esac
fi
ls "$DL" "$DL/arduino-ide" 2>/dev/null | head -20 || true
if [ ! -d "$DL/arduino-ide" ]; then
  curl -fsSL https://downloads.arduino.cc/arduino-1.8.19-linuxaarch64.tar.xz -o "$DL/ard.tar.xz" && mkdir -p "$DL/ard" && tar -xJf "$DL/ard.tar.xz" -C "$DL/ard" && mv "$DL"/ard/arduino-1.8.19 "$DL/arduino" || echo "GAGAL unduh Arduino 1.8.19"
fi
if [ -d "$DL/arduino" ]; then sudo mkdir -p "$R/opt"; sudo cp -a "$DL/arduino" "$R/opt/arduino"; fi
[ -f "$DL/codium.deb" ] && sudo cp "$DL/codium.deb" "$R/tmp/codium.deb"
if [ -d "$DL/arduino-ide" ]; then sudo mkdir -p "$R/opt"; sudo cp -a "$DL/arduino-ide" "$R/opt/arduino-ide"; fi

cat <<'SETUP' | sudo tee "$R/tmp/setup.sh" >/dev/null
#!/bin/bash
set -ex
export DEBIAN_FRONTEND=noninteractive
apt-get update
apt-get install -y --no-install-recommends \
  xfwm4 xfdesktop4 xfce4-session xfce4-settings xfconf libxfce4ui-utils thunar thunar-volman xfce4-terminal \
  mousepad xfce4-appfinder xfce4-notifyd xfce4-taskmanager tigervnc-standalone-server \
  python3 python3-xlib dbus-x11 x11-xserver-utils x11-utils wmctrl xdotool scrot xdg-utils \
  fonts-inter fonts-dejavu-core fonts-noto-color-emoji fonts-liberation2 fonts-crosextra-carlito fonts-crosextra-caladea \
  librsvg2-common gtk2-engines-murrine gnome-themes-extra adwaita-icon-theme hicolor-icon-theme libgl1-mesa-dri libglib2.0-bin \
  git curl wget nano less procps psmisc build-essential python3-pip python3-venv python3-tk \
  tar xz-utils unzip zip file sassc libglib2.0-dev-bin libxml2-utils \
  chromium libreoffice-writer libreoffice-calc libreoffice-impress libreoffice-gtk3
# Paket tambahan dipasang satu per satu supaya satu yang gagal tidak menggagalkan semuanya
for p in cups-daemon cups-client ghostscript libjpeg62-turbo-dev v4l-utils python3-pil python3-pil.imagetk python3-numpy chromium-l10n libreoffice-style-colibre libreoffice-l10n-id galculator ristretto tumbler drawing celluloid thonny gvfs; do
  apt-get install -y --no-install-recommends "$p" || echo "GAGAL paket $p"
done
# VSCodium (dari rilis resminya) dan Arduino IDE
if [ -f /tmp/codium.deb ]; then apt-get install -y --no-install-recommends /tmp/codium.deb || echo "GAGAL pasang VSCodium"; rm -f /tmp/codium.deb; fi
if [ ! -d /opt/arduino-ide ] && [ ! -x /opt/arduino/arduino ]; then
  echo "Arduino resmi tidak tersedia, pakai Arduino IDE dari Debian"
  apt-get install -y --no-install-recommends arduino || echo "GAGAL pasang arduino"
fi
# Tema bergaya Windows 11 (Fluent, GPL) dipasang dari sumbernya
cd /tmp
git clone --depth 1 https://github.com/vinceliuice/Fluent-gtk-theme.git ws-gtk
(cd ws-gtk && ./install.sh -d /usr/share/themes -t default --tweaks round) || (cd ws-gtk && ./install.sh -d /usr/share/themes -t default) || echo "GAGAL tema GTK"
git clone --depth 1 https://github.com/vinceliuice/Fluent-icon-theme.git ws-icon
(cd ws-icon && ./install.sh -d /usr/share/icons) || echo "GAGAL ikon"
if [ -d ws-icon/cursors/dist ]; then cp -r ws-icon/cursors/dist /usr/share/icons/Fluent-cursors; fi
ls /usr/share/themes | grep -i fluent || true
ls /usr/share/icons | grep -i fluent || true
rm -rf /tmp/ws-gtk /tmp/ws-icon
# Bersih-bersih supaya kecil
apt-get purge -y sassc libglib2.0-dev-bin || true
find /usr/lib/chromium/locales -name "*.pak" ! -name "en-US.pak" ! -name "id.pak" -delete 2>/dev/null || true
apt-get autoremove -y --purge || true
apt-get clean
rm -rf /var/lib/apt/lists/* /usr/share/doc/* /usr/share/man/* /usr/share/info/* /var/cache/* /var/log/*
find /usr/share/locale -mindepth 1 -maxdepth 1 ! -name 'en*' ! -name 'id*' ! -name 'locale.alias' -exec rm -rf {} + || true
rm -f /usr/sbin/policy-rc.d /etc/resolv.conf
printf 'nameserver 1.1.1.1\nnameserver 8.8.8.8\n' > /etc/resolv.conf
echo mhyos > /etc/hostname
printf '127.0.0.1 localhost mhyos\n' > /etc/hosts
SETUP
sudo chroot "$R" /bin/bash /tmp/setup.sh 2>&1 | tail -n 400
sudo rm -f "$R/tmp/setup.sh"

# CUPS bawaan Debian tidak dipakai, MhyOs menyalakan cupsd sendiri tanpa root
sudo rm -f "$R"/etc/systemd/system/*/cups* 2>/dev/null || true
sudo chroot "$R" python3 -m pip install --break-system-packages -q pyserial esptool || true
sudo chroot "$R" python3 -m pip install --break-system-packages -q opencv-python || echo "GAGAL pasang opencv-python"
sudo chroot "$R" rm -rf /root/.cache/pip
for f in "$R"/usr/share/applications/arduino*.desktop; do [ -f "$f" ] && sudo sed -i 's#^Exec=arduino#Exec=/usr/local/bin/arduino-ide#' "$f"; done
for f in "$R"/usr/share/applications/codium*.desktop; do [ -f "$f" ] && sudo sed -i 's#/usr/share/codium/codium#/usr/local/bin/codium#g' "$f"; done
# Ikon Arduino IDE 2 ke tema hicolor; bila memakai Arduino dari Debian, sembunyikan peluncur buatan kita yang ganda
if [ -d "$R/opt/arduino-ide" ]; then
  ic=$(sudo find "$R/opt/arduino-ide" -maxdepth 4 -name '*.png' | grep -i -E 'arduino|icon' | head -1 || true)
  if [ -n "$ic" ]; then sudo mkdir -p "$R/usr/share/icons/hicolor/512x512/apps"; sudo cp "$ic" "$R/usr/share/icons/hicolor/512x512/apps/arduino-ide.png"; fi
elif [ -x "$R/opt/arduino/arduino" ]; then
  sudo mkdir -p "$R/usr/share/icons/hicolor/128x128/apps"
  sudo cp "$R/opt/arduino/lib/icons/128x128/apps/arduino.png" "$R/usr/share/icons/hicolor/128x128/apps/arduino-ide.png" 2>/dev/null || true
  sudo chroot "$R" ln -sf /opt/arduino/arduino-builder /usr/local/bin/arduino-builder
  sudo chmod +x "$R/opt/arduino/arduino" "$R/opt/arduino/arduino-builder" "$R"/opt/arduino/java/bin/* 2>/dev/null || true
  ls -la "$R/opt/arduino" | head -20
fi
# Pilih nama tema yang benar-benar terpasang
GTK=$(ls "$R/usr/share/themes" | grep -i '^Fluent' | grep -i light | grep -vi dark | head -1); GTK=${GTK:-Adwaita}
ICON=$(ls "$R/usr/share/icons" | grep -i '^Fluent$' | head -1); ICON=${ICON:-$(ls "$R/usr/share/icons" | grep -i '^Fluent' | grep -vi 'cursor\|dark' | head -1)}; ICON=${ICON:-Adwaita}
CUR=$(ls "$R/usr/share/icons" | grep -i 'Fluent.*cursor' | head -1); CUR=${CUR:-Adwaita}
GTK_DARK=$(ls "$R/usr/share/themes" | grep -i '^Fluent' | grep -i 'dark$' | grep -vi compact | head -1); GTK_DARK=${GTK_DARK:-$GTK}
ICON_DARK=$(ls "$R/usr/share/icons" | grep -i '^Fluent-dark$' | head -1); ICON_DARK=${ICON_DARK:-$ICON}
ls "$R/usr/share/themes" "$R/usr/share/icons"
echo "TEMA gtk=$GTK gelap=$GTK_DARK ikon=$ICON ikon-gelap=$ICON_DARK kursor=$CUR"
printf 'GTK=%s\nGTK_DARK=%s\nICON=%s\nICON_DARK=%s\nCURSOR=%s\n' "$GTK" "$GTK_DARK" "$ICON" "$ICON_DARK" "$CUR" | sudo tee "$R/etc/linuxtab-tema" >/dev/null
# Buang yang tidak terpakai di tablet. Driver layar cukup satu (swrast), sisanya salinan yang sama untuk perangkat lain.
D="$R/usr/lib/aarch64-linux-gnu/dri"
for f in "$D"/*_dri.so; do case "$f" in */swrast_dri.so) ;; *) sudo rm -f "$f" ;; esac; done
sudo rm -f "$R/usr/lib/chromium/libVkLayer_khronos_validation.so" "$R"/usr/bin/*lto-dump* "$R/usr/lib/udev/hwdb.bin" "$R/usr/share/codium/LICENSES.chromium.html" "$R/usr/share/codium/bin/codium-tunnel"
sudo rm -rf "$R/usr/lib/udev/hwdb.d" "$R/usr/share/i18n" "$R/opt/arduino/hardware/arduino/avr/firmwares"
sudo find "$R/usr/share/codium/locales" -name '*.pak' ! -name 'en-US.pak' ! -name 'id.pak' -delete || true
sudo find "$R/usr/lib/gcc" "$R/usr/lib/aarch64-linux-gnu" \( -name 'lib[athlu]*san.a' -o -name 'lib[athlu]*san.so*' \) -delete || true
# Catat versi aplikasi yang terpasang
sudo chroot "$R" /bin/bash -c 'dpkg-query -W -f "\${Package} \${Version}\n" chromium codium libreoffice-writer arduino thonny vlc galculator drawing ristretto 2>/dev/null; ls /opt 2>/dev/null' | sudo tee "$R/etc/linuxtab-aplikasi" || true

sudo umount "$R/sys" "$R/dev/pts" "$R/dev" "$R/proc"
sudo rm -rf "$R"/tmp/* "$R"/run/* "$R/var/tmp"/* || true
sudo du -sh "$R" || true
sudo tar --numeric-owner --exclude="./dev/*" -C "$R" -cf - . | xz -T0 -6 --block-size=24MiB > "$OUT/rootfs.tar.xz"
V=$(python3 -c "import json;print(json.load(open('$HERE/dasar.json'))['versi'])")
python3 - "$OUT/rootfs.tar.xz" "$V" "$(sudo du -s --apparent-size -B1 "$R" | cut -f1)" > "$OUT/dasar.json" <<'PY'
import hashlib, json, os, sys
f, v, besar = sys.argv[1:]
h = hashlib.sha256()
with open(f, 'rb') as i:
    for b in iter(lambda: i.read(1 << 20), b''): h.update(b)
print(json.dumps({'id': 'dasar-' + v, 'url': 'https://github.com/%s/releases/download/dasar-%s/rootfs.tar.xz' % (os.environ['GITHUB_REPOSITORY'], v),
                  'size': os.path.getsize(f), 'sha256': h.hexdigest(), 'terpasang': int(besar)}, indent=1))
PY
cat "$OUT/dasar.json"
sudo rm -rf "$R"
