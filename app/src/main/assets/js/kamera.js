// Aplikasi Kamera MhyOs. Gambar kamera tampil langsung dari Android, tidak lewat layar Linux, jadi tidak patah-patah.
(function () {
  const $ = (id) => document.getElementById(id);
  const win = $('cam'), video = $('camV'), img = $('camI'), msg = $('camMsg');
  let face = 'front', stream = null, gen = 0, api = null;
  const say = (t) => { msg.textContent = t || ''; msg.classList.toggle('hidden', !t); };
  function stop() {
    gen++;
    if (stream) stream.getTracks().forEach((t) => t.stop());
    stream = null; video.srcObject = null; img.removeAttribute('src'); img.classList.add('hidden');
  }
  async function start() {
    stop();
    const g = gen;
    say('Menyalakan kamera');
    win.classList.toggle('front', face === 'front');
    const mau = { facingMode: face === 'front' ? 'user' : 'environment', frameRate: { ideal: 30 } };
    for (const u of [{ width: { ideal: 1920 }, height: { ideal: 1080 } }, {}]) {
      try {
        const s = await navigator.mediaDevices.getUserMedia({ video: Object.assign({}, mau, u), audio: false });
        if (g !== gen) { s.getTracks().forEach((t) => t.stop()); return; }
        stream = s; video.srcObject = s; video.classList.remove('hidden');
        await video.play().catch(() => { });
        say(''); return;
      } catch (e) {
        if (g !== gen) return;
        if (e && e.name === 'NotAllowedError') { say('Izinkan akses kamera untuk MhyOs, lalu buka Kamera lagi'); return; }
      }
    }
    // Kamera sedang dipakai aplikasi Linux, jadi ikut menonton aliran yang sama
    video.classList.add('hidden'); img.classList.remove('hidden'); img.crossOrigin = 'anonymous';
    img.onload = () => { if (g === gen) say(''); };
    img.onerror = () => { if (g === gen) say('Kamera tidak bisa dibuka. Tutup aplikasi lain yang memakai kamera, lalu coba lagi'); };
    img.src = 'http://127.0.0.1:8090/video?cam=' + face + '&w=1280&h=720';
  }
  function shoot() {
    const src = img.classList.contains('hidden') ? video : img;
    const w = src.videoWidth || src.naturalWidth, h = src.videoHeight || src.naturalHeight;
    if (!w) return;
    const c = document.createElement('canvas'); c.width = w; c.height = h;
    c.getContext('2d').drawImage(src, 0, 0);
    const f = $('camFlash'); f.classList.remove('go'); void f.offsetWidth; f.classList.add('go');
    const d = new Date(), p = (n) => String(n).padStart(2, '0');
    const name = 'Foto_' + d.getFullYear() + p(d.getMonth() + 1) + p(d.getDate()) + '_' + p(d.getHours()) + p(d.getMinutes()) + p(d.getSeconds()) + '.jpg';
    let url;
    try { url = c.toDataURL('image/jpeg', .93); } catch (e) { api.toast('Foto gagal diambil'); return; }
    let path = '';
    try { path = api.L.savePhoto ? api.L.savePhoto(name, url.slice(url.indexOf(',') + 1)) : ''; } catch (e) { }
    if (path) { $('camTh').style.backgroundImage = 'url(' + url + ')'; $('camTh').classList.add('ada'); api.toast('Foto tersimpan di ' + path.replace(/^.*?(DCIM|Android)/, '$1')); } else api.toast('Foto gagal disimpan, periksa izin penyimpanan');
  }
  function close() { stop(); win.classList.add('hidden'); api.focus(); }
  $('camX').addEventListener('click', close);
  $('camSw').addEventListener('click', () => { face = face === 'front' ? 'back' : 'front'; start(); });
  $('camShot').addEventListener('click', shoot);
  $('camTh').addEventListener('click', () => { close(); api.launch('thunar /sdcard/DCIM/MhyOs'); });
  document.addEventListener('visibilitychange', () => { if (win.classList.contains('hidden')) return; if (document.hidden) stop(); else start(); });
  window.Kamera = { init(a) { api = a; }, open() { win.classList.remove('hidden'); start(); }, close, isOpen: () => !win.classList.contains('hidden') };
})();
