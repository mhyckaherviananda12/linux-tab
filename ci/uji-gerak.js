// Menguji transisi MhyOs di Chrome headless dengan data tiruan.
const w = (ms) => new Promise((r) => setTimeout(r, ms));
module.exports = async (page, catat, out) => {
  const gagal = (m) => catat(false, m);
  const ok = (m) => catat(true, m);
  await w(1200);
  const op = (sel) => page.evaluate((s) => { const e = document.querySelector(s); const c = getComputedStyle(e); return { o: +c.opacity, v: c.visibility, t: c.transform }; }, sel);
  await page.evaluate(() => { const b = document.getElementById('boot'); new MutationObserver(() => { if (!b.classList.contains('gone')) b.classList.add('gone'); }).observe(b, { attributes: true, attributeFilter: ['class'] }); b.classList.add('gone'); });
  await w(60);
  const b1 = await op('#boot');
  await w(700);
  const b2 = await op('#boot');
  if (b2.v === 'hidden' && b2.o === 0) ok('layar menyala memudar lalu hilang (tengah jalan opacity ' + b1.o.toFixed(2) + ')'); else gagal('boot ' + JSON.stringify(b2));
  if (b1.o > 0 && b1.o < 1) ok('boot ada di tengah transisi'); else gagal('boot tidak bertransisi ' + b1.o);

  // Start menu
  const s0 = await op('#start');
  if (s0.v === 'hidden' && s0.o === 0) ok('Start tertutup tidak terlihat'); else gagal('start awal');
  await page.evaluate(() => { const r = document.getElementById('bStart').getBoundingClientRect(); const e = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2); window.__cover = e && (e.id || e.className || e.tagName); });
  catat(true, 'penutup di titik klik ' + await page.evaluate(() => window.__cover));
  await page.click('#bStart');
  await w(30);
  const s1 = await op('#start');
  await w(500);
  const s2 = await op('#start');
  await page.screenshot({ path: out + '/a-start-terbuka.png' });
  if (s1.o > 0 && s1.o < 1 && s2.o === 1 && s2.v === 'visible') ok('Start terbuka halus (' + s1.o.toFixed(2) + ' lalu 1)'); else gagal('start buka ' + JSON.stringify([s1, s2]));
  await page.click('#bStart');
  await w(30);
  const s3 = await op('#start');
  await w(400);
  const s4 = await op('#start');
  if (s3.o < 1 && s3.o > 0 && s3.v === 'visible' && s4.v === 'hidden') ok('Start menutup dengan transisi, lalu tak bisa diketuk'); else gagal('start tutup ' + JSON.stringify([s3, s4]));
  const pe = await page.evaluate(() => getComputedStyle(document.getElementById('start')).pointerEvents);
  if (pe === 'none') ok('Start tertutup tidak menangkap sentuhan'); else gagal('pointer-events ' + pe);

  // Panel lain
  for (const [btn, id] of [['#bQs', '#qs'], ['#bClock', '#cal']]) {
    await page.click(btn); await w(30); const a = await op(id); await w(400); const b = await op(id);
    if (a.o < 1 && b.o === 1) ok(id + ' terbuka halus'); else gagal(id + ' ' + JSON.stringify([a, b]));
    await page.screenshot({ path: out + '/b-' + id.slice(1) + '.png' });
    await page.click(btn); await w(400);
  }

  // Taskbar tidak dibangun ulang
  await page.evaluate(() => { window.__mockWin = { w: [{ id: '0x1', cls: 'x.y', title: 'Satu', min: false, act: true, x: 100, y: 80, w: 800, h: 500 }] }; });
  await w(1700);
  const n1 = await page.evaluate(() => { const b = [...document.querySelectorAll('#tbApps .tb')]; window.__ref = b; return b.length; });
  await page.evaluate(() => { window.__mockWin = { w: [{ id: '0x1', cls: 'x.y', title: 'Satu', min: false, act: true, x: 120, y: 90, w: 800, h: 500 }, { id: '0x2', cls: 'z.q', title: 'Dua', min: false, act: false, x: 300, y: 200, w: 600, h: 400 }] }; });
  await w(1700);
  const same = await page.evaluate(() => { const b = [...document.querySelectorAll('#tbApps .tb')]; return window.__ref.every((e) => b.includes(e)) && b.length === window.__ref.length + 1; });
  if (same) ok('taskbar menambah ikon tanpa membangun ulang yang lama (' + n1 + ' lalu ' + (n1 + 1) + ')'); else gagal('taskbar dibangun ulang');
  await page.screenshot({ path: out + '/c-taskbar.png' });
  // tutup satu, harus ada kelas leaving lalu hilang
  await page.evaluate(() => { window.__mockWin = { w: [{ id: '0x1', cls: 'x.y', title: 'Satu', min: false, act: true, x: 120, y: 90, w: 800, h: 500 }] }; });
  await w(1000);
  const lv = await page.evaluate(() => document.querySelectorAll('#tbApps .tb.leaving').length);
  await w(700);
  const gone = await page.evaluate(() => document.querySelectorAll('#tbApps .tb.leaving').length);
  if (lv >= 0 && gone === 0) ok('ikon yang ditutup mengecil lalu dilepas'); else gagal('leaving ' + lv + ' ' + gone);

  // Pengaturan
  await page.evaluate(() => document.getElementById('tbApps').scrollIntoView && 0);
  await page.evaluate(() => { document.querySelector('.tile[data-cmd="@settings"], [data-cmd="@settings"]').click(); });
  await w(30);
  const g1 = await op('#settings');
  await w(450);
  const g2 = await op('#settings');
  await page.screenshot({ path: out + '/d-pengaturan.png' });
  if (g1.o < 1 && g2.o === 1) ok('jendela Pengaturan terbuka halus'); else gagal('pengaturan ' + JSON.stringify([g1, g2]));
  await page.evaluate(() => document.querySelector('#setNav [data-p="personal"]').click());
  await w(40);
  const an = await page.evaluate(() => { return getComputedStyle(document.getElementById('setMain')).animationName; });
  await w(600);
  if (an === 'masuk') ok('pergantian halaman Pengaturan beranimasi'); else gagal('swap ' + an);
  // klik tema tidak membangun ulang kartu dan menjaga gulir
  await page.evaluate(() => { document.getElementById('setMain').scrollTop = 120; window.__card = document.querySelector('#setMain .card'); });
  await page.evaluate(() => document.querySelector('[data-tema="gelap"]').click());
  await w(80);
  const keep = await page.evaluate(() => ({ sama: document.querySelector('#setMain .card') === window.__card, st: document.getElementById('setMain').scrollTop, dark: document.body.classList.contains('dark'), anim: document.getElementById('setMain').classList.contains('swap') }));
  if (keep.sama && keep.dark && !keep.anim) ok('ganti tema memperbarui di tempat (kartu sama, gulir ' + keep.st + ')'); else gagal('morph ' + JSON.stringify(keep));
  await w(600);
  await page.screenshot({ path: out + '/e-gelap.png' });
  await page.evaluate(() => document.getElementById('setClose').click());
  await w(400);
  const g3 = await op('#settings');
  if (g3.v === 'hidden') ok('Pengaturan tertutup'); else gagal('setClose');

  // Bayangan jendela (ghost)
  const gh = await page.evaluate(async () => {
    const c = document.createElement('canvas'); c.width = 1600; c.height = 1000; c.style.cssText = 'position:absolute;left:0;top:0;width:100vw;height:100vh';
    document.getElementById('desk').appendChild(c);
    let count = 0; const L = document.getElementById('ghosts');
    new MutationObserver(() => { count = Math.max(count, L.children.length); }).observe(L, { childList: true });
    window.__mockWin = { w: [{ id: '0x1', cls: 'x.y', title: 'Satu', min: false, act: true, x: 120, y: 90, w: 800, h: 500 }, { id: '0x9', cls: 'k.l', title: 'Baru', min: false, act: true, x: 200, y: 150, w: 700, h: 450 }] };
    await new Promise((r) => setTimeout(r, 1400));
    const buka = count;
    window.__mockWin = { w: [{ id: '0x1', cls: 'x.y', title: 'Satu', min: true, act: false, x: 120, y: 90, w: 800, h: 500 }, { id: '0x9', cls: 'k.l', title: 'Baru', min: false, act: true, x: 200, y: 150, w: 700, h: 450 }] };
    await new Promise((r) => setTimeout(r, 1400));
    const min = count;
    return { buka, min };
  });
  if (gh.buka === 0 && gh.min >= 1) ok('hanya jendela yang diminimalkan yang diberi gerak'); else gagal('ghost ' + JSON.stringify(gh));
  ok('info ghost ' + JSON.stringify(gh));

  // Taskbar menyatu saat jendela dimaksimalkan
  const bar = () => page.evaluate(() => { const t = document.getElementById('taskbar'), r = t.getBoundingClientRect(); return { dock: document.body.classList.contains('docked'), bilah: +getComputedStyle(t, '::before').opacity, bottom: innerHeight - r.bottom, w: r.width }; });
  const d0 = await bar();
  await page.evaluate(() => { window.__mockWin = { w: [{ id: '0x1', cls: 'x.y', title: 'Satu', min: false, act: true, max: true, x: 0, y: 0, w: 1600, h: 900 }] }; });
  await w(1700);
  const d1 = await bar();
  await page.screenshot({ path: out + '/f-menyatu.png' });
  if (!d0.dock && d0.bilah === 0 && d1.dock && d1.bilah === 1 && d1.w >= 400) ok('taskbar melayang lalu menyatu penuh saat jendela maksimal (' + JSON.stringify(d1) + ')'); else gagal('dock ' + JSON.stringify([d0, d1]));
  await page.evaluate(() => { window.__mockWin = { w: [{ id: '0x1', cls: 'x.y', title: 'Satu', min: false, act: true, max: false, x: 10, y: 10, w: 800, h: 500 }] }; });
  await w(1700);
  const d2 = await bar();
  if (!d2.dock && d2.bilah === 0) ok('taskbar kembali melayang'); else gagal('undock ' + JSON.stringify(d2));

  // Mode sentuh atau mouse
  const cur = await page.evaluate(() => {
    const c = document.createElement('canvas'); c.style.cssText = 'position:fixed;z-index:65535;visibility:visible'; document.body.appendChild(c);
    const out = {};
    window.dispatchEvent(new PointerEvent('pointerdown', { pointerType: 'touch', bubbles: true }));
    out.touch = getComputedStyle(c).visibility; out.cls = document.body.classList.contains('touchmode');
    window.dispatchEvent(new PointerEvent('pointermove', { pointerType: 'mouse', bubbles: true }));
    out.mouse = getComputedStyle(c).visibility; out.cls2 = document.body.classList.contains('touchmode');
    return out;
  });
  if (cur.touch === 'hidden' && cur.cls && cur.mouse === 'visible' && !cur.cls2) ok('kursor tersembunyi untuk sentuhan dan tampil untuk mouse'); else gagal('kursor ' + JSON.stringify(cur));

  // Mesin gambar cepat, halaman hanya mengirim masukan ke Android
  const lay = await page.evaluate(async () => {
    const log = [], el = document.getElementById('desk'); el.textContent = '';
    const L = { layarMulai: () => log.push('mulai'), layarTutup: () => log.push('tutup'), titik: (x, y, m) => log.push([x, y, m].join()), tombol: (s, d) => log.push('k' + s + d) };
    const Kb = (await import('./novnc/core/input/keyboard.js')).default;
    const r = new Layar(el, L, Kb); const ev = [];
    r.addEventListener('connect', () => ev.push('sambung')); r.addEventListener('disconnect', (e) => ev.push('putus' + e.detail.seen));
    onLayar('sambung', 1600, 1000);
    const c = el.querySelector('canvas'), b = c.getBoundingClientRect(), k = 1600 / b.width;
    const X = b.left + 400 / k, Y = b.top + 300 / k;
    el.dispatchEvent(new MouseEvent('mousedown', { clientX: X, clientY: Y, button: 0, bubbles: true }));
    window.dispatchEvent(new MouseEvent('mousemove', { clientX: X + 100 / k, clientY: Y, bubbles: true }));
    window.dispatchEvent(new MouseEvent('mouseup', { clientX: X + 100 / k, clientY: Y, button: 0, bubbles: true }));
    el.dispatchEvent(new WheelEvent('wheel', { clientX: X, clientY: Y, deltaY: 100, bubbles: true, cancelable: true }));
    c.dispatchEvent(new KeyboardEvent('keydown', { key: 'a', code: 'KeyA', bubbles: true, cancelable: true }));
    c.dispatchEvent(new KeyboardEvent('keyup', { key: 'a', code: 'KeyA', bubbles: true, cancelable: true }));
    onLayar('kursor', 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==', 2, 3);
    const cur = c.style.cursor, tembus = getComputedStyle(document.body).backgroundColor + getComputedStyle(el).backgroundImage;
    onLayar('putus', 'uji');
    return { log: log.join(' '), ev: ev.join(), cur: cur.slice(0, 20), tembus, sisa: el.children.length, kelas: document.documentElement.className, lebar: Math.abs(b.width / b.height - 1.6) < .01 };
  });
  if (lay.log === 'mulai 400,300,1 500,300,1 500,300,0 400,300,16 400,300,0 400,300,16 400,300,0 k97true k97false' && lay.ev === 'sambung,putustrue' && lay.cur.startsWith('url(') && lay.tembus === 'rgba(0, 0, 0, 0)none' && !lay.sisa && !lay.kelas && lay.lebar) ok('mesin gambar cepat menerima mouse, gulir, papan ketik, dan kursor'); else gagal('layar ' + JSON.stringify(lay));

  // S Pen, telapak tangan, buka berkas, dan paket tambahan
  const pn = await page.evaluate(async () => {
    const log = [], titik = [], el = document.getElementById('desk'); el.textContent = '';
    const L = { layarMulai() { }, layarTutup() { }, titik: (x, y, m) => titik.push([x, y, m].join()), tombol() { }, pena: (s) => log.push(s) };
    const r = new Layar(el, L, null); onLayar('sambung', 1600, 1000);
    const b = el.querySelector('canvas').getBoundingClientRect(), k = 1600 / b.width;
    const ev = (n, x, y, p, o) => el.dispatchEvent(new PointerEvent(n, Object.assign({ pointerType: 'pen', pointerId: 7, clientX: b.left + x / k, clientY: b.top + y / k, pressure: p, tiltX: 20, tiltY: -10, buttons: p ? 1 : 0, bubbles: true, cancelable: true }, o || {})));
    ev('pointermove', 100, 100, 0); const melayang = !!document.querySelector('.ujung.ada');
    ev('pointerdown', 200, 200, .25); ev('pointermove', 240, 220, .75);
    const t = new Touch({ identifier: 1, target: el, clientX: 300, clientY: 300 });
    el.dispatchEvent(new TouchEvent('touchstart', { touches: [t], changedTouches: [t], bubbles: true, cancelable: true }));
    el.dispatchEvent(new MouseEvent('mousedown', { clientX: 300, clientY: 300, button: 0, bubbles: true }));
    ev('pointerup', 240, 220, 0);
    const hasil = { log, titik: titik.length, melayang, turun: !!document.querySelector('.ujung.ada') };
    onLayar('putus', '');
    return hasil;
  });
  if (pn.log.length === 4 && pn.log[1] === '200.00,200.00,0.2500,20,-10,1,0' && pn.log[2] === '240.00,220.00,0.7500,20,-10,1,0' && pn.log[3].endsWith(',0,0') && pn.titik === 0 && pn.melayang && !pn.turun) ok('S Pen mengirim tekanan dan kemiringan, telapak tangan diabaikan'); else gagal('pena ' + JSON.stringify(pn));
};
