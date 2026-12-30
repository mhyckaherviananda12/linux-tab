// Cangkang MhyOs. Taskbar, Start, panel, dan Pengaturan digambar di sini, layar Linux datang dari noVNC.
const L = window.Linux || mockLinux();
const A = window.Android || {};
const $ = (id) => document.getElementById(id);
const store = {
  get(k, d) { try { const v = localStorage.getItem('mhyos.' + k); return v === null ? d : JSON.parse(v); } catch (e) { return d; } },
  set(k, v) { try { localStorage.setItem('mhyos.' + k, JSON.stringify(v)); } catch (e) { } },
};

/* ---------------- Tema dan wallpaper ---------------- */
const WALLS = [['aurora', 'Aurora'], ['senja', 'Senja'], ['laut', 'Laut'], ['malam', 'Malam']];
let theme = store.get('tema', 'terang');      // terang, gelap, otomatis
let wall = store.get('wallpaper', 'aurora');
const mq = window.matchMedia ? matchMedia('(prefers-color-scheme: dark)') : null;
function isDark() { return theme === 'gelap' || (theme === 'otomatis' && mq && mq.matches); }
function applyTheme(sendLinux) {
  const dark = isDark();
  document.body.classList.toggle('dark', dark);
  document.body.classList.toggle('light', !dark);
  $('desk').style.backgroundImage = 'url("wallpapers/mhyos-' + wall + '-kecil.jpg")';
  $('tDark').classList.toggle('on', dark);
  $('tDarkS').textContent = dark ? 'Nyala' : 'Mati';
  if (sendLinux) L.run('mhyos-tema ' + (dark ? 'gelap' : 'terang') + ' ' + wall);
}
if (mq && mq.addEventListener) mq.addEventListener('change', () => { if (theme === 'otomatis') applyTheme(true); });

/* ---------------- Menyalakan Linux ---------------- */
const SCALES = { kecil: 1.0, sedang: 1.25, besar: 1.5 };
let skala = store.get('skala', 'sedang');
let S = SCALES[skala] || 1.25; // resolusi desktop dibanding piksel CSS layar
let rfb = null, RFB = null, started = false, retry = 0, wantRunning = false, userStopped = false, themedOnce = false;

function geom() {
  let w = Math.round(innerWidth * S), h = Math.round(innerHeight * S);
  return [w - (w % 2), h - (h % 2)];
}
function startLinux() {
  const [w, h] = geom();
  wantRunning = true;
  started = true;
  themedOnce = false;
  L.start(w, h, Math.round(96 * S));
}
function setBoot(title, msg, pct, err) {
  $('boot').classList.remove('gone');
  $('bt').textContent = title;
  $('bm').textContent = msg;
  $('bp').style.width = Math.max(2, pct) + '%';
  $('bb').classList.toggle('hidden', !err);
  $('bring').classList.toggle('hidden', !!err);
}
async function poll() {
  let s = {};
  try { s = JSON.parse(L.status()); } catch (e) { }
  if (s.state === 'extracting') setBoot('Menyiapkan MhyOs', (s.message || 'Sebentar lagi') + '. Hanya sekali, aplikasi lain boleh dibuka sambil menunggu', s.progress);
  else if (s.state === 'starting') setBoot('Menyalakan MhyOs', s.message || 'Sebentar lagi', s.progress);
  else if (s.state === 'error') { setBoot('Ada masalah', s.message || 'Gagal', 100, true); wantRunning = false; }
  else if (s.state === 'running') { if (!rfb && !userStopped && retry <= 8) { wantRunning = true; started = true; await connect(); } }
  else if (s.state === 'idle' && !started) startLinux();
  setTimeout(poll, s.state === 'running' && rfb ? 2000 : 400);
}
// Mesin gambar. "cepat" digambar langsung oleh Android, "cadangan" memakai noVNC bila yang cepat tidak bisa jalan.
let mesin = store.get('mesin', 'cepat'), cepatGagal = 0;
const bisaCepat = () => mesin === 'cepat' && !!L.layarMulai && cepatGagal < 2;
async function connect() {
  if (bisaCepat()) return connectCepat();
  if (!RFB) RFB = (await import('../novnc/core/rfb.js')).default;
  setBoot('Menghubungkan', 'Membuka layar desktop', 100);
  const el = $('desk');
  el.textContent = '';
  rfb = new RFB(el, 'ws://127.0.0.1:' + (window.__wsPort || 6081), { shared: true });
  rfb.scaleViewport = true;
  rfb.resizeSession = false;
  rfb.clipViewport = false;
  rfb.background = 'transparent';
  rfb.qualityLevel = 6;
  rfb.compressionLevel = 1;
  rfb.addEventListener('connect', () => {
    retry = 0; $('boot').classList.add('gone'); rfb.focus(); desktopSiap();
    if (!themedOnce) { themedOnce = true; applyTheme(true); }
  });
  rfb.addEventListener('clipboard', (e) => { if (window.Android && Android.copyText && e.detail.text) Android.copyText(e.detail.text); });
  rfb.addEventListener('disconnect', () => {
    rfb = null;
    if (userStopped) return;
    if (++retry > 8) setBoot('Terputus', 'Layar desktop terputus', 100, true);
  });
}
// Setelah desktop tampil, buka berkas yang menunggu dan pasang paket yang belum ada
function desktopSiap() {
  if (!bisaBuka) setTimeout(() => { if (L.paketOtomatis) L.paketOtomatis(); }, 12000);
  setTimeout(() => { bisaBuka = true; window.onBuka(); }, 700);
}
async function connectCepat() {
  setBoot('Menghubungkan', 'Membuka layar desktop', 100);
  let Kb = null;
  try { Kb = (await import('../novnc/core/input/keyboard.js')).default; } catch (e) { }
  $('desk').textContent = '';
  rfb = new Layar($('desk'), L, Kb);
  rfb.addEventListener('connect', () => {
    retry = 0; cepatGagal = 0; $('boot').classList.add('gone'); rfb.focus(); rfb.onPena = () => { document.body.classList.add('touchmode'); closeAll(); hideBar(); };
    desktopSiap();
    if (!themedOnce) { themedOnce = true; applyTheme(true); }
  });
  rfb.addEventListener('disconnect', (e) => {
    rfb = null;
    if (!e.detail.seen) cepatGagal++;
    if (userStopped) return;
    if (++retry > 8) setBoot('Terputus', 'Layar desktop terputus', 100, true);
  });
}
function restartDesktop() {
  bisaBuka = false;
  userStopped = false; retry = 0; L.stop();
  if (rfb) { rfb.disconnect(); rfb = null; }
  wantRunning = false; setTimeout(startLinux, 800);
}

/* ---------------- Katalog aplikasi ---------------- */
let APPS = [], ICONS = {};
const FALLBACK = { files: 'ic-folder', home: 'ic-folder', sdcard: 'ic-folder', terminal: 'ic-term', notepad: 'ic-note', settings: 'ic-set' };
function esc(t) { return String(t).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c])); }
// Aplikasi tanpa logo memakai huruf depannya, bukan gambar kotak-kotak yang sama semua
function letterIcon(n) {
  n = String(n || '?').split('.').pop() || '?';
  let h = 0; for (const c of n) h = (h * 31 + c.charCodeAt(0)) % 360;
  return '<span class="ai lt" style="background:linear-gradient(145deg,hsl(' + h + ',72%,60%),hsl(' + (h + 24) + ',70%,44%))">' + esc(n[0].toUpperCase()) + '</span>';
}
function icon(a, cls) {
  if (a && a.svg) return '<img class="ai" src="icons-mhyos/' + a.svg + '" alt="">';
  if (a && ICONS[a.id]) return '<img class="ai" src="icons/' + ICONS[a.id] + '" alt="">';
  if (a && FALLBACK[a.id]) return '<span class="ic ' + FALLBACK[a.id] + '"></span>';
  return letterIcon(a ? a.name : cls);
}
const byId = (id) => APPS.find((a) => a.id === id);
function appOf(cls) {
  for (const a of APPS) { if (a.cls && new RegExp(a.cls, 'i').test(cls)) return a; }
  return null;
}
function launch(cmd) {
  closeAll();
  if (cmd === '@settings') { openSettings('sistem'); return; }
  if (cmd === '@camera') { Kamera.open(); return; }
  markLaunch(cmd);
  L.run(cmd);
  if (rfb) rfb.focus();
}
// Ikon berdenyut sampai jendelanya muncul, supaya ketukan langsung terlihat ditanggapi
const LAUNCH = {};
function markLaunch(cmd) {
  const a = APPS.find((x) => x.cmd === cmd); if (!a || !a.cls) return;
  const k = appKey(a);
  LAUNCH[k] = { until: Date.now() + 30000, n: (WIN.w || []).filter((w) => keyOf(w).key === k).length };
  renderTaskbar();
}
function appKey(a) { return APPS.find((x) => x.cls === a.cls).id; }
function toast(m) {
  const t = $('toast');
  t.textContent = m; t.classList.remove('hidden');
  clearTimeout(toast.t); toast.t = setTimeout(() => t.classList.add('hidden'), 2600);
}

/* ---------------- Sentuh atau mouse ---------------- */
// Tanpa mouse layar bekerja sebagai layar sentuh biasa. Kursor baru tampil setelah mouse digerakkan.
function setPointer(e) { document.body.classList.toggle('touchmode', e.pointerType !== 'mouse'); }
['pointerdown', 'pointermove'].forEach((n) => window.addEventListener(n, setPointer, { capture: true, passive: true }));
document.body.classList.add('touchmode');

let sentuh = store.get('sentuh', 'gulir'); // gulir atau tarik
// Jari di isi jendela menggulir. Di bilah judul, tepi, bilah gulir, desktop, dan aplikasi gambar jari menarik seperti mouse.
const DRAG_APPS = /drawing|gimp|inkscape|krita|scratch|kolourpaint/i; // Xournal++ dan MyPaint dipakai dengan pena, jarinya tetap menggulir
function scrollAt(cx, cy) {
  if (sentuh === 'tarik') return false;
  const m = fbMap(); if (!m) return false;
  const x = (cx - m.l) / m.sx, y = (cy - m.t) / m.sy, ws = (WIN.w || []).filter((w) => !w.min && w.w);
  const frame = (w) => x >= w.x - 8 && x <= w.x + w.w + 8 && y >= w.y - 40 * S && y <= w.y + w.h + 8;
  const isi = (w) => x > w.x + 8 && x < w.x + w.w - 16 * S && y > w.y + (w.full ? 0 : 42 * S) && y < w.y + w.h - 8;
  const top = ws.find((w) => w.act && frame(w));
  const w = top || ws.find(isi);
  return !!w && isi(w) && !DRAG_APPS.test(w.cls);
}
Sentuh.attach($('desk'), {
  rfb: () => rfb, scrollAt,
  onStart: () => { document.body.classList.add('touchmode'); closeAll(); hideBar(); },
  buzz: () => { try { if (A.vibrate) A.vibrate(18); } catch (e) { } },
});
// Aplikasi satu layar penuh (F11 atau video) menutupi semuanya. Taskbar dipanggil dari tepi bawah.
let barT = 0;
function hideBar() { clearTimeout(barT); document.body.classList.remove('showbar'); }
function showBar() { document.body.classList.add('showbar'); clearTimeout(barT); barT = setTimeout(hideBar, 4000); }
['pointerdown', 'pointerenter'].forEach((n) => $('tepi').addEventListener(n, showBar));

/* ---------------- Gerak ---------------- */
function replay(el, cls) { el.classList.remove(cls); void el.offsetWidth; el.classList.add(cls); }
// Menempelkan HTML baru ke elemen lama dengan mengubah bagian yang berbeda saja, supaya transisi CSS sempat berjalan.
function morph(a, b) {
  const na = Array.prototype.slice.call(a.childNodes), nb = Array.prototype.slice.call(b.childNodes);
  for (let i = 0; i < nb.length; i++) {
    const y = nb[i], x = na[i];
    if (!x) { a.appendChild(y); continue; }
    if (x.nodeType !== y.nodeType || x.nodeName !== y.nodeName) { a.replaceChild(y, x); continue; }
    if (x.nodeType === 3) { if (x.nodeValue !== y.nodeValue) x.nodeValue = y.nodeValue; continue; }
    if (x.nodeType === 1) {
      Array.prototype.slice.call(x.attributes).forEach((at) => { if (!y.hasAttribute(at.name)) x.removeAttribute(at.name); });
      Array.prototype.slice.call(y.attributes).forEach((at) => { if (x.getAttribute(at.name) !== at.value) x.setAttribute(at.name, at.value); });
      morph(x, y);
    }
  }
  for (let i = na.length - 1; i >= nb.length; i--) a.removeChild(na[i]);
}

/* ---------------- Panel ---------------- */
const start = $('start'), pmenu = $('pmenu'), jump = $('jump'), sq = $('sq'), qs = $('qs'), cal = $('cal');
function view(v) { ['vPinned', 'vAll', 'vSearch'].forEach((x) => $(x).classList.toggle('hidden', x !== v)); }
function closeAll() {
  [start, pmenu, jump, qs, cal].forEach((p) => p.classList.add('hidden'));
  $('bQs').classList.remove('open'); $('bClock').classList.remove('open');
  sq.value = ''; sq.blur(); view('vPinned');
}
function toggle(p, btn) {
  const was = !p.classList.contains('hidden');
  closeAll();
  if (!was) { p.classList.remove('hidden'); if (btn) btn.classList.add('open'); }
  return !was;
}
$('bStart').addEventListener('click', (e) => { e.stopPropagation(); toggle(start); });
$('bSearch').addEventListener('click', (e) => { e.stopPropagation(); if (toggle(start)) setTimeout(() => sq.focus(), 60); });
$('bQs').addEventListener('click', (e) => { e.stopPropagation(); if (toggle(qs, $('bQs'))) { refreshQs(); setTimeout(pollStatus, 220); } });
$('bClock').addEventListener('click', (e) => { e.stopPropagation(); if (toggle(cal, $('bClock'))) { calOff = 0; renderCal(); } });
$('power').addEventListener('click', (e) => { e.stopPropagation(); pmenu.classList.toggle('hidden'); });
$('bAll').addEventListener('click', (e) => { e.stopPropagation(); view('vAll'); });
$('bBack').addEventListener('click', (e) => { e.stopPropagation(); view('vPinned'); });
$('bSetFoot').addEventListener('click', (e) => { e.stopPropagation(); closeAll(); openSettings('sistem'); });
$('bUser').addEventListener('click', (e) => { e.stopPropagation(); closeAll(); openSettings('tentang'); });
$('bSetQs').addEventListener('click', (e) => { e.stopPropagation(); closeAll(); openSettings('personal'); });
document.addEventListener('click', (e) => {
  if (![start, qs, cal, jump, $('settings')].some((p) => p.contains(e.target))) closeAll();
});
start.addEventListener('click', (e) => { const b = e.target.closest('[data-cmd]'); if (b) launch(b.dataset.cmd); });
jump.addEventListener('click', (e) => { const b = e.target.closest('[data-cmd]'); if (b) launch(b.dataset.cmd); });
qs.addEventListener('click', (e) => e.stopPropagation());
cal.addEventListener('click', (e) => e.stopPropagation());

function renderStart() {
  $('grid').innerHTML = APPS.filter((a) => a.start).map((a) => '<button class="tile" data-cmd="' + esc(a.cmd) + '">' + icon(a) + esc(a.name) + '</button>').join('');
  $('rec').innerHTML = ['home', 'sdcard', 'allapps'].map(byId).filter(Boolean).map((a) =>
    '<button data-cmd="' + esc(a.cmd) + '">' + icon(a) + '<div><u>' + esc(a.name) + '</u><i>' + ({ home: 'Beranda MhyOs', sdcard: 'Berkas Android', allapps: 'Semua program yang terpasang' }[a.id]) + '</i></div></button>').join('');
  const sorted = APPS.filter((a) => !a.hidden).slice().sort((x, y) => x.name.localeCompare(y.name, 'id'));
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
  const hits = APPS.filter((a) => !a.hidden && (a.name.toLowerCase().includes(q) || a.id.includes(q) || a.cmd.split(' ')[0].toLowerCase().startsWith(q)));
  let h = hits.map((a, i) => '<button data-cmd="' + esc(a.cmd) + '"' + (i === 0 ? ' class="first"' : '') + '>' + icon(a) + '<div>' + esc(a.name) + '<i>Aplikasi</i></div></button>').join('');
  h += '<button data-cmd="' + esc(sq.value.trim()) + '"' + (hits.length ? '' : ' class="first"') + '><span class="cmdic">&gt;_</span><div>Jalankan ' + esc(sq.value.trim()) + '<i>Perintah terminal</i></div></button>';
  $('sTitle').textContent = hits.length ? 'Hasil terbaik' : 'Tidak ada aplikasi yang cocok';
  $('slist').innerHTML = h;
}
sq.addEventListener('input', searchRender);
sq.addEventListener('keydown', (e) => { if (e.key === 'Enter') { const f = $('slist').querySelector('.first'); if (f) launch(f.dataset.cmd); } if (e.key === 'Escape') closeAll(); });
sq.addEventListener('click', (e) => e.stopPropagation());

/* ---------------- Taskbar ---------------- */
let WIN = { w: [] }, lastWinJson = '', cycle = {};
function groups() {
  const g = [];
  const add = (key, app, cls) => { let x = g.find((y) => y.key === key); if (!x) { x = { key, app, cls, wins: [] }; g.push(x); } return x; };
  APPS.filter((a) => a.taskbar).forEach((a) => add(a.id, a));
  Object.keys(LAUNCH).forEach((k) => { if (LAUNCH[k].until < Date.now()) delete LAUNCH[k]; else add(k, byId(k)); });
  for (const w of WIN.w || []) {
    const a = appOf(w.cls);
    add(a ? a.id : 'cls:' + w.cls, a, w.cls).wins.push(w);
  }
  return g;
}
function tbEl(key) { return Array.prototype.find.call($('tbApps').children, (b) => b.dataset.key === key && !b.classList.contains('leaving')); }
function renderTaskbar() {
  const box = $('tbApps'), gs = groups(), first = !box.children.length;
  const keys = new Set(gs.map((x) => x.key));
  Array.prototype.slice.call(box.children).forEach((b) => {
    if (!keys.has(b.dataset.key) && !b.classList.contains('leaving')) { b.classList.add('leaving'); setTimeout(() => { if (b.parentNode) b.parentNode.removeChild(b); }, 130); }
  });
  const live = () => { let c = box.firstChild; while (c && c.classList.contains('leaving')) c = c.nextSibling; return c; };
  let cur = live();
  gs.forEach((x) => {
    const run = x.wins.length > 0, act = x.wins.some((w) => w.act && !w.min);
    const title = x.app ? x.app.name : (x.wins[0] && x.wins[0].title) || x.cls;
    let el = tbEl(x.key), baru = false;
    if (!el) {
      el = document.createElement('button');
      el.className = 'tb app'; el.dataset.key = x.key; el.innerHTML = icon(x.app, x.cls); baru = true;
      if (!first) { el.classList.add('enter'); setTimeout(() => el.classList.remove('enter'), 220); }
    }
    const wasRun = el.classList.contains('run');
    if (LAUNCH[x.key] && x.wins.length > LAUNCH[x.key].n) delete LAUNCH[x.key];
    el.classList.toggle('loading', !!LAUNCH[x.key]);
    el.classList.toggle('run', run); el.classList.toggle('act', act);
    if (run && !wasRun && !baru) { replay(el, 'pop'); setTimeout(() => el.classList.remove('pop'), 460); }
    if (el.getAttribute('aria-label') !== title) el.setAttribute('aria-label', title);
    if (el === cur) { cur = el.nextSibling; while (cur && cur.classList.contains('leaving')) cur = cur.nextSibling; }
    else box.insertBefore(el, cur);
  });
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
const ICO = {
  win: '<svg viewBox="0 0 24 24"><rect x="3.5" y="5" width="17" height="14" rx="2.5"/><path d="M3.5 9h17"/></svg>',
  plus: '<svg viewBox="0 0 24 24"><path d="M12 5v14M5 12h14"/></svg>',
  x: '<svg viewBox="0 0 24 24"><path d="M6 6l12 12M18 6 6 18"/></svg>',
};
function tbJump(key, btn) {
  const x = groups().find((y) => y.key === key);
  if (!x) return;
  let h = x.wins.map((w) => '<button data-cmd="wmctrl -ia ' + w.id + '">' + ICO.win + esc(w.title || 'Jendela') + '</button>').join('');
  if (x.app) h += '<button data-cmd="' + esc(x.app.cmd) + '">' + icon(x.app).replace('class="ai"', 'class="ai" style="width:18px;height:18px"') + 'Buka jendela baru</button>';
  if (x.wins.length) h += '<button class="danger" data-cmd="' + x.wins.map((w) => 'wmctrl -ic ' + w.id).join('; ') + '">' + ICO.x + (x.wins.length > 1 ? 'Tutup semua jendela' : 'Tutup jendela') + '</button>';
  jump.innerHTML = h;
  closeAll();
  jump.classList.remove('hidden');
  const r = btn.getBoundingClientRect();
  jump.style.left = Math.max(8, Math.min(innerWidth - jump.offsetWidth - 8, r.left + r.width / 2 - jump.offsetWidth / 2)) + 'px';
  jump.style.bottom = (innerHeight - r.top + 14) + 'px';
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
/* Bayangan gerak. Jendela Linux muncul dan hilang seketika di layar VNC, jadi bingkai kaca meluncur dari atau ke ikon taskbar supaya terasa mulus. */
let winSeen = false;
function fbMap() {
  const c = document.querySelector('#desk canvas');
  if (!c || !c.width) return null;
  const r = c.getBoundingClientRect();
  return { l: r.left, t: r.top, sx: r.width / c.width, sy: r.height / c.height };
}
function ghost(rect, app, key) {
  const m = fbMap(), layer = $('ghosts'), btn = tbEl(key);
  if (!m || !btn || !layer.animate || rect.w < 40 || rect.h < 30) return;
  const g = document.createElement('div'), b = btn.getBoundingClientRect();
  const x = m.l + rect.x * m.sx, y = m.t + rect.y * m.sy, w = rect.w * m.sx, h = rect.h * m.sy;
  g.className = 'ghost';
  g.style.cssText = 'left:' + x + 'px;top:' + y + 'px;width:' + w + 'px;height:' + h + 'px';
  if (app) g.innerHTML = icon(app);
  layer.appendChild(g);
  const ke = 'translate(' + (b.left + b.width / 2 - x - w / 2) + 'px,' + (b.top + b.height / 2 - y - h / 2) + 'px) scale(' + b.width / w + ',' + b.height / h + ')';
  const a = g.animate([{ transform: 'none', opacity: .8 }, { transform: ke, opacity: 0 }], { duration: 200, easing: 'cubic-bezier(.3,0,.4,1)' });
  a.onfinish = () => g.remove();
}
function keyOf(w) { const a = appOf(w.cls); return { key: a ? a.id : 'cls:' + w.cls, app: a }; }
function ghostDiff(lama, baru) {
  if (!winSeen) { winSeen = true; return; }
  const om = {};
  (lama.w || []).forEach((w) => { om[w.id] = w; });
  // Jendela yang dibuka langsung tampil apa adanya. Hanya yang diminimalkan yang diberi gerak, supaya terlihat ke mana perginya.
  (baru.w || []).forEach((w) => { const o = om[w.id]; if (o && !o.min && w.min) { const k = keyOf(w); ghost(o, k.app, k.key); } });
}
function pollWindows() {
  let j = '';
  try { j = L.windows ? L.windows() : ''; } catch (e) { }
  if (j && j !== lastWinJson) {
    lastWinJson = j;
    const lama = WIN;
    try { WIN = JSON.parse(j); if (!WIN.w) WIN.w = []; } catch (e) { WIN = { w: [] }; }
    renderTaskbar();
    const top = (WIN.w || []).find((x) => x.act && !x.min);
    document.body.classList.toggle('docked', !!(top && (top.max || top.full)));
    document.body.classList.toggle('fullwin', !!top && !!top.full);
    try { ghostDiff(lama, WIN); } catch (e) { }
  }
  if (Object.keys(LAUNCH).some((k) => LAUNCH[k].until < Date.now())) renderTaskbar();
  setTimeout(pollWindows, 200);
}

/* ---------------- Pengaturan cepat dan status ---------------- */
let kbdOn = false, full = true, usbInfo = {}, camInfo = {}, battery = null;
function setTile(id, on, txt) { $(id).classList.toggle('on', !!on); if (txt !== undefined) $(id + 'S').textContent = txt; }
function refreshQs() {
  setTile('tKbd', kbdOn, kbdOn ? 'Tampil' : 'Tersembunyi');
  setTile('tFull', full, full ? 'Nyala' : 'Mati');
  setTile('tUsb', usbInfo.attached, usbInfo.attached ? (usbInfo.open ? 'Dipakai ' + usbInfo.baud + ' baud' : 'Tersambung') : 'Tidak ada');
  if (L.volume) $('qVol').value = L.volume(-1);
  setTile('tCam', camInfo.open, camInfo.open ? 'Sedang dipakai' : 'Tidak dipakai');
  $('qBat').textContent = battery ? 'Baterai ' + Math.round(battery.level * 100) + '%' + (battery.charging ? ', mengisi' : '') : '';
}
$('tDark').addEventListener('click', () => { theme = isDark() ? 'terang' : 'gelap'; store.set('tema', theme); applyTheme(true); refreshSettings(); });
$('tKbd').addEventListener('click', () => { kbdOn = !kbdOn; L.keyboard(kbdOn); if (kbdOn) $('kbd').focus(); else if (rfb) rfb.focus(); refreshQs(); });
$('tFull').addEventListener('click', () => { full = !full; L.immersive(full); refreshQs(); });
$('qVol').addEventListener('input', () => { if (L.volume) L.volume(+$('qVol').value); });
$('tUsb').addEventListener('click', () => { closeAll(); openSettings('perangkat'); });
$('tCam').addEventListener('click', () => { closeAll(); openSettings('perangkat'); });
$('tShot').addEventListener('click', () => {
  closeAll();
  L.run('mkdir -p /sdcard/Pictures/MhyOs 2>/dev/null; scrot -o "/sdcard/Pictures/MhyOs/Layar_$(date +%Y%m%d_%H%M%S).png" || scrot -o "$HOME/Layar_$(date +%Y%m%d_%H%M%S).png"');
  toast('Tangkapan layar disimpan ke Pictures/MhyOs');
});
let storInfo = [], printInfo = {}, paketInfo = [];
/* ---------------- Paket tambahan (ESP32) ---------------- */
function bacaPaket() { try { paketInfo = JSON.parse(L.paket ? L.paket() : '[]'); } catch (e) { paketInfo = []; } }
window.onPaket = () => { bacaPaket(); if (!settings.classList.contains('hidden') && curPage === 'aplikasi') renderPage('aplikasi'); };
function pollPaket() {
  clearTimeout(pollPaket.t);
  if (settings.classList.contains('hidden') || curPage !== 'aplikasi') return;
  bacaPaket(); renderPage('aplikasi');
  if (paketInfo.some((p) => p.aktif)) pollPaket.t = setTimeout(pollPaket, 800);
}
function kartuPaket() {
  if (!paketInfo.length) return '';
  const ik = SI('<rect x="6" y="6" width="12" height="12" rx="2"/><path d="M9 2.5V6M15 2.5V6M9 18v3.5M15 18v3.5M2.5 9H6M2.5 15H6M18 9h3.5M18 15h3.5"/>');
  return '<h3>Papan untuk Arduino IDE</h3><div class="card">' + paketInfo.map((p) => row(ik, esc(p.nama),
    p.aktif ? esc(p.pesan) + '<span class="prog"><span style="width:' + p.persen + '%"></span></span>' : p.galat ? 'Gagal. ' + esc(p.galat) : esc(p.ket) + (p.ada ? '' : '. Unduhan ' + p.mb + ' MB, terpasang ' + p.besar + ' MB'),
    p.aktif ? '<span class="tag on">' + p.persen + '%</span>' : p.ada ? '<button class="btn" data-paket-hapus="' + esc(p.id) + '">Hapus</button>' : '<button class="btn" data-paket="' + esc(p.id) + '">Pasang</button>')).join('') + '</div>';
}

/* ---------------- Berkas dari Android ---------------- */
let bisaBuka = false;
window.onBuka = () => {
  if (!bisaBuka || !L.ambilBuka) return;
  let l = []; try { l = JSON.parse(L.ambilBuka()); } catch (e) { }
  l.forEach((p) => { toast('Membuka ' + p.split('/').pop()); L.run("mhyos-buka '" + p.replace(/'/g, "'\\''") + "'"); });
  if (l.length) { settings.classList.add('hidden'); if (Kamera.isOpen()) Kamera.close(); closeAll(); }
};

window.onStorageChange = () => { if (!$('settings').classList.contains('hidden') && curPage === 'perangkat') setTimeout(() => renderPage('perangkat'), 600); };
function pollStatus() {
  const lihat = !settings.classList.contains('hidden') && curPage === 'perangkat', dekat = lihat || !qs.classList.contains('hidden');
  try { usbInfo = JSON.parse(L.usb ? L.usb() : '{}'); } catch (e) { usbInfo = {}; }
  try { camInfo = JSON.parse(L.camera ? L.camera() : '{}'); } catch (e) { camInfo = {}; }
  if (lihat) {
    try { storInfo = JSON.parse(L.storage ? L.storage() : '[]'); } catch (e) { storInfo = []; }
    try { printInfo = JSON.parse(L.printer ? L.printer() : '{}'); } catch (e) { printInfo = {}; }
  }
  $('mUsb').classList.toggle('hidden', !usbInfo.attached);
  $('mCam').classList.toggle('hidden', !camInfo.open);
  $('icNet').style.opacity = navigator.onLine ? 1 : .35;
  if (battery) $('batFill').style.width = Math.max(1.5, battery.level * 11.4) + 'px';
  if (dekat && !lihat) refreshQs();
  if (lihat) renderPage('perangkat');
  clearTimeout(pollStatus.t); pollStatus.t = setTimeout(pollStatus, dekat ? 1500 : 5000);
}
$('mUsb').addEventListener('click', (e) => { e.stopPropagation(); closeAll(); openSettings('perangkat'); });
$('mCam').addEventListener('click', (e) => { e.stopPropagation(); closeAll(); openSettings('perangkat'); });
if (navigator.getBattery) navigator.getBattery().then((b) => { battery = b; }).catch(() => { });

/* ---------------- Kalender ---------------- */
let calOff = 0;
const BULAN = ['Januari', 'Februari', 'Maret', 'April', 'Mei', 'Juni', 'Juli', 'Agustus', 'September', 'Oktober', 'November', 'Desember'];
const HARI = ['Minggu', 'Senin', 'Selasa', 'Rabu', 'Kamis', 'Jumat', 'Sabtu'];
function renderCal() {
  const now = new Date();
  const first = new Date(now.getFullYear(), now.getMonth() + calOff, 1);
  $('calTitle').textContent = BULAN[first.getMonth()] + ' ' + first.getFullYear();
  let h = ['Sn', 'Sl', 'Rb', 'Km', 'Jm', 'Sb', 'Mg'].map((d) => '<div class="wd">' + d + '</div>').join('');
  const lead = (first.getDay() + 6) % 7;
  const startD = new Date(first); startD.setDate(1 - lead);
  for (let i = 0; i < 42; i++) {
    const d = new Date(startD); d.setDate(startD.getDate() + i);
    const today = d.toDateString() === now.toDateString();
    h += '<div class="d' + (d.getMonth() !== first.getMonth() ? ' mute' : '') + (today ? ' today' : '') + '">' + d.getDate() + '</div>';
  }
  $('calGrid').innerHTML = h;
  replay($('calGrid'), 'flip');
  $('calDay').textContent = HARI[now.getDay()] + ', ' + now.getDate() + ' ' + BULAN[now.getMonth()] + ' ' + now.getFullYear();
}
$('calPrev').addEventListener('click', () => { calOff--; renderCal(); });
$('calNext').addEventListener('click', () => { calOff++; renderCal(); });

/* ---------------- Aplikasi Pengaturan ---------------- */
let curPage = 'sistem';
const settings = $('settings');
function openSettings(p) { settings.classList.remove('hidden'); renderPage(p || curPage, true); if (curPage === 'perangkat') setTimeout(pollStatus, 220); if (curPage === 'aplikasi') setTimeout(pollPaket, 220); }
$('setClose').addEventListener('click', () => { settings.classList.add('hidden'); if (rfb) rfb.focus(); });
$('setNav').addEventListener('click', (e) => { const b = e.target.closest('[data-p]'); if (b) { renderPage(b.dataset.p, b.dataset.p !== curPage); if (curPage === 'perangkat') setTimeout(pollStatus, 220); if (curPage === 'aplikasi') setTimeout(pollPaket, 220); } });
function row(iconSvg, title, sub, right) {
  return '<div class="row2">' + (iconSvg || '') + '<div class="rt"><b>' + title + '</b>' + (sub ? '<i>' + sub + '</i>' : '') + '</div>' + (right || '') + '</div>';
}
const SI = (p) => '<svg class="ri" viewBox="0 0 24 24">' + p + '</svg>';
function refreshSettings() { if (!settings.classList.contains('hidden')) renderPage(curPage); }
function renderPage(p, anim) {
  curPage = p;
  document.querySelectorAll('#setNav [data-p]').forEach((b) => b.classList.toggle('on', b.dataset.p === p));
  const m = $('setMain');
  let h = '';
  if (p === 'sistem') {
    const seg = Object.keys(SCALES).map((k) => '<button data-skala="' + k + '" class="' + (k === skala ? 'on' : '') + '">' + k[0].toUpperCase() + k.slice(1) + '</button>').join('');
    h = '<h2>Sistem</h2><div class="card hero"><div class="prev" style="background-image:url(wallpapers/mhyos-' + wall + '-kecil.jpg)"></div><div><b>MhyOs</b><i>Desktop Linux di tablet</i><br><br><span class="tag">' + (isDark() ? 'Mode gelap' : 'Mode terang') + '</span></div></div>' +
      '<h3>Tampilan</h3><div class="card">' +
      row(SI('<rect x="3" y="4" width="18" height="12" rx="2"/><path d="M8 20h8"/>'), 'Ukuran tampilan', 'Teks dan jendela Linux. Desktop dinyalakan ulang saat diganti', '<div class="seg" id="segSkala">' + seg + '</div>') +
      row(SI('<path d="M4 9V5a1 1 0 0 1 1-1h4M20 9V5a1 1 0 0 0-1-1h-4M4 15v4a1 1 0 0 0 1 1h4M20 15v4a1 1 0 0 1-1 1h-4"/>'), 'Layar penuh', 'Sembunyikan bilah status dan navigasi Android', '<button class="btn" id="sFull">' + (full ? 'Matikan' : 'Nyalakan') + '</button>') +
      '</div><h3>Layar sentuh</h3><div class="card">' +
      row(SI('<path d="M9 11V5.5a1.5 1.5 0 0 1 3 0V10l5 1.2a2 2 0 0 1 1.5 2.3L17.8 18a3 3 0 0 1-3 2.5h-2.4a3 3 0 0 1-2.4-1.2L6 14.5a1.5 1.5 0 0 1 2.2-2z"/>'), 'Geser satu jari', 'Gulir seperti di tablet, atau tarik seperti menahan tombol mouse. Tahan untuk klik kanan', '<div class="seg">' + [['gulir', 'Gulir'], ['tarik', 'Tarik']].map(([k, n]) => '<button data-sentuh="' + k + '" class="' + (k === sentuh ? 'on' : '') + '">' + n + '</button>').join('') + '</div>') +
      row(SI('<rect x="3" y="4" width="18" height="12" rx="2"/><path d="M8 20h8M10 7.5l4 2.5-4 2.5z"/>'), 'Mesin gambar', 'Cepat digambar langsung oleh tablet. Pilih Cadangan hanya bila layar bermasalah', '<div class="seg">' + [['cepat', 'Cepat'], ['cadangan', 'Cadangan']].map(([k, n]) => '<button data-mesin="' + k + '" class="' + (k === mesin ? 'on' : '') + '">' + n + '</button>').join('') + '</div>') +
      '</div><h3>Daya dan pemulihan</h3><div class="card">' +
      row(SI('<path d="M20 11a8 8 0 1 0-2.3 5.7M20 4v7h-7"/>'), 'Mulai ulang desktop', 'Semua jendela Linux ditutup', '<button class="btn" id="sRestart">Mulai ulang</button>') +
      row(SI('<path d="M7 4h7l4 4v12H7zM10 12h5M10 16h5"/>'), 'Catatan sistem', 'Untuk mencari tahu bila ada masalah', '<button class="btn" id="sLog">Lihat</button>') +
      row(SI('<path d="M5 7h14M10 7V4.5h4V7M7 7l1 13h8l1-13"/>'), 'Pasang ulang MhyOs', 'Semua berkas di dalam Linux dihapus', '<button class="btn" id="sReset">Pasang ulang</button>') +
      row(SI('<circle cx="12" cy="12" r="3"/><path d="M12 3v3M12 18v3M3 12h3M18 12h3"/>'), 'Pengaturan Linux lanjutan', 'Pengaturan XFCE bawaan', '<button class="btn" id="sAdv">Buka</button>') + '</div>';
  } else if (p === 'personal') {
    const seg = [['terang', 'Terang'], ['gelap', 'Gelap'], ['otomatis', 'Ikuti Android']].map(([k, n]) => '<button data-tema="' + k + '" class="' + (k === theme ? 'on' : '') + '">' + n + '</button>').join('');
    h = '<h2>Personalisasi</h2><div class="card hero"><div class="prev" style="background-image:url(wallpapers/mhyos-' + wall + '-kecil.jpg)"></div><div><b>' + (WALLS.find((w) => w[0] === wall) || ['', ''])[1] + '</b><i>Wallpaper saat ini</i></div></div>' +
      '<h3>Mode warna</h3><div class="card">' + row(SI('<path d="M20 14.5A8 8 0 0 1 9.5 4a8 8 0 1 0 10.5 10.5z"/>'), 'Tema', 'Berlaku untuk taskbar, menu, dan jendela Linux', '<div class="seg" id="segTema">' + seg + '</div>') + '</div>' +
      '<h3>Wallpaper</h3><div class="card" style="padding:14px"><div class="wps">' + WALLS.map(([k, n]) => '<button data-wall="' + k + '" class="' + (k === wall ? 'on' : '') + '" style="background-image:url(wallpapers/mhyos-' + k + '-kecil.jpg)"><span>' + n + '</span></button>').join('') + '</div></div>';
  } else if (p === 'perangkat') {
    const u = usbInfo.attached ? '<span class="tag">' + (usbInfo.open ? 'Dipakai ' + usbInfo.baud + ' baud' : 'Tersambung') + '</span>' : '<span class="tag off">Tidak ada</span>';
    const c = camInfo.open ? '<span class="tag">Sedang dipakai</span>' : '<span class="tag off">Siaga</span>';
    h = '<h2>Perangkat</h2><h3>Papan USB</h3><div class="card">' +
      row(SI('<path d="M12 3v14M12 3l-2.5 3h5zM12 13l-5-3V7.5M12 11l5-3V6"/><circle cx="12" cy="19" r="2"/>'), usbInfo.attached ? esc(usbInfo.name || 'Papan USB') : 'Belum ada papan', 'Arduino, ESP32, CH340, CP2102 lewat kabel OTG. Port Linux ' + esc(usbInfo.port || '/run/linuxtab/ttyUSB0'), u) +
      row(SI('<path d="M8 4h8M9 4v5l-4 9a2 2 0 0 0 2 3h10a2 2 0 0 0 2-3l-4-9V4"/>'), 'Arduino IDE', 'Port sudah diatur, tinggal tekan Upload', '<button class="btn" data-open="arduino-ide">Buka</button>') + '</div>' +
      '<h3>Kamera dan webcam</h3><div class="card">' +
      row(SI('<path d="M4 8.5A2.5 2.5 0 0 1 6.5 6h1.8l1.4-2h4.6l1.4 2h1.8A2.5 2.5 0 0 1 20 8.5v8a2.5 2.5 0 0 1-2.5 2.5h-11A2.5 2.5 0 0 1 4 16.5z"/><circle cx="12" cy="12.5" r="3.4"/>'), 'Kamera tablet', 'Tampil sebagai webcam di Chromium, OpenCV, dan aplikasi Linux lain. /dev/video0 depan, /dev/video1 belakang', c) +
      row(SI('<rect x="4" y="5" width="16" height="11" rx="2.5"/><circle cx="12" cy="10.5" r="2.6"/><path d="M9 20h6M12 16v4"/>'), 'Webcam USB', camInfo.external ? 'Terbaca sebagai /dev/video2 dan cv2.VideoCapture(2)' : 'Colok lewat kabel OTG. Hanya terbaca bila Android tablet mendukung kamera USB', camInfo.external ? '<span class="tag">Tersambung</span>' : '<span class="tag off">Tidak ada</span>') +
      row(SI('<circle cx="12" cy="12" r="8"/><circle cx="12" cy="12" r="3"/>'), 'Aplikasi Kamera', 'Memotret dan menyimpan ke DCIM/MhyOs', '<button class="btn" data-open="@camera">Buka</button>') + '</div>' +
      '<h3>Penyimpanan USB</h3><div class="card">' +
      (storInfo.length ? storInfo.map((v) => row(SI('<rect x="7" y="2.5" width="10" height="7" rx="1"/><rect x="5" y="9.5" width="14" height="12" rx="2.5"/><path d="M10 5.5h.01M14 5.5h.01"/>'), esc(v.name || 'Flashdisk'), esc(v.path) + (v.readonly ? ', hanya baca' : (v.writable ? '' : ', menulis mungkin dibatasi Android')), '<button class="btn" data-open="thunar &quot;' + esc(v.path) + '&quot;">Buka</button>')).join('')
        : row(SI('<rect x="7" y="2.5" width="10" height="7" rx="1"/><rect x="5" y="9.5" width="14" height="12" rx="2.5"/>'), 'Belum ada flashdisk', 'Colok flashdisk atau kartu SD lewat kabel OTG, lalu buka dari sini atau File Explorer bagian USB', '<span class="tag off">Tidak ada</span>')) + '</div>' +
      '<h3>Printer</h3><div class="card">' +
      row(SI('<path d="M7 9V3.5h10V9M7 17H5a2 2 0 0 1-2-2v-4a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v4a2 2 0 0 1-2 2h-2"/><rect x="7" y="14" width="10" height="7" rx="1"/>'), 'Printer MhyOs', 'Pilih printer MhyOs saat mencetak dari aplikasi mana pun. Android lalu membuka dialog Cetak untuk printer USB, printer WiFi, atau simpan PDF' + (printInfo.jobs ? '. Terakhir ' + esc(printInfo.last) : ''), '<button class="btn" data-open="mhyos-uji-cetak">Cetak halaman uji</button>') + '</div>' +
      '<h3>Masukan</h3><div class="card">' +
      row(SI('<rect x="3" y="6" width="18" height="12" rx="2.5"/><path d="M7 10h.01M11 10h.01M15 10h.01M8 14h8"/>'), 'Papan ketik layar', 'Tampilkan papan ketik Android untuk mengetik di Linux', '<button class="btn" id="sKbd">' + (kbdOn ? 'Sembunyikan' : 'Tampilkan') + '</button>') + '</div>';
  } else if (p === 'aplikasi') {
    h = '<h2>Aplikasi</h2><h3>Terpasang di MhyOs</h3><div class="card">' +
      APPS.filter((a) => a.start && a.cmd !== '@settings').map((a) => row(icon(a), esc(a.name), esc(a.cmd === '@camera' ? 'Kamera tablet' : a.cmd.split(' ')[0]), '<button class="btn" data-open="' + esc(a.cmd) + '">Buka</button>')).join('') + '</div>' +
      kartuPaket() + '<h3>Tambah aplikasi</h3><div class="card">' + row(SI('<path d="M12 5v14M5 12h14"/>'), 'Pasang program Linux lain', 'Lewat Terminal, misalnya sudo apt install gimp', '<button class="btn" data-open="xfce4-terminal">Terminal</button>') + '</div>';
  } else if (p === 'tentang') {
    let ver = '';
    try { ver = A.version ? A.version() : ''; } catch (e) { }
    h = '<h2>Tentang MhyOs</h2><div class="card hero"><img src="icons-mhyos/mhyos-logo.svg" alt="" style="width:76px;height:76px;border-radius:18px;box-shadow:var(--shadow-s)"><div><b>MhyOs</b><i>Versi ' + esc(ver || '1.0') + '</i></div></div>' +
      '<div class="card">' + row('', 'Sistem', 'Debian 12 ARM64 dengan desktop XFCE, berjalan di proot') +
      row('', 'Perangkat', 'Samsung Galaxy Tab S10 FE') + row('', 'Pemilik', 'Mhycka') +
      row('', 'Aplikasi bawaan', 'Chromium, VSCodium, Arduino IDE, LibreOffice, Thonny, dan lainnya') + '</div>';
  }
  if (anim || !m.firstChild) {
    m.classList.remove('swap'); m.innerHTML = h; m.scrollTop = 0; void m.offsetWidth; m.classList.add('swap');
  } else {
    m.classList.remove('swap');
    const t = document.createElement('template'); t.innerHTML = h; morph(m, t.content);
  }
}
$('setMain').addEventListener('click', (e) => {
  const t = e.target.closest('button'); if (!t) return;
  if (t.dataset.skala) { skala = t.dataset.skala; S = SCALES[skala]; store.set('skala', skala); renderPage('sistem'); toast('Ukuran tampilan diganti, desktop dinyalakan ulang'); restartDesktop(); }
  else if (t.dataset.mesin) { mesin = t.dataset.mesin; store.set('mesin', mesin); cepatGagal = 0; renderPage('sistem'); if (rfb) rfb.disconnect(); }
  else if (t.dataset.paket) { L.paketPasang(t.dataset.paket); setTimeout(pollPaket, 150); }
  else if (t.dataset.paketHapus) { L.paketHapus(t.dataset.paketHapus); }
  else if (t.dataset.sentuh) { sentuh = t.dataset.sentuh; store.set('sentuh', sentuh); renderPage('sistem'); }
  else if (t.dataset.tema) { theme = t.dataset.tema; store.set('tema', theme); applyTheme(true); renderPage('personal'); }
  else if (t.dataset.wall) { wall = t.dataset.wall; store.set('wallpaper', wall); applyTheme(true); renderPage('personal'); }
  else if (t.dataset.open) { settings.classList.add('hidden'); launch(t.dataset.open); }
  else if (t.id === 'sFull') { full = !full; L.immersive(full); renderPage('sistem'); }
  else if (t.id === 'sRestart') { settings.classList.add('hidden'); restartDesktop(); }
  else if (t.id === 'sLog') { settings.classList.add('hidden'); showLog(); }
  else if (t.id === 'sReset') { if (confirmReset()) { settings.classList.add('hidden'); doReset(); } }
  else if (t.id === 'sAdv') { settings.classList.add('hidden'); launch('xfce4-settings-manager'); }
  else if (t.id === 'sKbd') { kbdOn = !kbdOn; L.keyboard(kbdOn); renderPage('perangkat'); }
});
let resetArmed = 0;
function confirmReset() {
  if (Date.now() - resetArmed < 4000) return true;
  resetArmed = Date.now(); toast('Ketuk sekali lagi untuk memasang ulang MhyOs'); return false;
}
function doReset() { userStopped = false; retry = 0; wantRunning = false; if (rfb) { rfb.disconnect(); rfb = null; } L.reset(); started = false; setBoot('Menghapus', 'MhyOs akan dipasang ulang', 5); }

/* ---------------- Menu daya ---------------- */
pmenu.addEventListener('click', (e) => {
  e.stopPropagation();
  const b = e.target.closest('[data-a]'); if (!b) return;
  const a = b.dataset.a;
  closeAll();
  if (a === 'restart') restartDesktop();
  if (a === 'stop') { userStopped = true; wantRunning = false; started = true; L.stop(); if (rfb) { rfb.disconnect(); rfb = null; } setBoot('MhyOs berhenti', 'Ketuk Coba lagi untuk menyalakan', 100, true); }
  if (a === 'log') showLog();
  if (a === 'reset') { if (confirmReset()) doReset(); }
});
$('bRetry').addEventListener('click', () => { userStopped = false; retry = 0; if (rfb) { rfb.disconnect(); rfb = null; } L.stop(); setTimeout(startLinux, 600); });
$('bLog').addEventListener('click', showLog);
function showLog() { const p = $('bl'); p.textContent = L.log() || '(catatan kosong)'; p.classList.remove('hidden'); $('boot').classList.remove('gone'); $('bb').classList.remove('hidden'); $('bring').classList.add('hidden'); }

/* ---------------- Papan ketik layar ---------------- */
const SPECIAL = { Backspace: 0xFF08, Enter: 0xFF0D, Tab: 0xFF09, Escape: 0xFF1B, ArrowLeft: 0xFF51, ArrowUp: 0xFF52, ArrowRight: 0xFF53, ArrowDown: 0xFF54, Delete: 0xFFFF };
const kbd = $('kbd');
function tap(sym) { if (rfb) { rfb.sendKey(sym, null, true); rfb.sendKey(sym, null, false); } }
kbd.addEventListener('keydown', (e) => { if (SPECIAL[e.key]) { tap(SPECIAL[e.key]); e.preventDefault(); } });
kbd.addEventListener('input', () => {
  for (const ch of kbd.value) { const cp = ch.codePointAt(0); tap(cp < 256 ? cp : 0x01000000 + cp); }
  kbd.value = '';
});

/* ---------------- Jam ---------------- */
function tick() {
  const d = new Date(), p = (n) => String(n).padStart(2, '0');
  $('ctime').textContent = p(d.getHours()) + '.' + p(d.getMinutes());
  $('cdate').textContent = p(d.getDate()) + '/' + p(d.getMonth() + 1) + '/' + d.getFullYear();
}
tick(); setInterval(tick, 10000);

window.onAndroidBack = () => {
  if (Kamera.isOpen()) { Kamera.close(); return true; }
  if (!settings.classList.contains('hidden')) { settings.classList.add('hidden'); return true; }
  closeAll(); return true;
};

async function loadCatalog() {
  try { APPS = (await (await fetch('apps.json')).json()).apps; } catch (e) { APPS = []; }
  // Logo Chromium, VSCodium, Arduino, dan LibreOffice diekspor dari Linux saat build ke folder icons
  try { ICONS = await (await fetch('icons/index.json')).json(); } catch (e) { ICONS = {}; }
  renderStart(); renderTaskbar(); pollWindows();
}
Kamera.init({ L, toast, launch, focus: () => { if (rfb) rfb.focus(); } });
applyTheme(false);
loadCatalog();
pollStatus();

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
    start() { st = 'run'; t0 = Date.now(); }, stop() { }, run(c) { (window.__ran = window.__ran || []).push(c); }, reset() { }, log() { return 'uji lokal'; },
    keyboard() { }, immersive() { },
    windows() { return JSON.stringify(window.__mockWin || { w: [] }); },
    usb() { return JSON.stringify(window.__mockUsb || {}); },
    savePhoto(n, b) { window.__foto = { n, len: b.length }; return '/storage/emulated/0/DCIM/MhyOs/' + n; },
    camera() { return JSON.stringify(window.__mockCam || {}); },
    storage() { return JSON.stringify(window.__mockStor || []); },
    printer() { return JSON.stringify(window.__mockPrint || {}); },
  };
}

if (!window.Linux && location.search.includes('demo')) { import('./demo.js').then((m) => { document.getElementById('boot').style.display = 'none'; m.demo(); }); } else poll();
