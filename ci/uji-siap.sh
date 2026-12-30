# Sebelum aplikasi dibuka. Pertama uji pemasangan sungguhan memakai Linux tiruan yang kecil, lalu siapkan server layar di komputer uji.
# Layar kecil, karena GPU emulator dikerjakan prosesor
adb shell wm size 1280x900; adb shell wm density 160; adb shell settings put global animator_duration_scale 1
RA() { adb shell "run-as $PKG sh -c '$1'"; }
W=$(mktemp -d); mkdir -p "$W/d/usr/bin" "$W/d/root/.config" "$W/d/etc" "$W/d/usr/lib/x"
echo satu > "$W/d/etc/isi"; echo bawaan > "$W/d/root/.config/a"; head -c 40000000 /dev/urandom > "$W/d/usr/lib/x/besar"; ln "$W/d/etc/isi" "$W/d/usr/bin/keras"
dasar() { # dasar <id>
  tar -C "$W/d" -cf "$W/r.tar" . && xz -f -T0 -1 --block-size=8MiB "$W/r.tar"
  printf '{"id":"%s","url":"http://127.0.0.1:8099/r.tar.xz","size":%s,"sha256":"%s","terpasang":60000000,"cocok":["lama-1"]}' "$1" "$(stat -c%s "$W/r.tar.xz")" "$(sha256sum "$W/r.tar.xz" | cut -d' ' -f1)" > "$W/base.json"
  adb push "$W/base.json" /data/local/tmp/uji-base.json >/dev/null; adb shell chmod 644 /data/local/tmp/uji-base.json
  RA "mkdir -p files; cp /data/local/tmp/uji-base.json files/uji-base.json"
}
(cd "$W" && python3 -m http.server 8099 --bind 127.0.0.1 >/dev/null 2>&1 &)
adb reverse tcp:8099 tcp:8099
tunggu_dasar() { for i in $(seq 1 90); do [ "$(RA "cat files/rootfs/.installed" 2>/dev/null | tr -d '\r')" = "$1" ] && RA "test -f files/rootfs/.lapisan" && return 0; sleep 1; done; return 1; }
dasar uji-1
adb shell am start -n $PKG/.MainActivity >/dev/null; sleep 5; layar 00_mengunduh
tunggu_dasar uji-1 && lulus "Linux dasar diunduh dan dipasang di Android" || gagal "Linux dasar tidak terpasang"
[ "$(RA "cat files/rootfs/usr/bin/keras" | tr -d '\r')" = satu ] && lulus "tautan keras terbaca" || gagal "tautan keras"
RA "test -x files/rootfs/usr/local/bin/winlist -a -f files/rootfs/usr/local/lib/mhyos-v4l2.so" && lulus "lapisan MhyOs terpasang" || gagal "lapisan MhyOs tidak terpasang"
RA "echo punyaku > files/rootfs/root/tugas.txt; echo ubahan > files/rootfs/root/.config/a"
adb shell am force-stop $PKG; echo dua > "$W/d/etc/isi"; dasar uji-2
adb shell am start -n $PKG/.MainActivity >/dev/null
tunggu_dasar uji-2 && [ "$(RA "cat files/rootfs/etc/isi" | tr -d '\r')" = dua ] && lulus "Linux dasar diganti" || gagal "Linux dasar tidak diganti"
[ "$(RA "cat files/rootfs/root/tugas.txt files/rootfs/root/.config/a" | tr -d '\r' | tr '\n' ' ')" = "punyaku ubahan " ] && lulus "berkas pengguna tetap ada setelah Linux diganti" || gagal "berkas pengguna hilang"
RA "test -e files/rootfs.tar.xz" && gagal "sisa unduhan tidak dihapus" || lulus "sisa unduhan dihapus"
adb shell am force-stop $PKG

# Paket tambahan kecil tiruan
mkdir -p "$W/p/opt/arduino/hardware/esp32"; echo core > "$W/p/opt/arduino/hardware/esp32/isi"; tar -C "$W/p" -cf "$W/p.tar" . && xz -f -T2 "$W/p.tar"
printf '[{"id":"esp32","nama":"ESP32","ket":"Uji","butuh":"","versi":"1","otomatis":true,"folder":["opt/arduino/hardware/esp32"],"url":"http://127.0.0.1:8099/p.tar.xz","size":%s,"sha256":"%s","terpasang":1000}]' "$(stat -c%s "$W/p.tar.xz")" "$(sha256sum "$W/p.tar.xz" | cut -d' ' -f1)" > "$W/paket.json"
adb push "$W/paket.json" /data/local/tmp/uji-paket.json >/dev/null; adb shell chmod 644 /data/local/tmp/uji-paket.json; RA "cp /data/local/tmp/uji-paket.json files/uji-paket.json"

# Server layar sungguhan di komputer uji
sudo mkdir -p /run/linuxtab; sudo chmod 777 /run/linuxtab; export DISPLAY=:1
curl -fsSL -o "$W/t.deb" https://github.com/TurboVNC/turbovnc/releases/download/3.2.1/turbovnc_3.2.1_amd64.deb && dpkg-deb -x "$W/t.deb" "$W/tv"
("$W/tv/opt/TurboVNC/bin/Xvnc" :1 -geometry 1600x1000 -depth 24 -securitytypes none -localhost -rfbport 5901 -alwaysshared -ac -dpi 120 -virtualtablet -deferupdate 2 > "$OUT/x.log" 2>&1 &); sleep 2
eval "$(dbus-launch --sh-syntax)"; xfconf-query -c xfwm4 -p /general/margin_bottom -n -t int -s 75
(xfwm4 --compositor=off > /dev/null 2>&1 &); sleep 1; xsetroot -solid '#2060c0'
(python3 rootfs/overlay/usr/local/bin/winlist > /dev/null 2>&1 &)
(xterm -title Isi -geometry 90x30+200+150 -bg '#ff8000' -fg black -sl 3000 -e sh -c 'seq 1 2000; exec cat' &); sleep 2
adb reverse tcp:5901 tcp:5901
jendela() { adb push /run/linuxtab/windows.json /data/local/tmp/w.json >/dev/null 2>&1; adb shell chmod 644 /data/local/tmp/w.json; RA "mkdir -p files/run; cp /data/local/tmp/w.json files/run/windows.json"; }
RA "mkdir -p files; touch files/uji-layar"; jendela
