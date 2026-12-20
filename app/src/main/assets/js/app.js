// Cangkang MhyOs. Kaca, dock dan bilah menu digambar di sini, layar Linux datang dari noVNC.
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
  if (s.state === 'extracting') setBoot('Menyiapkan MhyOs', 'Hanya sekali setelah pasang atau perbarui, beberapa menit. Progres ' + s.progress + '%', s.progress);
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
  rfb.background = '#cfe0f7';
  rfb.qualityLevel = 7;
  rfb.compressionLevel = 2;
  rfb.addEventListener('connect', () => { retry = 0; $('boot').classList.add('gone'); rfb.focus(); });
  rfb.addEventListener('disconnect', () => {
    rfb = null;
    if (userStopped) return;
    if (++retry > 8) setBoot('Terputus', 'Layar desktop terputus', 100, true);
  });
}

// Katalog aplikasi dan ikonnya (ikon diambil dari Linux saat build)
let APPS = [], ICONS = {};
const FALLBACK = { files: 'ic-folder', home: 'ic-folder', sdcard: 'ic-folder', terminal: 'ic-term', chromium: 'ic-web', notepad: 'ic-note', settings: 'ic-set' };
function esc(t) { return String(t).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c])); }
function icon(a) {
  if (a && a.svg) return '<img class="ai" src="icons-mhyos/' + a.svg + '" alt="">';
  if (a && ICONS[a.id]) return '<img class="ai" src="icons/' + ICONS[a.id] + '" alt="">';
  return '<span class="ic ' + ((a && FALLBACK[a.id]) || 'ic-apps') + '"></span>';
}
const byId = (id) => APPS.find((a) => a.id === id);
function appOf(cls) {
  for (const a of APPS) { if (a.cls && new RegExp(a.cls, 'i').test(cls)) return a; }
  return null;
}
function launch(cmd) { L.run(cmd); closeAll(); if (rfb) rfb.focus(); }

// Start
const start = $('start'), pmenu = $('pmenu'), jump = $('jump'), sq = $('sq');
function view(v) { ['vPinned', 'vAll', 'vSearch'].forEach((x) => $(x).classList.toggle('hidden', x !== v)); }
function closeAll() { start.classList.add('hidden'); pmenu.classList.add('hidden'); jump.classList.add('hidden'); sq.value = ''; sq.blur(); view('vPinned'); }
function openStart(search) {
  pmenu.classList.add('hidden'); jump.classList.add('hidden');
  start.classList.remove('hidden'); view('vPinned');
  if (search) setTimeout(() => sq.focus(), 50);
}
$('bStart').addEventListener('click', (e) => { e.stopPropagation(); if (start.classList.contains('hidden')) openStart(false); else closeAll(); });
$('bSearch').addEventListener('click', (e) => { e.stopPropagation(); openStart(true); });
$('power').addEventListener('click', (e) => { e.stopPropagation(); pmenu.classList.toggle('hidden'); });
$('bAll').addEventListener('click', (e) => { e.stopPropagation(); view('vAll'); });
$('bBack').addEventListener('click', (e) => { e.stopPropagation(); view('vPinned'); });
document.addEventListener('click', (e) => { if (!start.contains(e.target) && !pmenu.contains(e.target) && !jump.contains(e.target)) closeAll(); });
start.addEventListener('click', (e) => { const b = e.target.closest('[data-cmd]'); if (b) launch(b.dataset.cmd); });
jump.addEventListener('click', (e) => { const b = e.target.closest('[data-cmd]'); if (b) launch(b.dataset.cmd); });

function renderStart() {
  $('grid').innerHTML = APPS.filter((a) => a.start).map((a) => '<button class="tile" data-cmd="' + esc(a.cmd) + '">' + icon(a) + esc(a.name) + '</button>').join('');
  $('rec').innerHTML = ['home', 'sdcard', 'allapps'].map(byId).filter(Boolean).map((a) =>
    '<button data-cmd="' + esc(a.cmd) + '">' + icon(a) + '<div><u>' + esc(a.name) + '</u><i>' + ({ home: 'Beranda MhyOs', sdcard: 'Berkas Android', allapps: 'Semua program yang terpasang' }[a.id]) + '</i></div></button>').join('');
  const sorted = APPS.slice().sort((x, y) => x.name.localeCompare(y.name, 'id'));
  let last = '', h = '';
  for (const a of sorted) {
    const l = a.name[0].toUpperCase();
    if (l !== last) { h += '<div class="letter">' + l + '</div>'; last = l; }
    h += '<button data-cmd="' + esc(a.cmd) + '">' + icon(a) + esc(a.name) + '</button>';
  }
  $('alist').innerHTML = h;
}
function searchRender() {
  const q = sq.value.trim().toLowerCase();
  if (!q) { view('vPinned'); return; }
  view('vSearch');
  const hits = APPS.filter((a) => a.name.toLowerCase().includes(q) || a.id.includes(q) || a.cmd.split(' ')[0].toLowerCase().startsWith(q));
  let h = hits.map((a, i) => '<button data-cmd="' + esc(a.cmd) + '"' + (i === 0 ? ' class="first"' : '') + '>' + icon(a) + '<div>' + esc(a.name) + '<i>Aplikasi</i></div></button>').join('');
  h += '<button data-cmd="' + esc(sq.value.trim()) + '"' + (hits.length ? '' : ' class="first"') + '><span class="cmdic">&gt;_</span><div>Jalankan ' + esc(sq.value.trim()) + '<i>Perintah terminal</i></div></button>';
  $('sTitle').textContent = hits.length ? 'Hasil terbaik' : 'Tidak ada aplikasi yang cocok';
  $('slist').innerHTML = h;
}
sq.addEventListener('input', searchRender);
sq.addEventListener('keydown', (e) => { if (e.key === 'Enter') { const f = $('slist').querySelector('.first'); if (f) launch(f.dataset.cmd); } if (e.key === 'Escape') closeAll(); });
sq.addEventListener('click', (e) => e.stopPropagation());

// Taskbar: aplikasi yang disematkan ditambah jendela yang sedang terbuka
let WIN = { w: [] }, lastWinJson = '', cycle = {};
function groups() {
  const g = [];
  const add = (key, app, cls) => { let x = g.find((y) => y.key === key); if (!x) { x = { key, app, cls, wins: [] }; g.push(x); } return x; };
  APPS.filter((a) => a.taskbar).forEach((a) => add(a.id, a));
  for (const w of WIN.w || []) {
    const a = appOf(w.cls);
    add(a ? a.id : 'cls:' + w.cls, a, w.cls).wins.push(w);
  }
  return g;
}
function renderTaskbar() {
  const prev = new Set([...document.querySelectorAll('#tbApps .tb.run')].map((b) => b.dataset.key));
  $('tbApps').innerHTML = groups().map((x) => {
    const run = x.wins.length > 0, act = x.wins.some((w) => w.act && !w.min);
    const title = x.app ? x.app.name : (x.wins[0] && x.wins[0].title) || x.cls;
    return '<button class="tb app' + (run ? ' run' : '') + (act ? ' act' : '') + (run && !prev.has(x.key) ? ' pop' : '') + '" data-key="' + esc(x.key) + '" aria-label="' + esc(title) + '">' + icon(x.app) + '</button>';
  }).join('');
}
function tbClick(key) {
  const x = groups().find((y) => y.key === key);
  if (!x) return;
  closeAll();
  if (!x.wins.length) { if (x.app) launch(x.app.cmd); return; }
  const act = x.wins.find((w) => w.act && !w.min);
  if (act && x.wins.length === 1) { L.run('xdotool windowminimize ' + act.id); return; }
  let i = 0;
  if (act) i = (x.wins.indexOf(act) + 1) % x.wins.length;
  else if (cycle[key] !== undefined) i = cycle[key] % x.wins.length;
  cycle[key] = i;
  L.run('wmctrl -ia ' + x.wins[i].id);
  if (rfb) rfb.focus();
}
function tbJump(key, btn) {
  const x = groups().find((y) => y.key === key);
  if (!x) return;
  let h = '<div class="h">' + icon(x.app) + esc(x.app ? x.app.name : x.cls) + '</div>';
  h += x.wins.map((w) => '<button data-cmd="wmctrl -ia ' + w.id + '">' + esc(w.title || 'Jendela') + '</button>').join('');
  h += '<hr>';
  if (x.app) h += '<button data-cmd="' + esc(x.app.cmd) + '">Buka jendela baru</button>';
  if (x.wins.length) h += '<button data-cmd="' + x.wins.map((w) => 'wmctrl -ic ' + w.id).join('; ') + '">' + (x.wins.length > 1 ? 'Tutup semua jendela' : 'Tutup jendela') + '</button>';
  jump.innerHTML = h;
  start.classList.add('hidden'); pmenu.classList.add('hidden');
  jump.classList.remove('hidden');
  const r = btn.getBoundingClientRect();
  jump.style.left = Math.max(8, Math.min(innerWidth - jump.offsetWidth - 8, r.left + r.width / 2 - jump.offsetWidth / 2)) + 'px';
}
let pressT = null, pressed = false;
$('tbApps').addEventListener('pointerdown', (e) => {
  const b = e.target.closest('.tb.app'); if (!b) return;
  pressed = false;
  pressT = setTimeout(() => { pressed = true; tbJump(b.dataset.key, b); }, 480);
});
['pointerup', 'pointerleave', 'pointercancel'].forEach((ev) => $('tbApps').addEventListener(ev, () => clearTimeout(pressT)));
$('tbApps').addEventListener('click', (e) => {
  const b = e.target.closest('.tb.app'); if (!b) return;
  e.stopPropagation();
  if (pressed) { pressed = false; return; }
  tbClick(b.dataset.key);
});
$('tbApps').addEventListener('contextmenu', (e) => { e.preventDefault(); });
function pollWindows() {
  let j = '';
  try { j = L.windows ? L.windows() : ''; } catch (e) { }
  if (j && j !== lastWinJson) {
    lastWinJson = j;
    try { WIN = JSON.parse(j); if (!WIN.w) WIN.w = []; } catch (e) { WIN = { w: [] }; }
    renderTaskbar();
  }
  setTimeout(pollWindows, 700);
}

async function loadCatalog() {
  try { APPS = (await (await fetch('apps.json')).json()).apps; } catch (e) { APPS = []; }
  try { ICONS = await (await fetch('icons/index.json')).json(); } catch (e) { ICONS = {}; }
  renderStart(); renderTaskbar(); pollWindows();
}
loadCatalog();
pmenu.addEventListener('click', async (e) => {
  const a = e.target.dataset.a;
  if (!a) return;
  closeAll();
  if (a === 'restart') { userStopped = false; retry = 0; L.stop(); if (rfb) { rfb.disconnect(); rfb = null; } wantRunning = false; setTimeout(startLinux, 800); }
  if (a === 'stop') { userStopped = true; wantRunning = false; started = true; L.stop(); if (rfb) { rfb.disconnect(); rfb = null; } setBoot('Desktop berhenti', 'Ketuk Coba lagi untuk menyalakan', 100, true); }
  if (a === 'log') showLog();
  if (a === 'reset') { userStopped = false; retry = 0; wantRunning = false; if (rfb) { rfb.disconnect(); rfb = null; } L.reset(); started = false; setBoot('Menghapus', 'MhyOs akan dipasang ulang', 5); }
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

// Papan USB (Arduino, ESP32) yang tersambung lewat jembatan USB
let usbInfo = {};
function pollUsb() {
  try { usbInfo = JSON.parse(L.usb ? L.usb() : '{}'); } catch (e) { usbInfo = {}; }
  const b = $('mUsb');
  b.classList.toggle('hidden', !usbInfo.attached);
  b.classList.toggle('busy', !!usbInfo.open);
  let cam = {};
  try { cam = JSON.parse(L.camera ? L.camera() : '{}'); } catch (e) { }
  $('mCam').classList.toggle('hidden', !cam.open);
  setTimeout(pollUsb, 1500);
}
$('mUsb').addEventListener('click', () => {
  const m = usbInfo.attached ? 'Papan ' + usbInfo.name + ' di port ' + usbInfo.port + (usbInfo.open ? ', sedang dipakai ' + usbInfo.baud + ' baud' : '') : 'Tidak ada papan USB';
  if (L.toast) L.toast(m); else if (window.Android && Android.toast) Android.toast(m);
});
pollUsb();

// Jam
function tick() {
  const d = new Date(), p = (n) => String(n).padStart(2, '0');
  $('ctime').textContent = p(d.getHours()) + '.' + p(d.getMinutes());
  $('cdate').textContent = p(d.getDate()) + '/' + p(d.getMonth() + 1) + '/' + d.getFullYear();
}
tick(); setInterval(tick, 15000);

window.onAndroidBack = () => { closeAll(); return true; };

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
    windows() { return JSON.stringify(window.__mockWin || { w: [] }); },
    usb() { return JSON.stringify(window.__mockUsb || {}); },
    camera() { return JSON.stringify(window.__mockCam || {}); },
  };
}

if (!window.Linux && location.search.includes('demo')) { import('./demo.js').then((m) => { document.getElementById('boot').style.display = 'none'; m.demo(); }); } else poll();
