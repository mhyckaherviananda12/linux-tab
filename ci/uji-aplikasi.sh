# Uji khusus MhyOs di emulator, dijalankan di dalam ci/emulator-test.sh. Server layar ada di komputer uji.
jendela
tunggu_js "document.documentElement.classList.contains('langsung')" 30 && lulus "layar Linux tersambung lewat mesin gambar cepat" || gagal "mesin gambar cepat tidak tersambung"
sleep 3; layar 10_cepat
WARNA() { python3 - "$1" "$2" "$3" <<'PY'
import sys; from PIL import Image
im = Image.open(sys.argv[1]).convert('RGB'); w, h = im.size
s = min(w / 1600, h / 1000); x = (w - 1600 * s) / 2 + float(sys.argv[2]) * s; y = (h - 1000 * s) / 2 + float(sys.argv[3]) * s
print('%d %d %d' % im.getpixel((int(x), int(y))))
PY
}
A=$(WARNA $OUT/10_cepat.png 60 60); B=$(WARNA $OUT/10_cepat.png 730 300)
[ "$A" = "32 96 192" ] && [ "$B" = "255 128 0" ] && lulus "warna dan letak layar benar di belakang taskbar ($A, $B)" || gagal "warna layar salah ($A, $B)"
periksa "GPU menggambar" "JSON.parse(Linux.layarInfo()).gambar > 0" true
periksa "tidak memakai noVNC" "document.querySelectorAll('#desk > div').length" '^0$'

# Sentuhan sungguhan lewat Android. Geser bilah judul memindah jendela, geser isi menggulir.
PX() { python3 -c "
import subprocess,re
w,h=map(int,re.findall(r'(\d+)x(\d+)',subprocess.check_output(['adb','exec-out','wm','size'],text=True))[-1]); w,h=max(w,h),min(w,h)
s=min(w/1600,h/1000); print(int((w-1600*s)/2+$1*s), int((h-1000*s)/2+$2*s))"; }
G() { python3 -c "import json;w=json.load(open('/run/linuxtab/windows.json'))['w'][0];print(w['$1'])"; }
X0=$(G x); Y0=$(G y); adb shell input swipe $(PX $((X0 + 300)) $((Y0 - 12))) $(PX $((X0 + 600)) $((Y0 + 188))) 600; sleep 1; X1=$(G x); Y1=$(G y)
[ $((X1 - X0)) -gt 250 ] && [ $((Y1 - Y0)) -gt 150 ] && lulus "geser bilah judul memindah jendela ($X0,$Y0 ke $X1,$Y1)" || gagal "geser bilah judul ($X0,$Y0 ke $X1,$Y1)"
jendela; sleep 1; layar 11_pindah
adb shell input swipe $(PX $((X1 + 200)) $((Y1 + 100))) $(PX $((X1 + 200)) $((Y1 + 320))) 300; sleep 1; layar 12_gulir
[ "$(G x)" = "$X1" ] && ! cmp -s $OUT/11_pindah.png $OUT/12_gulir.png && lulus "geser isi menggulir tanpa memindah jendela" || gagal "geser isi"
wmctrl -r :ACTIVE: -b add,maximized_vert,maximized_horz; sleep 1; jendela; sleep 1; layar 13_maksimal
periksa "taskbar menyatu" "document.body.classList.contains('docked') && getComputedStyle(document.getElementById('taskbar'),'::before').opacity" '^1$'
wmctrl -r :ACTIVE: -b remove,maximized_vert,maximized_horz; sleep 1; jendela

# Beban berat, gambar bergerak hampir satu layar. Ukur waktu GPU dan kelancaran animasi halaman bersamaan.
(ffplay -v quiet -f lavfi -i "testsrc2=size=1200x700:rate=60,scroll=horizontal=0.01" -left 100 -top 80 > /dev/null 2>&1 &); sleep 3
HAL='(async()=>{const a=JSON.parse(Linux.layarInfo()),t0=performance.now();let l=t0,n=0,lama=0;await new Promise(r=>{let k=0;const f=t=>{const d=performance.now()-l;l=performance.now();n++;if(d>50)lama++;if(++k%20===1)document.getElementById("bStart").click();if(l-t0<4000)requestAnimationFrame(f);else r();};requestAnimationFrame(f);});const b=JSON.parse(Linux.layarInfo()),s=(performance.now()-t0)/1000;return JSON.stringify({halaman:Math.round(n/s),patah:lama,layar:Math.round((b.gambar-a.gambar)/s),gpu_ms:+((b.ms*b.gambar-a.ms*a.gambar)/Math.max(1,b.gambar-a.gambar)).toFixed(1)})})()'
C=$(js "$HAL"); catat "INFO   mesin cepat $C"; layar 14_beban
MESIN() { js "document.getElementById('bSetFoot').click();document.querySelector('[data-mesin=$1]').click();document.getElementById('setClose').click();'ok'" >/dev/null; sleep 3; }
MESIN cadangan
tunggu_js "!!document.querySelector('#desk canvas') && !document.documentElement.classList.contains('langsung')" 30 && lulus "mesin gambar cadangan (noVNC) tetap jalan" || gagal "mesin gambar cadangan"
sleep 2; D=$(js "$HAL"); catat "INFO   mesin lama $D"; layar 15_cadangan
pkill ffplay
MESIN cepat
tunggu_js "document.documentElement.classList.contains('langsung')" 30 && lulus "kembali ke mesin cepat" || gagal "kembali ke mesin cepat"

# Pindah aplikasi lalu kembali, layar harus tampil lagi
adb shell input keyevent KEYCODE_HOME; sleep 3; adb shell am start -n $PKG/.MainActivity >/dev/null; sleep 4; layar 16_kembali
E=$(WARNA $OUT/16_kembali.png 60 60); [ "$E" = "32 96 192" ] && lulus "layar tampil lagi setelah pindah aplikasi" || gagal "layar hilang setelah pindah aplikasi ($E)"
js "document.getElementById('bStart').click();'ok'" >/dev/null; sleep 3; layar 17_start
periksa "Start terbuka" "(e=>getComputedStyle(e).opacity+getComputedStyle(e).visibility)(document.getElementById('start'))" '^1visible$'
F=$(WARNA $OUT/17_start.png 560 560); python3 -c "import sys;r=list(map(int,'$F'.split()));sys.exit(0 if min(r)>200 else 1)" && lulus "Start tampil di atas layar Linux ($F)" || gagal "Start tidak tergambar ($F)"
js "document.getElementById('bStart').click();'ok'" >/dev/null

# Suara. PCM ditulis ke pipa seperti PulseAudio, pemutar Android harus memutarnya lalu tidur
python3 -c "
import math,struct
open('/tmp/nada.pcm','wb').write(b''.join(struct.pack('<hh',*[int(9000*math.sin(i*.0576))]*2) for i in range(96000)))"
adb push /tmp/nada.pcm /data/local/tmp/nada.pcm >/dev/null; adb shell chmod 644 /data/local/tmp/nada.pcm
S0=$(js "JSON.parse(Linux.suaraInfo()).byte"); RA "cat /data/local/tmp/nada.pcm > files/run/suara.pipa"; S1=$(js "Linux.suaraInfo()"); sleep 3; S2=$(js "Linux.suaraInfo()")
python3 -c "import json,sys; a,b=json.loads('$S1'),json.loads('$S2'); sys.exit(0 if b['byte']-int('$S0')>=380000 and not b['bunyi'] else 1)" && lulus "suara diputar AudioTrack lalu tidur ($S1 lalu $S2)" || gagal "suara ($S0, $S1, $S2)"
periksa "volume bisa diatur" "(()=>{Linux.volume(100);const a=Linux.volume(-1);Linux.volume(40);const b=Linux.volume(-1);return a>b&&b>20})()" true

# S Pen. Perangkat stylus Android sungguhan, di Linux harus datang dari perangkat pena dengan tekanan
(timeout 14 xinput test-xi2 --root > $OUT/xinput.txt 2>&1 &); sleep 1
jendela; X1=$(G x); Y1=$(G y)
adb shell input stylus swipe $(PX $((X1 + 150)) $((Y1 + 150))) $(PX $((X1 + 450)) $((Y1 + 300))) 700; sleep 2
periksa "server punya pena" "Linux.adaPena()" true
python3 - $OUT/xinput.txt <<'PY' && lulus "S Pen sampai ke Linux sebagai pena dengan tekanan ($(cat /tmp/pena.txt))" || gagal "S Pen ($(cat /tmp/pena.txt))"
import re, subprocess, sys
i = re.search(r'stylus\s+id=(\d+)', subprocess.check_output(['xinput', 'list'], text=True))[1]
b = [x for x in open(sys.argv[1]).read().split('EVENT type')[1:] if re.search(r'device: \d+ \(%s\)' % i, x)]
g = [x for x in b if x.startswith(' 6 (Motion)')]; t = [x for x in b if x.startswith(' 4 (ButtonPress)')]
p = [float(m[1]) for m in (re.search(r'\n\s+2: ([\d.]+)', x) for x in b) if m]
open('/tmp/pena.txt', 'w').write('gerak %d, tekan %d, tekanan tertinggi %s' % (len(g), len(t), max(p or [0])))
sys.exit(0 if len(g) > 4 and t and max(p or [0]) > 500 else 1)
PY
[ "$(G x)" = "$X1" ] && lulus "S Pen tidak menggeser jendela" || gagal "S Pen menggeser jendela"

# Papan klip dua arah
js "Android.copyText('dari Android \u03a9 dua');'ok'" >/dev/null; sleep 2
K=$(timeout 6 xclip -selection clipboard -o -t UTF8_STRING); [ "$K" = "dari Android Ω dua" ] && lulus "teks Android ditempel di Linux ($K)" || gagal "teks Android ke Linux ($K)"
printf 'dari Linux € satu' | xclip -selection clipboard; sleep 2
js "(()=>{let t=document.getElementById('ujiklip')||document.createElement('textarea');t.id='ujiklip';t.style.cssText='position:fixed;left:20px;top:20px;z-index:99';document.body.appendChild(t);t.value='';t.focus();return 'ok'})()" >/dev/null; sleep 1
periksa "teks yang disalin di Linux masuk papan klip Android" "Linux.klipInfo()" "true 17"
adb shell input tap 60 50; sleep 1; adb shell input keycombination 113 50; sleep 2 # Ctrl dan V
periksa "teks Linux ditempel di Android" "document.getElementById('ujiklip').value" "dari Linux € satu"
js "document.getElementById('ujiklip').remove();'ok'" >/dev/null

# Buka berkas dari Android, dengan lokasi asli maupun lewat penyedia konten
echo 'print(1)' > "/tmp/uji baru.py"; adb push "/tmp/uji baru.py" "/sdcard/Download/uji baru.py" >/dev/null; RA "rm -f files/run/cmd.fifo; touch files/run/cmd.fifo"
adb shell "am start -a android.intent.action.VIEW -t text/plain -d 'file:///sdcard/Download/uji%20baru.py' -n $PKG/.MainActivity" >/dev/null; sleep 3
B=$(RA "cat files/run/cmd.fifo" | tr -d '\r'); [ "$B" = "mhyos-buka '/sdcard/Download/uji baru.py'" ] && lulus "berkas Android dibuka di tempat aslinya ($B)" || gagal "buka berkas ($B)"
adb shell "content insert --uri content://media/external/file --bind _data:s:'/storage/emulated/0/Download/uji baru.py'" >/dev/null 2>&1; adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file:///sdcard/Download/uji%20baru.py" >/dev/null 2>&1; sleep 2
ID=$(adb shell "content query --uri content://media/external/file --projection _id:_data" | tr -d '\r' | grep "uji baru.py" | head -1 | sed 's/.*_id=\([0-9]*\).*/\1/'); RA "rm -f files/run/cmd.fifo; touch files/run/cmd.fifo"
adb shell "am start -a android.intent.action.VIEW -t text/plain -d content://media/external/file/$ID -n $PKG/.MainActivity" >/dev/null; sleep 3
B=$(RA "cat files/run/cmd.fifo" | tr -d '\r'); case "$B" in *"mhyos-buka '/sdcard/Download/"*"uji baru"*) lulus "berkas lewat penyedia konten terbuka ($B)";; *) gagal "penyedia konten ($ID, $B)";; esac
adb shell "cmd package query-activities -a android.intent.action.VIEW -t application/pdf -d content://x/y" | grep -q "$PKG" && lulus "MhyOs muncul di pilihan Buka dengan" || gagal "MhyOs tidak muncul di Buka dengan"
RA "rm -f files/run/cmd.fifo"

# Paket tambahan
js "Linux.paketPasang('esp32');'ok'" >/dev/null; sleep 4
periksa "paket ESP32 terpasang" "JSON.parse(Linux.paket())[0].ada" true
[ "$(RA "cat files/rootfs/opt/arduino/hardware/esp32/isi" | tr -d '\r')" = core ] && lulus "isi paket ada di Linux" || gagal "isi paket"
js "document.getElementById('bSetFoot').click();document.querySelector('[data-p=aplikasi]').click();'ok'" >/dev/null; sleep 2; layar 18_paket
js "Linux.paketHapus('esp32');document.getElementById('setClose').click();'ok'" >/dev/null; sleep 2
periksa "paket bisa dihapus" "JSON.parse(Linux.paket())[0].ada" false
