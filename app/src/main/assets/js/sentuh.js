// Layar sentuh untuk desktop Linux. Menggantikan pengolah sentuhan bawaan noVNC yang baru bereaksi setelah jari bergeser 50 piksel.
// Ketuk untuk klik, geser satu jari untuk menggulir dengan sisa laju, geser di bilah judul atau tepi untuk memindah dan mengubah ukuran jendela,
// tahan untuk klik kanan, tahan lalu geser untuk menyeleksi, dua jari menggulir, cubit untuk zoom.
(function () {
  const SLOP = 8, HOLD = 430, STEP = 48, LEFT = 1, RIGHT = 4;
  function attach(el, opt) {
    let mode = null, sx = 0, sy = 0, lx = 0, ly = 0, ax = 0, ay = 0, vx = 0, vy = 0, lt = 0, hold = 0, fling = 0, lastTap = null, pd = 0, axis = null;
    const rfb = () => opt.rfb();
    const pos = (x, y) => {
      const c = el.querySelector('canvas'); const r = c.getBoundingClientRect();
      return [Math.max(0, Math.min(r.width - 1, x - r.left)), Math.max(0, Math.min(r.height - 1, y - r.top))];
    };
    const btn = (x, y, down, m) => { const r = rfb(); if (r) { const p = pos(x, y); r._handleMouseButton(p[0], p[1], down, m); } };
    const move = (x, y) => { const r = rfb(); if (r) { const p = pos(x, y); r._handleMouseMove(p[0], p[1]); } };
    const wheel = (dx, dy, x, y) => {
      if (axis === 'x') dy = 0; else if (axis === 'y') dx = 0;
      ax += dx; ay += dy;
      while (Math.abs(ay) >= STEP) { const m = ay > 0 ? 1 << 3 : 1 << 4; btn(x, y, true, m); btn(x, y, false, m); ay -= Math.sign(ay) * STEP; }
      while (Math.abs(ax) >= STEP) { const m = ax > 0 ? 1 << 5 : 1 << 6; btn(x, y, true, m); btn(x, y, false, m); ax -= Math.sign(ax) * STEP; }
    };
    const stopFling = () => { if (fling) cancelAnimationFrame(fling); const f = fling; fling = 0; return !!f; };
    const doFling = () => {
      let t0 = performance.now();
      const f = (t) => {
        const dt = Math.min(40, Math.max(1, t - t0)); t0 = t;
        const k = Math.exp(-dt / 320); wheel(vx * dt, vy * dt, sx, sy); vx *= k; vy *= k;
        fling = Math.hypot(vx, vy) > .06 ? requestAnimationFrame(f) : 0;
      };
      fling = requestAnimationFrame(f);
    };
    const mid = (t) => [(t[0].clientX + t[1].clientX) / 2, (t[0].clientY + t[1].clientY) / 2];
    const dist = (t) => Math.hypot(t[0].clientX - t[1].clientX, t[0].clientY - t[1].clientY);
    const endDrag = () => { if (mode === 'drag') btn(lx, ly, false, LEFT); };

    function start(e) {
      eat(e);
      if (window.Layar && Layar.adaPena()) { endDrag(); clearTimeout(hold); mode = null; return; }
      if (!rfb() || !el.querySelector('canvas')) return;
      const t = e.touches;
      if (opt.onStart) opt.onStart();
      clearTimeout(hold);
      if (t.length === 1) {
        const moving = stopFling();
        sx = lx = t[0].clientX; sy = ly = t[0].clientY; lt = e.timeStamp; vx = vy = ax = ay = 0; axis = null;
        mode = moving ? 'stop' : 'wait';
        if (lastTap && e.timeStamp - lastTap.t < 420 && Math.hypot(sx - lastTap.x, sy - lastTap.y) < 36) { sx = lastTap.x; sy = lastTap.y; } // ketuk dua kali di titik yang sama
        move(sx, sy);
        hold = setTimeout(() => { if (mode === 'wait') { mode = 'held'; if (opt.buzz) opt.buzz(); } }, HOLD);
      } else if (t.length === 2) {
        endDrag();
        const m = mid(t); lx = sx = m[0]; ly = sy = m[1]; lt = e.timeStamp; pd = dist(t); vx = vy = ax = ay = 0; axis = null; mode = 'two'; stopFling();
      } else { endDrag(); mode = null; }
    }
    function moveEv(e) {
      eat(e);
      if (window.Layar && Layar.pena) { if (mode) { endDrag(); clearTimeout(hold); mode = null; } return; }
      const t = e.touches;
      if ((mode === 'two' || mode === 'scroll2' || mode === 'pinch') && t.length >= 2) {
        const m = mid(t), d = dist(t);
        if (mode === 'two') {
          if (Math.abs(d - pd) > 36) { mode = 'pinch'; pd = d; } else if (Math.hypot(m[0] - sx, m[1] - sy) > SLOP) { mode = 'scroll2'; lx = m[0]; ly = m[1]; }
          return;
        }
        if (mode === 'pinch') {
          const r = rfb();
          while (r && Math.abs(d - pd) > 40) {
            const b = d > pd ? 1 << 3 : 1 << 4;
            r.sendKey(0xFFE3, 'ControlLeft', true); btn(sx, sy, true, b); btn(sx, sy, false, b); r.sendKey(0xFFE3, 'ControlLeft', false);
            pd += Math.sign(d - pd) * 40;
          }
          return;
        }
        return scroll(m[0], m[1], e.timeStamp);
      }
      if (t.length !== 1 || !mode) return;
      const x = t[0].clientX, y = t[0].clientY, far = Math.hypot(x - sx, y - sy) > SLOP;
      if ((mode === 'wait' || mode === 'stop') && far) {
        clearTimeout(hold);
        if (opt.scrollAt(sx, sy)) {
          mode = 'scroll';
          const dx = Math.abs(x - sx), dy = Math.abs(y - sy); axis = dy > dx * 1.3 ? 'y' : dx > dy * 1.3 ? 'x' : null;
          lx = sx; ly = sy;
        } else { mode = 'drag'; btn(sx, sy, true, LEFT); }
      } else if (mode === 'held' && far) { mode = 'drag'; btn(sx, sy, true, LEFT); }
      if (mode === 'scroll') return scroll(x, y, e.timeStamp);
      if (mode === 'drag') { lx = x; ly = y; move(x, y); }
    }
    function scroll(x, y, ts) {
      const dt = Math.max(1, ts - lt), k = Math.min(1, dt / 40);
      vx += ((x - lx) / dt - vx) * k; vy += ((y - ly) / dt - vy) * k;
      wheel(x - lx, y - ly, sx, sy); lx = x; ly = y; lt = ts;
    }
    function end(e) {
      eat(e);
      clearTimeout(hold);
      if (e.type === 'touchcancel') { endDrag(); mode = null; return; }
      if (mode === 'wait') { btn(sx, sy, true, LEFT); btn(sx, sy, false, LEFT); lastTap = { x: sx, y: sy, t: e.timeStamp }; }
      else if (mode === 'held') { btn(sx, sy, true, RIGHT); btn(sx, sy, false, RIGHT); }
      else if (mode === 'two') { btn(sx, sy, true, RIGHT); btn(sx, sy, false, RIGHT); }
      else if (mode === 'drag') { endDrag(); }
      else if ((mode === 'scroll' || mode === 'scroll2') && e.timeStamp - lt < 80 && Math.hypot(vx, vy) > .25) {
        if (axis === 'x') vy = 0; else if (axis === 'y') vx = 0;
        doFling();
      }
      mode = null;
    }
    function eat(e) { e.stopPropagation(); if (e.cancelable) e.preventDefault(); }
    const o = { capture: true, passive: false };
    el.addEventListener('touchstart', start, o); el.addEventListener('touchmove', moveEv, o);
    el.addEventListener('touchend', end, o); el.addEventListener('touchcancel', end, o);
  }
  window.Sentuh = { attach };
})();
