// Cangkang Linux Tab. Kaca, dock dan bilah menu digambar di sini, layar Linux datang dari noVNC.
const L = window.Linux || mockLinux();
const $ = (id) => document.getElementById(id);
const S = 1.25; // resolusi desktop dibanding piksel CSS layar, supaya tajam tapi tetap ringan

let rfb = null, RFB = null, started = false, retry = 0, wantRunning = false, userStopped = false;

function geom() {
  let w = Math.round(innerWidth * S), h = Math.round(innerHeight * S);
  return [w - (w % 2), h - (h % 2)];
}

function startLinux() {
  const [w, h] = geom();
  wantRunning = true;
  started = true;
  L.start(w, h, Math.round(96 * S));
}

function setBoot(title, msg, pct, err) {
  $('boot').classList.remove('gone');
  $('bt').textContent = title;
  $('bm').textContent = msg;
  $('bp').style.width = Math.max(2, pct) + '%';
  $('bb').classList.toggle('hidden', !err);
}

async function poll() {
  let s = {};
  try { s = JSON.parse(L.status()); } catch (e) { }
  if (s.state === 'extracting') setBoot('Menyiapkan Linux', 'Hanya sekali, sekitar satu sampai tiga menit. Progres ' + s.progress + '%', s.progress);
  else if (s.state === 'starting') setBoot('Menyalakan desktop', s.message || 'Sebentar lagi', s.progress);
  else if (s.state === 'error') { setBoot('Ada masalah', s.message || 'Gagal', 100, true); wantRunning = false; }
  else if (s.state === 'running') { if (!rfb && !userStopped && retry <= 8) { wantRunning = true; started = true; await connect(); } }
  else if (s.state === 'idle' && !started) startLinux();
  setTimeout(poll, 600);
}

async function connect() {
  if (!RFB) RFB = (await import('../novnc/core/rfb.js')).default;
  setBoot('Menghubungkan', 'Membuka layar desktop', 100);
  const el = $('desk');
  el.textContent = '';
  rfb = new RFB(el, 'ws://127.0.0.1:6080', { shared: true });
  rfb.scaleViewport = true;
  rfb.resizeSession = false;
  rfb.clipViewport = false;
  rfb.background = '#1c1c22';
  rfb.qualityLevel = 7;
  rfb.compressionLevel = 2;
  rfb.addEventListener('connect', () => { retry = 0; $('boot').classList.add('gone'); rfb.focus(); });
  rfb.addEventListener('disconnect', () => {
    rfb = null;
    if (userStopped) return;
    if (++retry > 8) setBoot('Terputus', 'Layar desktop terputus', 100, true);
  });
}

// Dock
document.querySelectorAll('.app').forEach((b) => {
  b.addEventListener('click', () => {
    b.classList.remove('bounce'); void b.offsetWidth; b.classList.add('bounce');
    let cmd = b.dataset.cmd;
    if (cmd) L.run(cmd);
    if (rfb) rfb.focus();
  });
});

// Menu
const menu = $('menu');
$('mApple').addEventListener('click', (e) => { e.stopPropagation(); menu.classList.toggle('hidden'); });
document.addEventListener('click', () => menu.classList.add('hidden'));
menu.addEventListener('click', async (e) => {
  const a = e.target.dataset.a;
  if (!a) return;
  menu.classList.add('hidden');
  if (a === 'restart') { userStopped = false; retry = 0; L.stop(); if (rfb) { rfb.disconnect(); rfb = null; } wantRunning = false; setTimeout(startLinux, 800); }
  if (a === 'stop') { userStopped = true; wantRunning = false; started = true; L.stop(); if (rfb) { rfb.disconnect(); rfb = null; } setBoot('Desktop berhenti', 'Ketuk Coba lagi untuk menyalakan', 100, true); }
  if (a === 'log') showLog();
  if (a === 'reset') { userStopped = false; retry = 0; wantRunning = false; if (rfb) { rfb.disconnect(); rfb = null; } L.reset(); started = false; setBoot('Menghapus', 'Linux akan dipasang ulang', 5); }
});
$('bRetry').addEventListener('click', () => { userStopped = false; retry = 0; if (rfb) { rfb.disconnect(); rfb = null; } L.stop(); setTimeout(startLinux, 600); });
$('bLog').addEventListener('click', showLog);
function showLog() { const p = $('bl'); p.textContent = L.log() || '(catatan kosong)'; p.classList.remove('hidden'); $('boot').classList.remove('gone'); $('bb').classList.remove('hidden'); }

// Papan ketik layar dan layar penuh
let kbdOn = false, full = true;
$('mKbd').addEventListener('click', () => { kbdOn = !kbdOn; L.keyboard(kbdOn); if (kbdOn) $('kbd').focus(); else if (rfb) rfb.focus(); });
$('mFull').addEventListener('click', () => { full = !full; L.immersive(full); });

const SPECIAL = { Backspace: 0xFF08, Enter: 0xFF0D, Tab: 0xFF09, Escape: 0xFF1B, ArrowLeft: 0xFF51, ArrowUp: 0xFF52, ArrowRight: 0xFF53, ArrowDown: 0xFF54, Delete: 0xFFFF };
const kbd = $('kbd');
function tap(sym) { if (rfb) { rfb.sendKey(sym, null, true); rfb.sendKey(sym, null, false); } }
kbd.addEventListener('keydown', (e) => { if (SPECIAL[e.key]) { tap(SPECIAL[e.key]); e.preventDefault(); } });
kbd.addEventListener('input', () => {
  for (const ch of kbd.value) { const cp = ch.codePointAt(0); tap(cp < 256 ? cp : 0x01000000 + cp); }
  kbd.value = '';
});

// Jam dan baterai
function tick() {
  const d = new Date();
  const hari = ['Min', 'Sen', 'Sel', 'Rab', 'Kam', 'Jum', 'Sab'][d.getDay()];
  $('clock').textContent = hari + ' ' + d.getDate() + '  ' + String(d.getHours()).padStart(2, '0') + '.' + String(d.getMinutes()).padStart(2, '0');
}
tick(); setInterval(tick, 15000);
if (navigator.getBattery) navigator.getBattery().then((b) => {
  const u = () => { $('batt').textContent = Math.round(b.level * 100) + '%' + (b.charging ? ' +' : ''); };
  u(); b.addEventListener('levelchange', u); b.addEventListener('chargingchange', u);
});

window.onAndroidBack = () => { if (!menu.classList.contains('hidden')) { menu.classList.add('hidden'); return true; } return true; };

// Cadangan untuk uji di Chrome biasa, tanpa Android
function mockLinux() {
  let t0 = Date.now(), st = 'idle';
  return {
    status() {
      const dt = (Date.now() - t0) / 1000;
      if (st === 'idle') return JSON.stringify({ state: 'idle', progress: 0 });
      if (dt < 4) return JSON.stringify({ state: 'extracting', progress: Math.round(dt * 25) });
      if (dt < 6) return JSON.stringify({ state: 'starting', progress: 60, message: 'Menyalakan desktop' });
      return JSON.stringify({ state: 'error', progress: 100, message: 'Mode uji tanpa Android' });
    },
    start() { st = 'run'; t0 = Date.now(); }, stop() { }, run() { }, reset() { }, log() { return 'uji lokal'; },
    keyboard() { }, immersive() { },
  };
}

poll();
