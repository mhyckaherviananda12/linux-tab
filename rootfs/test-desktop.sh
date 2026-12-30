#!/bin/bash
# Menjalankan desktop persis seperti di aplikasi (proot + start-desktop), lalu mengambil tangkapan layar.
# Memakai proot statis hasil build sendiri, jadi ini menguji rootfs dan skrip, bukan kernel Android.
set -x
W=$PWD/work; SH=$PWD/shots
rm -rf "$W" "$SH"; mkdir -p "$W/rootfs" "$W/run"; mkfifo "$W/run/suara.pipa"; mkdir -p "$W/run" "$W/shm" "$W/ptmp" "$SH"
PROOT=$PWD/out/proot; chmod +x "$PROOT"
tar --no-same-owner --exclude="./dev/*" -xJf out/rootfs.tar.xz -C "$W/rootfs" || exit 1
tar --no-same-owner -xJf out/overlay.tar.xz -C "$W/rootfs" || exit 1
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
# Penerima cetak tiruan (sisi Android jembatan cetak) dan server halaman uji webcam
python3 "$PWD/ci/fake-print.py" "$SH" > "$SH/cetak.err" 2>&1 &
FAKEPRINT=$!
python3 "$PWD/ci/web-uji.py" "$SH/hasil-webcam.log" > "$SH/web-uji.err" 2>&1 &
WEBUJI=$!
# proot uji di server CI kadang gagal memuat pustaka ("cannot stat shared object"). Server X dan desktop
# dicoba ulang sampai tiga kali bila belum menyala, karena kegagalan itu bukan dari MhyOs.
for coba in 1 2 3; do
  P0 /usr/bin/env -i HOME=/root GEOM=1600x1000 DPI=120 PATH=/usr/local/bin:/usr/bin:/bin /usr/local/bin/start-x >> "$SH/x.log" 2>&1 &
  XPID=$!
  XUP=0
  for i in $(seq 1 20); do [ -S "$W/rootfs/tmp/.X11-unix/X1" ] && { XUP=1; break; }; sleep 1; done
  [ $XUP = 1 ] && break
  echo "== server X belum menyala, coba lagi ($coba)" >> "$SH/x.log"; kill $XPID 2>/dev/null; sleep 2
done
sleep 2
{ echo "== root palsu"; P0 /usr/bin/env -i PATH=/usr/bin:/bin xset -display :1 q 2>&1 | head -3
  echo "== uid asli"; P /usr/bin/env -i PATH=/usr/bin:/bin bash -c 'id; ls -la /tmp/.X11-unix; xset -display :1 q 2>&1 | head -3'
  ps aux | grep -i -E "xtigervnc|start-x" | grep -v grep; } > "$SH/xdebug.txt" 2>&1
UP=0
for coba in 1 2 3; do
  rm -f "$W/run/siap"; T0=$(date +%s)
  P /usr/bin/env -i HOME=/root LANG=C.UTF-8 PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin \
    GEOM=1600x1000 DPI=120 /usr/local/bin/start-desktop >> "$SH/desktop.log" 2>&1 &
  PID=$!
  for i in $(seq 1 60); do
    if [ -e "$W/run/siap" ]; then UP=1; break; fi
    kill -0 $PID 2>/dev/null || break
    sleep 1
  done
  [ $UP = 1 ] && break
  echo "== desktop belum menyala, coba lagi ($coba)" >> "$SH/desktop.log"; kill $PID 2>/dev/null; sleep 3
done
[ $UP = 1 ] && lulus "desktop menyala dalam $(( $(date +%s) - T0 )) detik" || gagal "desktop tidak menyala"
sleep 8
# Pipa suara dibuat sisi Android sebelum desktop, di sini oleh uji
grep -q "TurboVNC" "$SH/x.log" && ! grep -q "TigerVNC" "$SH/x.log" && lulus "X server dengan dukungan pena jalan" || gagal "X server pena tidak jalan, memakai Xtigervnc"
snap() { P /usr/bin/env -i HOME=/root DISPLAY=:1 PATH=/usr/bin:/bin scrot -o "/run/linuxtab/$1.png"; cp "$W/run/$1.png" "$SH/" 2>/dev/null && lulus "tangkapan $1" || gagal "tangkapan $1"; }
snap 1-desktop
PE() { P /usr/bin/env -i HOME=/root LANG=C.UTF-8 DISPLAY=:1 USER=user PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin "$@"; }
WJ="$W/run/windows.json"
[ -f "$WJ" ] && python3 -c "import json;d=json.load(open('$WJ')); print(d); assert not d.get('error')" && lulus "daftar jendela (winlist) berjalan" || gagal "daftar jendela (winlist) tidak ada"
semua() { python3 -c "import json;print(','.join(w['id'] for w in json.load(open('$WJ')).get('w',[])))" 2>/dev/null; }
python3 -c "
import json
for a in json.load(open('$PWD/app/src/main/assets/apps.json'))['apps']:
    if a.get('test'): print(a['id']+'|'+a.get('testcmd',a['cmd'])+'|'+a['cls'])
" > "$W/apps.txt"
# Suara. Nada 440 Hz diputar di Linux, dibaca dari pipa seperti Suara.java
cat > "$W/pipa.py" <<'PY'
import os, select, struct, sys, time
fd = os.open(sys.argv[1], os.O_RDWR); b = b''; t = time.time(); akhir = t
while time.time() - t < 14:
    if select.select([fd], [], [], .3)[0]: d = os.read(fd, 3840); b += d; akhir = time.time(); time.sleep(len(d) / 192000)
v = struct.unpack('<%dh' % (len(b) // 2), b[:len(b) // 2 * 2])[::2]; nz = [i for i, x in enumerate(v) if abs(x) > 200]
z = sum(1 for p, q in zip(v, v[1:]) if p < 0 <= q); f = z / ((nz[-1] - nz[0]) / 48000) if nz else 0
print('byte %d frekuensi %.0f Hz, hening sejak %.1f detik' % (len(b), f, time.time() - akhir)); sys.exit(0 if 430 < f < 450 and time.time() - akhir > 2 else 1)
PY
PE python3 -c "
import wave, math, struct
w = wave.open('/tmp/nada.wav', 'wb'); w.setnchannels(1); w.setsampwidth(2); w.setframerate(44100)
w.writeframes(b''.join(struct.pack('<h', int(12000 * math.sin(6.283185 * 440 * i / 44100))) for i in range(44100 * 3)))"
python3 "$W/pipa.py" "$W/run/suara.pipa" > "$SH/suara.txt" 2>&1 & SP=$!
sleep 1; PE env PULSE_SERVER=unix:/tmp/mhyos-pulse.sock paplay /tmp/nada.wav > "$SH/paplay.log" 2>&1 </dev/null
wait $SP && lulus "suara Linux sampai ke Android ($(cat "$SH/suara.txt"))" || gagal "suara Linux ($(cat "$SH/suara.txt"), $(tail -2 "$SH/paplay.log"))"
cp "$W/rootfs/tmp/suara.log" "$SH/" 2>/dev/null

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
# Kamera virtual V4L2: /dev/video0, /dev/video1, /dev/video2 (webcam USB) untuk Chromium dan aplikasi Linux lain
PV() { PE env LD_PRELOAD=/usr/local/lib/mhyos-v4l2.so "$@"; }
[ -f "$W/rootfs/usr/local/lib/mhyos-v4l2.so" ] && lulus "pustaka kamera virtual terpasang" || gagal "pustaka kamera virtual tidak ada"
PV timeout 30 v4l2-ctl --list-devices > "$SH/v4l2.log" 2>&1 </dev/null
PV timeout 30 v4l2-ctl -d /dev/video0 --list-formats-ext >> "$SH/v4l2.log" 2>&1 </dev/null
grep -q "Kamera depan MhyOs" "$SH/v4l2.log" && grep -q "Kamera belakang MhyOs" "$SH/v4l2.log" && grep -q "Webcam USB MhyOs" "$SH/v4l2.log" \
  && lulus "v4l2-ctl melihat /dev/video0, video1, dan webcam USB video2" || gagal "v4l2-ctl tidak melihat kamera virtual (lihat v4l2.log)"
PV env MHYOS_CAM_V4L2=1 timeout 90 python3 -c "
import cv2
for i, nama in ((0, 'depan'), (2, 'webcam USB')):
    c = cv2.VideoCapture(i, cv2.CAP_V4L2); ok, f = c.read()
    print(nama, ok, None if f is None else f.shape, None if f is None else f[240, 600].tolist())
    assert ok and f.shape[0] == 480
    c.release()
" > "$SH/opencv-v4l2.log" 2>&1 </dev/null && lulus "OpenCV lewat /dev/video (V4L2) membaca kamera depan dan webcam USB" || gagal "OpenCV V4L2 gagal (lihat opencv-v4l2.log)"
# Chromium dibuka sebagai jendela biasa di desktop, persis seperti saat dipakai di tablet
# Diulang bila Chromium gagal menyala karena proot uji tidak bisa memuat pustaka
for coba in 1 2 3; do
  PV env MHYOS_V4L2_LOG=/tmp/v4l2-chromium.log timeout 120 chromium --use-fake-ui-for-media-stream --autoplay-policy=no-user-gesture-required \
    --enable-logging=stderr --v=0 --user-data-dir=/tmp/chr-webcam$coba --window-size=900,700 http://127.0.0.1:8097/ > "$SH/chromium-webcam.err" 2>&1 </dev/null &
  CHW=$!
  for i in $(seq 1 100); do grep -qE "^(OK|ERR)" "$SH/hasil-webcam.log" 2>/dev/null && break; kill -0 $CHW 2>/dev/null || break; sleep 1; done
  sleep 2; grep -qE "^(OK|ERR)" "$SH/hasil-webcam.log" 2>/dev/null && snap webcam-chromium
  kill $CHW 2>/dev/null; PE pkill -f '[c]hr-webcam' </dev/null
  grep -qE "^(OK|ERR)" "$SH/hasil-webcam.log" 2>/dev/null && break; sleep 2
done
cp "$W/rootfs/tmp/v4l2-chromium.log" "$SH/" 2>/dev/null
grep -q "^OK 640x480" "$SH/hasil-webcam.log" && lulus "Chromium getUserMedia memakai kamera tablet ($(grep ^OK "$SH/hasil-webcam.log"))" || gagal "Chromium tidak mendapat webcam ($(tr '\n' ' ' < "$SH/hasil-webcam.log" 2>/dev/null))"
# Printer MhyOs: CUPS tanpa root meneruskan PDF ke sisi Android
for i in $(seq 1 30); do PE env CUPS_SERVER=/tmp/mhyos-cups/cups.sock lpstat -p MhyOs > "$SH/lpstat.txt" 2>&1 </dev/null && break; sleep 2; done
grep -q "MhyOs" "$SH/lpstat.txt" && lulus "printer MhyOs terpasang di CUPS ($(head -1 "$SH/lpstat.txt"))" || gagal "printer MhyOs tidak ada (lihat lpstat.txt, cups-error.log)"
PE env CUPS_SERVER=/tmp/mhyos-cups/cups.sock mhyos-uji-cetak > "$SH/uji-cetak.log" 2>&1 </dev/null
for i in $(seq 1 30); do [ -s "$SH/cetak-1.pdf" ] && break; sleep 1; done
head -c 5 "$SH/cetak-1.pdf" 2>/dev/null | grep -q "%PDF" && lulus "Halaman uji tercetak sebagai PDF ke jembatan Android" || gagal "Halaman uji tidak sampai (lihat uji-cetak.log, cups-error.log)"
printf 'Laporan praktikum MhyOs\nBaris kedua untuk uji cetak LibreOffice\n' > "$W/rootfs/tmp/cetak.txt"
PE env CUPS_SERVER=/tmp/mhyos-cups/cups.sock timeout 120 soffice --headless --norestore -env:UserInstallation=file:///tmp/lo-cetak --pt MhyOs /tmp/cetak.txt > "$SH/lo-cetak.log" 2>&1 </dev/null
for i in $(seq 1 40); do [ -s "$SH/cetak-2.pdf" ] && break; sleep 1; done
head -c 5 "$SH/cetak-2.pdf" 2>/dev/null | grep -q "%PDF" && lulus "LibreOffice mencetak ke printer MhyOs dan sampai sebagai PDF" || gagal "Cetak dari LibreOffice tidak sampai (lihat lo-cetak.log)"
cp "$W/rootfs/tmp/cups-error.log" "$W/rootfs/tmp/cups-mulai.log" "$SH/" 2>/dev/null
# Mode gelap dan wallpaper dari Pengaturan MhyOs
echo "mhyos-tema gelap malam" > "$W/run/cmd.fifo"; sleep 4
echo "xfce4-terminal" > "$W/run/cmd.fifo"; echo "thunar" > "$W/run/cmd.fifo"; sleep 6
snap tema-gelap
PE xfconf-query -c xsettings -p /Net/ThemeName > "$SH/tema-gelap.txt" 2>&1 </dev/null
grep -qi dark "$SH/tema-gelap.txt" && lulus "Mode gelap berlaku di Linux ($(cat "$SH/tema-gelap.txt"))" || gagal "Mode gelap tidak berlaku (lihat tema-gelap.txt)"
PE pkill -f '[x]fce4-terminal' </dev/null; PE pkill -x thunar </dev/null
echo "mhyos-tema terang aurora" > "$W/run/cmd.fifo"; sleep 3
echo "xfce4-appfinder" > "$W/run/cmd.fifo"; sleep 6; snap program-lain; PE pkill -f '[x]fce4-appfinder' </dev/null
# Aplikasi Kamera memotret dengan tombol spasi, foto tersimpan di ~/Gambar
echo "mhyos-kamera" > "$W/run/cmd.fifo"; sleep 8
for coba in 1 2 3; do
PE bash -c 'xdotool search --class mhyos-kamera | head -1 | xargs -I{} xdotool windowactivate --sync {} key space; sleep 2; ls -la /sdcard/DCIM/MhyOs /root/Gambar' > "$SH/foto.log" 2>&1 </dev/null
grep -q "cannot stat shared object" "$SH/foto.log" || break
done
ls "$W/rootfs/sdcard/DCIM/MhyOs"/Foto_*.jpg "$W/rootfs/root/Gambar"/Foto_*.jpg 2>/dev/null | grep -q Foto_ && lulus "Kamera memotret dan menyimpan foto" || gagal "Kamera tidak menyimpan foto (lihat foto.log)"
PE pkill -f '[m]hyos-kamera' </dev/null
# S Pen dan papan klip dengan VncClient yang sama seperti di aplikasi
if command -v javac >/dev/null; then
  cat > "$W/klip.sh" <<EOS
#!/bin/bash
[ \$1 = tempel ] && X='print(r.clipboard_get(type="UTF8_STRING"))' || X='r.clipboard_clear(); r.clipboard_append("dari Linux \\u20ac"); r.after(4000, r.quit); r.mainloop()'
run() { "$PROOT" --link2symlink --kill-on-exit -r "$W/rootfs" -b /dev -b /proc -b /sys -b "$W/shm:/dev/shm" -b "$W/run:/run/linuxtab" -w /root /usr/bin/env -i HOME=/root LANG=C.UTF-8 DISPLAY=:1 PATH=/usr/bin:/bin timeout 12 python3 -c "import tkinter; r = tkinter.Tk(); r.withdraw(); \$X"; }
for i in 1 2 3; do run && break; sleep 1; done
EOS
  chmod +x "$W/klip.sh"
  echo xournalpp > "$W/run/cmd.fifo"; sleep 9
  PE bash -c 'wmctrl -r :ACTIVE: -b add,maximized_vert,maximized_horz' </dev/null; sleep 2; snap catatan-tangan
  mkdir -p "$W/jv"; LC_ALL=C.UTF-8 javac -encoding UTF-8 -d "$W/jv" app/src/main/java/app/linuxtab/VncClient.java ci/java/UjiLayar.java
  LC_ALL=C.UTF-8 java -Djava.awt.headless=true -cp "$W/jv" app.linuxtab.UjiLayar 560 330 600 "$SH/s-pen.png" "$W/klip.sh" > "$SH/s-pen.log" 2>&1 </dev/null
  grep "^LULUS\|^GAGAL" "$SH/s-pen.log" | tee -a "$HASIL"; grep -q "^LULUS X server punya" "$SH/s-pen.log" || gagal "S Pen (lihat s-pen.log)"
  PE pkill -f '[x]ournalpp' </dev/null
fi

# Berkas dari Android dibuka dengan aplikasi yang sesuai
PE bash -c 'mkdir -p "/tmp/dari android"; printf "print(1)\n" > "/tmp/dari android/coba kita.py"' </dev/null
echo "mhyos-buka '/tmp/dari android/coba kita.py'" > "$W/run/cmd.fifo"; sleep 12; snap buka-berkas
grep -q "coba kita.py" "$WJ" && lulus "berkas Android terbuka di aplikasi yang sesuai" || gagal "berkas Android tidak terbuka ($(cut -c1-300 "$WJ"))"
PE pkill -f '[t]honny' </dev/null

# Paket ESP32 dipasang seperti di aplikasi, lalu mengompilasi sketsa sungguhan untuk tiap chip
esp() { # esp <papan> <nama>
  local t0=$(date +%s)
  PE bash -c 'mkdir -p /tmp/esp-$0 /tmp/WifiUji; printf "#include <WiFi.h>\n#include <Wire.h>\nvoid setup(){ Serial.begin(115200); WiFi.begin(\"a\",\"b\"); Wire.begin(); ledcAttach(2, 5000, 8); }\nvoid loop(){ ledcWrite(2, millis() %% 255); delay(10); }\n" > /tmp/WifiUji/WifiUji.ino
    timeout 900 /opt/arduino/arduino-builder -compile -hardware /opt/arduino/hardware -tools /opt/arduino/tools-builder -tools /opt/arduino/hardware/tools/avr -libraries /opt/arduino/libraries -fqbn esp32:esp32:$0 -build-path /tmp/esp-$0 /tmp/WifiUji/WifiUji.ino && ls -la /tmp/esp-$0/*.bin' "$1" > "$SH/esp-$1.log" 2>&1 </dev/null
  grep -q "WifiUji.ino.bin" "$SH/esp-$1.log" && lulus "$2 mengompilasi sketsa WiFi dalam $(( $(date +%s) - t0 )) detik" || gagal "$2 gagal mengompilasi (lihat esp-$1.log)"
}
if [ -f out/paket/esp32.tar.xz ]; then
  for k in esp32 esp32s3 esp32c3; do tar --no-same-owner -xJf out/paket/$k.tar.xz -C "$W/rootfs"; done
  esp esp32 ESP32; esp esp32s3 ESP32-S3; esp esp32c3 ESP32-C3
  PE bash -c '/opt/arduino/hardware/esp32/esp32/tools/esptool/esptool version; cd /tmp/esp-esp32 && /opt/arduino/hardware/esp32/esp32/tools/esptool/esptool --chip esp32 image-info WifiUji.ino.bin' > "$SH/esptool.log" 2>&1 </dev/null
  grep -qi "checksum.*valid" "$SH/esptool.log" && lulus "esptool membaca hasil kompilasi ESP32 dan checksumnya sah" || gagal "esptool ($(tail -2 "$SH/esptool.log"))"
fi
PE python3 -c "import tkinter, sys; print('python', sys.version.split()[0])" >> "$HASIL" 2>&1 && lulus "Python dan tkinter tersedia" || gagal "Python atau tkinter bermasalah"
cp "$W/rootfs/tmp/serialbridge.log" "$W/rootfs/tmp/xfwm4.log" "$W/rootfs/tmp/cmd.log" "$W/rootfs/tmp/winlist.log" "$W/rootfs/etc/linuxtab-aplikasi" "$SH/" 2>/dev/null
cp -r "$PWD/out/icons" "$SH/icons" 2>/dev/null
P /usr/bin/env -i PATH=/usr/bin:/bin ls /usr/share/themes /usr/share/icons > "$SH/tema.txt" 2>&1
grep -qi fluent "$SH/tema.txt" && lulus "tema Fluent terpasang" || gagal "tema Fluent tidak ada"
cp "$W/rootfs/etc/linuxtab-tema" "$SH/"; cp "$W/rootfs/tmp/dbus.log" "$SH/" 2>/dev/null 2>/dev/null
echo "RINGKASAN selesai" >> "$HASIL"
kill $FAKE $FAKECAM $FAKEPRINT $WEBUJI 2>/dev/null; kill $PID 2>/dev/null; pkill -f start-x 2>/dev/null; pkill -f Xtigervnc 2>/dev/null; pkill -f Xturbo 2>/dev/null
# Setiap aplikasi di Start harus punya logo, baik bawaan MhyOs maupun hasil ekspor dari Linux
python3 - "$PWD" <<'PY' && lulus "semua aplikasi punya logo" || gagal "logo aplikasi tidak lengkap"
import json, os, sys
r = sys.argv[1]; idx = json.load(open(r + '/out/icons/index.json')); bad = []
for a in json.load(open(r + '/app/src/main/assets/apps.json'))['apps']:
    f = r + '/app/src/main/assets/icons-mhyos/' + a['svg'] if a.get('svg') else r + '/out/icons/' + idx.get(a['id'], 'tidak-ada')
    if not os.path.isfile(f) or os.path.getsize(f) < 100: bad.append(a['id'])
print('tanpa logo', bad); sys.exit(bool(bad))
PY
# Rilis ditahan bila ada kerusakan besar, supaya versi rusak tidak sampai ke tablet
grep -qE "^GAGAL (desktop|suara|ESP32|garis|teks|X server|logo|daftar jendela|taskbar)" "$HASIL" && exit 1
[ "$(grep -c '^GAGAL aplikasi' "$HASIL")" -ge 3 ] && exit 1
exit 0
