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
