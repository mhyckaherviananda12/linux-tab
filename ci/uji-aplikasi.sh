# Uji khusus aplikasi, dijalankan di dalam ci/emulator-test.sh (fungsi js, periksa, tunggu_js,
# layar, anr, ke_aplikasi, lulus, gagal sudah tersedia). Tulis alur pengguna yang sungguhan,
# misalnya mengetuk tombol, mengisi data, menyimpan, lalu memeriksa hasilnya.
#
# Contoh
# periksa "judul tampil" "document.title" "Linux Tab"
# js "document.querySelector('#tambah').click(); 'ok'" >/dev/null
# sleep 1
# layar 10_setelah_tambah
