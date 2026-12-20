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
P1() { "$PROOT" --link2symlink --kill-on-exit -r "$W/rootfs" -b /dev -b /proc -b /sys \
        -b "$W/shm:/dev/shm" -b "$W/run:/run/linuxtab" -w /root "$@"; }
# proot uji di server CI kadang gagal memuat libc saat baru dijalankan (kode 127). Ulangi sampai tiga kali.
P() { local i rc; for i in 1 2 3; do P1 "$@"; rc=$?; [ $rc != 127 ] && return $rc; sleep 1; done; return $rc; }
HASIL=$SH/hasil.txt; : > "$HASIL"
lulus() { echo "LULUS $1" | tee -a "$HASIL"; }
gagal() { echo "GAGAL $1" | tee -a "$HASIL"; }

# Papan Arduino tiruan, berperan sebagai sisi Android jembatan USB
python3 "$PWD/ci/fake-usb.py" "$SH/usb-papan.log" 7010 stk > "$SH/usb-papan.err" 2>&1 &
FAKE=$!
# Kamera tiruan, berperan sebagai sisi Android jembatan kamera
python3 "$PWD/ci/fake-camera.py" 8090 "$SH/kamera.log" > "$SH/kamera.err" 2>&1 &
FAKECAM=$!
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
  kill -0 $PID 2>/dev/null || break
  sleep 2
done
[ $UP = 1 ] && lulus "port WebSocket 6080 terbuka" || gagal "port WebSocket 6080 tidak terbuka"
sleep 8
snap() { P /usr/bin/env -i HOME=/root DISPLAY=:1 PATH=/usr/bin:/bin scrot -o "/run/linuxtab/$1.png"; cp "$W/run/$1.png" "$SH/" 2>/dev/null && lulus "tangkapan $1" || gagal "tangkapan $1"; }
snap 1-desktop
PE() { P /usr/bin/env -i HOME=/root LANG=C.UTF-8 DISPLAY=:1 USER=user PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin "$@"; }
WJ="$W/run/windows.json"
[ -f "$WJ" ] && python3 -c "import json;json.load(open('$WJ'))" && lulus "daftar jendela (winlist) berjalan" || gagal "daftar jendela (winlist) tidak ada"
semua() { python3 -c "import json;print(','.join(w['id'] for w in json.load(open('$WJ')).get('w',[])))" 2>/dev/null; }
python3 -c "
import json
for a in json.load(open('$PWD/app/src/main/assets/apps.json'))['apps']:
    if a.get('test'): print(a['id']+'|'+a['cmd']+'|'+a['cls'])
" > "$W/apps.txt"
while IFS='|' read -r -u 3 id cmd cls; do
  before=$(semua)
  PE wmctrl -l </dev/null 2>/dev/null | awk '{print $1}' > "$W/wm-before.txt"; echo none >> "$W/wm-before.txt"
  t0=$(date +%s); wid=""
  echo "$cmd" > "$W/run/cmd.fifo"
  for i in $(seq 1 90); do
    wid=$(python3 - "$WJ" "$cls" "$before" <<'PY'
import json, re, sys
try: d = json.load(open(sys.argv[1]))
except Exception: sys.exit(1)
old = set(sys.argv[3].split(','))
for w in d.get('w', []):
    if re.search(sys.argv[2], w['cls'], re.I) and w['id'] not in old:
        print(w['id']); break
PY
)
    [ -n "$wid" ] && break
    sleep 1
  done
  dt=$(( $(date +%s) - t0 ))
  { echo "== $id"; PE wmctrl -lx; cat "$WJ"; echo; } >> "$SH/wm.txt" 2>&1 </dev/null
  if [ -n "$wid" ]; then
    sleep 6
    snap "app-$id"
    lulus "aplikasi $id terbuka dalam $dt detik"
  else
    snap "app-$id-gagal"
    gagal "aplikasi $id tidak memunculkan jendela dalam $dt detik"
  fi
  # Tutup semua jendela baru supaya uji berikutnya bersih
  # Tutup hanya jendela yang muncul sesudah aplikasi ini dibuka (daftar dari wmctrl sendiri)
  baru() { PE wmctrl -l </dev/null 2>/dev/null | awk '{print $1}' | grep -vxF -f "$W/wm-before.txt"; }
  for w in $(baru); do PE wmctrl -ic "$w" </dev/null 2>/dev/null; done
  sleep 4
  case "$id" in writer|calc|impress) pat='[s]office';; arduino) pat='[o]pt/arduino';; codium) pat='[s]hare/codium';; *) pat="[${cmd:0:1}]$(echo "${cmd:1}" | awk '{print $1}')";; esac
  PE pkill -f "$pat" </dev/null 2>/dev/null
  sleep 2
done 3< "$W/apps.txt"
cp "$WJ" "$SH/windows.json" 2>/dev/null

# Uji fungsi
PE bash -c 'pkill -x soffice.bin; sleep 2; cd /tmp && printf "Halo dari MhyOs\n" > uji.txt && timeout 120 soffice --headless --convert-to docx uji.txt && timeout 120 soffice --headless --convert-to pdf uji.docx && ls -la uji.docx uji.pdf' > "$SH/office.log" 2>&1
[ -f "$W/rootfs/tmp/uji.pdf" ] && lulus "LibreOffice membuat docx dan pdf" || gagal "LibreOffice gagal mengonversi"
PE bash -c 'printf "<h1 style=\"font-family:Inter\">Chromium jalan</h1>" > /tmp/uji.html; timeout 90 chromium --headless --no-sandbox --disable-gpu --screenshot=/run/linuxtab/chromium-headless.png --window-size=1000,600 file:///tmp/uji.html' > "$SH/chromium.log" 2>&1
[ -f "$W/run/chromium-headless.png" ] && lulus "Chromium merender halaman" || gagal "Chromium gagal merender"
PE timeout 60 codium --version > "$SH/codium.log" 2>&1 && lulus "VSCodium versi $(grep -v "^+" "$SH/codium.log" | head -1)" || gagal "VSCodium --version gagal"
PE bash -c 'CLI=$(ls /opt/arduino-ide/resources/app/lib/backend/resources/arduino-cli 2>/dev/null || command -v arduino-cli); echo "CLI=$CLI"; [ -n "$CLI" ] || exit 2
  "$CLI" version && "$CLI" core update-index && "$CLI" core install arduino:avr && "$CLI" sketch new /tmp/Kedip &&
  "$CLI" compile -b arduino:avr:uno /tmp/Kedip' > "$SH/arduino.log" 2>&1 \
  || PE bash -c 'mkdir -p /tmp/ab && timeout 400 /opt/arduino/arduino-builder -compile -hardware /opt/arduino/hardware -tools /opt/arduino/tools-builder -tools /opt/arduino/hardware/tools/avr -libraries /opt/arduino/libraries -fqbn arduino:avr:uno -build-path /tmp/ab /opt/arduino/examples/01.Basics/Blink/Blink.ino' >> "$SH/arduino.log" 2>&1 </dev/null
grep -qiE "Sketch uses|bytes .* of program storage|Sketch menggunakan" "$SH/arduino.log" && lulus "Arduino mengompilasi Blink untuk Uno" || gagal "Arduino gagal mengompilasi (lihat arduino.log)"

# Jembatan USB: port virtual muncul, lalu avrdude mengunggah Blink ke papan tiruan dan memverifikasinya
[ -L "$W/run/ttyUSB0" ] && lulus "port USB virtual /run/linuxtab/ttyUSB0 muncul" || gagal "port USB virtual tidak muncul"
PE bash -c 'export LD_PRELOAD=/usr/local/lib/libserialshim.so; A=/opt/arduino/hardware/tools/avr; timeout 120 $A/bin/avrdude -C $A/etc/avrdude.conf -p atmega328p -c arduino -P /run/linuxtab/ttyUSB0 -b 115200 -D -U flash:w:/tmp/ab/Blink.ino.hex:i' > "$SH/avrdude.log" 2>&1 </dev/null
grep -q "bytes of flash verified" "$SH/avrdude.log" && lulus "Upload Blink lewat jembatan USB berhasil dan terverifikasi" || gagal "Upload lewat jembatan USB gagal (lihat avrdude.log)"
grep -q '^L {"dtr": false' "$SH/usb-papan.log" && lulus "Sinyal DTR untuk reset otomatis sampai ke papan" || gagal "Sinyal DTR tidak sampai"
grep -q '^O {"baud": 115200' "$SH/usb-papan.log" || grep -q '^B {"baud": 115200' "$SH/usb-papan.log" && lulus "Baud 115200 sampai ke papan" || gagal "Baud tidak sampai"
PE python3 -c "import serial, esptool; print('pyserial', serial.__version__, 'esptool', esptool.__version__)" >> "$HASIL" 2>&1 && lulus "pyserial dan esptool tersedia" || gagal "pyserial atau esptool tidak ada"
# Kamera: OpenCV cv2.VideoCapture(0) dan (1) membaca kamera tablet lewat jembatan
PE timeout 90 python3 -X faulthandler -c "
import cv2
for i in (0, 1):
    c = cv2.VideoCapture(i); ok, f = c.read()
    print('kamera', i, ok, None if f is None else f.shape)
    assert ok and f.shape[0] > 100
    c.release()
print('opencv', cv2.__version__)
" > "$SH/opencv.log" 2>&1 </dev/null && lulus "OpenCV cv2.VideoCapture(0) dan (1) membaca kamera $(grep opencv "$SH/opencv.log")" || gagal "OpenCV gagal membaca kamera (lihat opencv.log)"
# Mode gelap dan wallpaper dari Pengaturan MhyOs
echo "mhyos-tema gelap malam" > "$W/run/cmd.fifo"; sleep 4
echo "xfce4-terminal" > "$W/run/cmd.fifo"; echo "thunar" > "$W/run/cmd.fifo"; sleep 6
snap tema-gelap
PE xfconf-query -c xsettings -p /Net/ThemeName > "$SH/tema-gelap.txt" 2>&1 </dev/null
grep -qi dark "$SH/tema-gelap.txt" && lulus "Mode gelap berlaku di Linux ($(cat "$SH/tema-gelap.txt"))" || gagal "Mode gelap tidak berlaku (lihat tema-gelap.txt)"
PE pkill -f '[x]fce4-terminal' </dev/null; PE pkill -x thunar </dev/null
echo "mhyos-tema terang aurora" > "$W/run/cmd.fifo"; sleep 3
# Aplikasi Kamera memotret dengan tombol spasi, foto tersimpan di ~/Gambar
echo "mhyos-kamera" > "$W/run/cmd.fifo"; sleep 8
PE bash -c 'xdotool search --class mhyos-kamera | head -1 | xargs -I{} xdotool windowactivate --sync {} key space; sleep 2; ls -la /sdcard/DCIM/MhyOs /root/Gambar' > "$SH/foto.log" 2>&1 </dev/null
ls "$W/rootfs/sdcard/DCIM/MhyOs"/Foto_*.jpg "$W/rootfs/root/Gambar"/Foto_*.jpg 2>/dev/null | grep -q Foto_ && lulus "Kamera memotret dan menyimpan foto" || gagal "Kamera tidak menyimpan foto (lihat foto.log)"
PE pkill -f '[m]hyos-kamera' </dev/null
PE python3 -c "import tkinter, sys; print('python', sys.version.split()[0])" >> "$HASIL" 2>&1 && lulus "Python dan tkinter tersedia" || gagal "Python atau tkinter bermasalah"
cp "$W/rootfs/tmp/serialbridge.log" "$W/rootfs/tmp/xfwm4.log" "$W/rootfs/tmp/cmd.log" "$W/rootfs/tmp/winlist.log" "$W/rootfs/etc/linuxtab-aplikasi" "$SH/" 2>/dev/null
cp -r "$PWD/out/icons" "$SH/icons" 2>/dev/null
P /usr/bin/env -i PATH=/usr/bin:/bin ls /usr/share/themes /usr/share/icons > "$SH/tema.txt" 2>&1
grep -qi fluent "$SH/tema.txt" && lulus "tema Fluent terpasang" || gagal "tema Fluent tidak ada"
cp "$W/rootfs/etc/linuxtab-tema" "$SH/"; cp "$W/rootfs/tmp/dbus.log" "$SH/" 2>/dev/null 2>/dev/null
echo "RINGKASAN selesai" >> "$HASIL"
kill $FAKE $FAKECAM 2>/dev/null; kill $PID 2>/dev/null; pkill -f start-x 2>/dev/null; pkill -f Xtigervnc 2>/dev/null
grep -q "^GAGAL port" "$HASIL" && exit 1
exit 0
