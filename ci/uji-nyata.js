// Uji ujung ke ujung dengan X server, xfwm4, winlist, dan WsBridge sungguhan di DISPLAY :1.
const http = require('http'), fs = require('fs'), path = require('path'), { execSync, spawn } = require('child_process');
const pptr = require(process.env.PPTR || 'puppeteer-core');
const root = path.join(__dirname, '../app/src/main/assets'), out = process.argv[2] || '/tmp/uji-nyata';
fs.mkdirSync(out, { recursive: true });
const w = (ms) => new Promise((r) => setTimeout(r, ms));
const sh = (c) => { try { return execSync(c, { env: { ...process.env, DISPLAY: ':1' }, encoding: 'utf8' }); } catch (e) { return String(e.stdout || ''); } };
let gagal = 0; const cek = (b, m) => { console.log((b ? 'LULUS ' : 'GAGAL ') + m); if (!b) gagal++; };
const T = { '.js': 'text/javascript', '.css': 'text/css', '.html': 'text/html', '.svg': 'image/svg+xml', '.json': 'application/json' };
(async () => {
  const srv = http.createServer((q, r) => { const f = path.join(root, decodeURIComponent(q.url.split('?')[0])); if (!fs.existsSync(f) || fs.statSync(f).isDirectory()) { r.writeHead(404); return r.end(); } r.writeHead(200, { 'content-type': T[path.extname(f)] || 'application/octet-stream' }); fs.createReadStream(f).pipe(r); }).listen(0, '127.0.0.1');
  await w(100);
  const b = await pptr.launch({ executablePath: process.env.CHROME, headless: 'new', args: ['--no-sandbox', '--use-fake-device-for-media-stream', '--use-fake-ui-for-media-stream', '--touch-events=enabled'] });
  const p = await b.newPage(); await p.setViewport({ width: 1280, height: 800, hasTouch: true });
  const errs = []; p.on('pageerror', (e) => errs.push(String(e))); p.on('response', (r) => { if (r.status() >= 400) errs.push(r.status() + ' ' + r.url()); });
  await p.exposeFunction('__run', (c) => { spawn('bash', ['-c', c], { env: { ...process.env, DISPLAY: ':1' }, stdio: 'ignore', detached: true }); });
  await p.evaluateOnNewDocument(() => { window.Linux = { status: () => JSON.stringify({ state: 'running', progress: 100 }), start() { }, stop() { }, run: (c) => window.__run(c), log: () => '', keyboard() { }, immersive() { }, windows: () => window.__lw || '{"w":[]}', usb: () => '{}', camera: () => '{}', storage: () => '[]', printer: () => '{}', savePhoto: (n, d) => { window.__foto = d.length; return '/storage/emulated/0/DCIM/MhyOs/' + n; } }; });
  const J = () => JSON.parse(fs.readFileSync('/run/linuxtab/windows.json', 'utf8'));
  const iv = setInterval(() => p.evaluate((j) => { window.__lw = j; }, fs.readFileSync('/run/linuxtab/windows.json', 'utf8')).catch(() => { }), 50);
  await p.goto('http://127.0.0.1:' + srv.address().port + '/index.html');
  await p.waitForSelector('#desk canvas', { timeout: 20000 }); await w(2500);
  await p.screenshot({ path: out + '/1.png' });
  const cv = await p.evaluate(() => { const c = document.querySelector('#desk canvas'); return [c.width, c.height]; });
  cek(cv[0] === 1600 && cv[1] === 1000, 'layar Linux tampil lewat WsBridge ' + cv);
  const cdp = await p.createCDPSession(); const S = 1.25;
  const touch = (type, pts) => cdp.send('Input.dispatchTouchEvent', { type, touchPoints: pts.map(([x, y], id) => ({ x, y, id })) });
  const swipe = async (x0, y0, x1, y1, n = 10, dt = 16, hold = 0) => { await touch('touchStart', [[x0, y0]]); await w(hold); for (let i = 1; i <= n; i++) { await touch('touchMove', [[x0 + (x1 - x0) * i / n, y0 + (y1 - y0) * i / n]]); await w(dt); } await touch('touchEnd', []); };
  const shot = () => p.evaluate((r) => { const c = document.querySelector('#desk canvas'); const d = c.getContext('2d').getImageData(r[0], r[1], r[2], r[3]).data; let h = 0; for (let i = 0; i < d.length; i += 4) h = (h * 31 + d[i] + d[i + 1]) | 0; return h; }, [J().w[0].x, J().w[0].y, J().w[0].w, J().w[0].h]);
  let W = J().w[0];
  const cx = (W.x + W.w / 2) / S, cy = (W.y + W.h / 2) / S;
  const h0 = await shot(); await swipe(cx, cy - 60, cx, cy + 60, 6); await w(900); const h1 = await shot();
  await p.screenshot({ path: out + '/2-gulir.png' });
  cek(h0 !== h1 && J().w[0].x === W.x, 'geser satu jari di isi jendela menggulir, jendela tidak ikut pindah');
  await swipe(cx, (W.y - 14) / S, cx + 160, (W.y - 14) / S + 80, 12); await w(500);
  let W2 = J().w[0]; cek(W2.x > W.x + 150 && W2.y > W.y + 60, 'geser bilah judul memindah jendela ' + [W.x, W.y, W2.x, W2.y]);
  cek(await p.evaluate(() => [...document.querySelectorAll('body > canvas')].every((c) => getComputedStyle(c).visibility === 'hidden')), 'tanpa mouse kursor tidak terlihat');
  await p.mouse.move(500, 300); await p.mouse.move(520, 320); await w(300);
  cek(await p.evaluate(() => !document.body.classList.contains('touchmode') && [...document.querySelectorAll('body > canvas')].concat([...document.querySelectorAll('#desk canvas')]).some((c) => (c.style.zIndex === '65535' && getComputedStyle(c).visibility === 'visible') || /url/.test(getComputedStyle(c).cursor))), 'mouse digerakkan, kursor muncul');
  // ketuk memunculkan klik
  const tap = async (x, y) => { await touch('touchStart', [[x, y]]); await w(40); await touch('touchEnd', []); };
  const t2 = [(W2.x + W2.w / 2) / S, (W2.y - 14) / S];
  await tap(...t2); await w(110); await tap(t2[0] + 9, t2[1] + 5); 
  const t0 = Date.now(); let dock = 0; while (Date.now() - t0 < 4000) { if (await p.evaluate(() => document.body.classList.contains('docked'))) { dock = Date.now() - t0; break; } await w(15); }
  await w(700); W2 = J().w[0]; await p.screenshot({ path: out + '/3-maksimal.png' });
  const tb = await p.evaluate(() => { const r = document.getElementById('taskbar').getBoundingClientRect(); return [r.left, r.top - 1, r.width, r.bottom + 8]; });
  cek(W2.max && dock > 0, 'ketuk dua kali bilah judul memaksimalkan, taskbar menyatu dalam ' + dock + ' ms');
  const bawah = (W2.y + W2.h) / S; cek(Math.abs(bawah - tb[1]) < 14 && tb[2] === 1280 && tb[3] >= 800, 'jendela berhenti tepat di atas taskbar, bawah jendela ' + bawah + ' atas taskbar ' + tb[1]);
  sh('wmctrl -r :ACTIVE: -b add,fullscreen'); await w(900); await p.screenshot({ path: out + '/4-penuh.png' });
  const top = () => p.evaluate(() => document.getElementById('taskbar').getBoundingClientRect().top);
  cek(J().w[0].full && await top() >= 800, 'layar penuh F11 menutupi semua, taskbar menyingkir');
  await tap(640, 795); await w(500); cek(await top() < 760, 'sentuh tepi bawah memanggil taskbar'); await tap(400, 300); await w(500); cek(await top() >= 800, 'ketuk aplikasi menyembunyikannya lagi');
  sh('wmctrl -r :ACTIVE: -b remove,fullscreen'); sh('wmctrl -r :ACTIVE: -b remove,maximized_vert,maximized_horz'); await w(800);
  cek(!(await p.evaluate(() => document.body.classList.contains('docked'))), 'jendela dikecilkan, taskbar melayang lagi');
  // jeda sentuh sampai gambar berubah
  const lat = []; for (let i = 0; i < 12; i++) { await w(250); const a = await shot(); const s0 = Date.now(); W = J().w[0]; const X = (W.x + 60) / S, Y = (W.y + 200) / S, d = i % 2 ? -1 : 1; await touch('touchStart', [[X, Y]]); await touch('touchMove', [[X, Y + d * 60]]); while (await shot() === a && Date.now() - s0 < 1000) await w(2); lat.push(Date.now() - s0); await w(100); await touch('touchEnd', []); }
  lat.sort((a, c) => a - c); cek(lat[6] < 150, 'jeda sentuh ke gambar, tengah ' + lat[6] + ' ms, terburuk ' + lat[11] + ' ms');
  // logo
  const ik = await p.evaluate(async () => { const r = []; for (const i of document.querySelectorAll('#tbApps img, #grid img, #alist img')) { await i.decode().catch(() => { }); if (!i.naturalWidth) r.push(i.src); } return { rusak: r, kotak: document.querySelectorAll('#tbApps .ic-apps, #grid .ic-apps, #alist .ic-apps').length, huruf: [...document.querySelectorAll('#grid .lt')].length, n: document.querySelectorAll('#grid .tile').length }; });
  cek(!ik.rusak.length && !ik.kotak && !ik.huruf, 'semua logo tampil ' + JSON.stringify(ik));
  await p.evaluate(() => document.getElementById('bStart').click()); await w(700); await p.screenshot({ path: out + '/5-start.png' });
  await p.evaluate(() => document.querySelector('#grid [data-cmd="@camera"]').click()); await w(2500);
  const fps = await p.evaluate(() => new Promise((r) => { const v = document.getElementById('camV'); const a = v.getVideoPlaybackQuality().totalVideoFrames; setTimeout(() => r([(v.getVideoPlaybackQuality().totalVideoFrames - a) / 2, v.videoWidth, v.videoHeight]), 2000); }));
  await p.screenshot({ path: out + '/6-kamera.png' });
  cek(fps[0] >= 15, 'Kamera tampil langsung ' + fps[0] + ' gambar per detik ' + fps[1] + 'x' + fps[2]);
  await p.evaluate(() => document.getElementById('camShot').click()); await w(400); cek(await p.evaluate(() => window.__foto > 5000), 'foto terkirim ke Android');
  await p.evaluate(() => document.getElementById('camSw').click()); await w(1000); await p.evaluate(() => window.onAndroidBack()); await w(300);
  cek(await p.evaluate(() => document.getElementById('cam').classList.contains('hidden') && !document.getElementById('camV').srcObject), 'tombol kembali menutup dan mematikan kamera');
  await p.evaluate(() => { [...document.querySelectorAll('#tbApps .tb')][0].click(); }).catch(() => { }); await w(150);
  cek(await p.evaluate(() => !!document.querySelector('#tbApps .loading')), 'ikon berdenyut saat aplikasi sedang dibuka');
  cek(!errs.length, 'tanpa kesalahan ' + errs.slice(0, 4).join(' | '));
  clearInterval(iv); await b.close(); srv.close(); console.log('gagal=' + gagal); process.exit(gagal ? 1 : 0);
})().catch((e) => { console.log('GAGAL ' + e.stack); process.exit(1); });
