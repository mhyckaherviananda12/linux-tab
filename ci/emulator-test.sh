#!/bin/bash
# Uji aplikasi di emulator tablet Android 13 (WebView 109). Hasil ditaruh di folder test-out.
# Uji umum ada di sini. Uji khusus aplikasi ditulis di ci/uji-aplikasi.sh.

OUT=test-out
mkdir -p "$OUT"
RES="$OUT/hasil.txt"
: > "$RES"
PKG=app.linuxtab
LULUS=0
GAGAL=0
catat() { echo "$1" | tee -a "$RES"; }
lulus() { LULUS=$((LULUS + 1)); catat "LULUS  $1"; }
gagal() { GAGAL=$((GAGAL + 1)); catat "GAGAL  $1"; }
layar() { adb exec-out screencap -p > "$OUT/$1.png"; }
# Sambungan DevTools emulator kadang putus (socket hang up). Disambung ulang lalu dicoba lagi.
js() {
  local out n
  for n in 1 2 3; do
    out=$(node ci/cdp.js "$1")
    case "$out" in
      CDPFAIL*|TIMEOUT) anr; sambung_devtools >/dev/null 2>&1; sleep 2 ;;
      *) printf '%s\n' "$out"; return 0 ;;
    esac
  done
  printf '%s\n' "$out"
}

# Emulator di CI kadang menampilkan "System UI isn't responding". Dialog itu ditutup dengan Wait.
anr() {
  for _ in 1 2 3; do
    python3 ci/ui.py has "responding" >/dev/null 2>&1 || return 0
    python3 ci/ui.py tap "^Wait$" >/dev/null 2>&1
    sleep 2
  done
}

periksa() {
  # periksa "nama" "ekspresi js" "pola yang diharapkan"
  local hasil
  hasil=$(js "$2" 2>&1)
  if echo "$hasil" | grep -qE "$3"; then lulus "$1 ($hasil)"; else gagal "$1 (dapat: $hasil)"; fi
}

tunggu_js() {
  # tunggu_js "ekspresi bernilai true" detik
  local i
  for i in $(seq 1 "$2"); do
    if [ "$(js "$1" 2>/dev/null)" = "true" ]; then return 0; fi
    sleep 1
  done
  return 1
}

# Pastikan aplikasi ada di depan (pemilih berkas yang macet ditutup dengan tombol kembali)
di_depan() { adb shell dumpsys activity activities 2>/dev/null | grep -E "mResumedActivity|topResumedActivity" | grep -q "$PKG"; }
ke_aplikasi() {
  local i
  anr
  for i in 1 2 3 4; do
    di_depan && return 0
    adb shell input keyevent KEYCODE_BACK
    sleep 2
    anr
  done
  di_depan || { adb shell am start -n $PKG/.MainActivity >/dev/null; sleep 4; }
  sambung_devtools >/dev/null 2>&1
}

sambung_devtools() {
  local pid i
  for i in $(seq 1 30); do
    pid=$(adb shell pidof $PKG | tr -d '\r')
    if [ -n "$pid" ]; then
      adb forward --remove-all >/dev/null 2>&1
      adb forward tcp:9222 localabstract:webview_devtools_remote_$pid >/dev/null
      if curl -s http://127.0.0.1:9222/json | grep -q appassets; then return 0; fi
    fi
    sleep 1
  done
  return 1
}

catat "Perangkat: $(adb shell getprop ro.product.model | tr -d '\r'), Android $(adb shell getprop ro.build.version.release | tr -d '\r')"
catat "WebView: $(adb shell dumpsys webviewupdate | grep -m1 'Current WebView package' | tr -d '\r')"
adb shell wm size | tee -a "$RES"
adb install -r -g apk/MhyOs-uji.apk && lulus "pasang APK" || gagal "pasang APK"
adb shell mkdir -p /sdcard/Download
for f in ci/data/*; do [ -f "$f" ] && adb push "$f" /sdcard/Download/ >/dev/null; done
adb shell content call --uri content://media --method scan_volume --arg external_primary >/dev/null 2>&1
adb logcat -c
[ -f ci/uji-siap.sh ] && source ci/uji-siap.sh

# 1. Buka aplikasi
adb shell am start -n $PKG/.MainActivity
sleep 8
anr
if sambung_devtools; then lulus "WebView dapat diperiksa"; else gagal "WebView dapat diperiksa"; fi
tunggu_js "document.readyState === 'complete'" 25 >/dev/null
periksa "halaman termuat" "document.readyState" "complete"
periksa "jembatan Android ada" "typeof Android === 'object' && typeof Android.saveFile === 'function'" "true"
periksa "tidak ada kesalahan JS saat mulai" "JSON.stringify(window.__errs||[])" '^\[\]$'
layar 01_dibuka

# 2. Uji khusus aplikasi
if [ -f ci/uji-aplikasi.sh ]; then ke_aplikasi; source ci/uji-aplikasi.sh; fi

# 3. Rotasi layar dan tombol kembali
ke_aplikasi
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1
sleep 3
adb shell settings put system user_rotation 0
sleep 3
layar 91_putar
periksa "tidak ada kesalahan JS sampai akhir" "JSON.stringify(window.__errs||[])" '^\[\]$'
adb shell input keyevent KEYCODE_BACK
sleep 2
layar 92_setelah_kembali

adb logcat -d | grep -iE "chromium|console|AndroidRuntime|FATAL|$PKG" | tail -300 > "$OUT/logcat.txt"
if grep -q "FATAL EXCEPTION" "$OUT/logcat.txt"; then gagal "tidak ada crash"; else lulus "tidak ada crash"; fi

catat "RINGKASAN lulus=$LULUS gagal=$GAGAL"
exit 0
