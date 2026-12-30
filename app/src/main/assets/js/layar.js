// Layar Linux yang digambar langsung oleh Android di belakang halaman ini. Bentuk fungsinya sama dengan noVNC,
// jadi bagian lain tidak perlu tahu mana yang sedang dipakai. Halaman ini hanya mengurus sentuhan, mouse, dan papan ketik.
(function () {
  let now = null;
  const WSTEP = 50, KS = { ShiftLeft: 0xFFE1, ControlLeft: 0xFFE3 };
  class Layar extends EventTarget {
    constructor(el, L, Keyboard) {
      super();
      now = this;
      this.el = el; this.L = L; this.mask = 0; this.w = 0; this.h = 0; this.ax = 0; this.ay = 0; this.ok = false;
      const c = this.canvas = document.createElement('canvas'); // hanya penanda letak, tidak pernah digambari
      c.tabIndex = -1; c.style.cssText = 'position:absolute;outline:none;background:transparent';
      this.fit = this.fit.bind(this);
      this.on = [];
      const on = (t, n, f, o) => { t.addEventListener(n, f, o); this.on.push(() => t.removeEventListener(n, f, o)); };
      on(window, 'resize', this.fit);
      const p = (e) => { const r = c.getBoundingClientRect(); return [e.clientX - r.left, e.clientY - r.top]; };
      const bit = (b) => [1, 2, 4, 128][b] || 0;
      // S Pen. Memakai titik di antara bingkai (coalesced) supaya garis tetap halus saat digerakkan cepat.
      const pen = (e, turun) => {
        if (!this.ok) return;
        const r = c.getBoundingClientRect(), l = turun && e.getCoalescedEvents ? e.getCoalescedEvents() : [];
        const s = (l.length ? l : [e]).map((q) => [((q.clientX - r.left) / this.s).toFixed(2), ((q.clientY - r.top) / this.s).toFixed(2), (q.pressure || 0).toFixed(4), q.tiltX || 0, q.tiltY || 0, turun ? 1 : 0, this.samping ? 1 : 0].join(','));
        this.L.pena(s.join(';'));
      };
      const isPen = (e) => e.pointerType === 'pen' && !!L.pena;
      // Titik kecil yang mengikuti S Pen saat melayang di atas layar
      const dot = this.dot = document.createElement('div'); dot.className = 'ujung'; document.body.appendChild(dot);
      const hover = (e, ada) => { dot.classList.toggle('ada', ada); if (ada) dot.style.transform = 'translate(' + e.clientX + 'px,' + e.clientY + 'px)'; };
      on(el, 'pointerleave', (e) => { if (isPen(e)) hover(e, false); });
      on(el, 'pointerdown', (e) => {
        if (!isPen(e)) return;
        e.preventDefault(); this.focus(); this.samping = !!(e.buttons & 2) || e.button === 2; Layar.pena = 1; Layar.penaT = performance.now();
        try { el.setPointerCapture(e.pointerId); } catch (x) { }
        hover(e, false);
        if (this.onPena) this.onPena();
        pen(e, true);
      });
      on(el, 'pointermove', (e) => { if (isPen(e)) { Layar.penaT = performance.now(); hover(e, !Layar.pena); pen(e, !!Layar.pena); } });
      ['pointerup', 'pointercancel'].forEach((n) => on(el, n, (e) => { if (isPen(e) && Layar.pena) { Layar.pena = 0; Layar.penaT = performance.now(); pen(e, false); } }));
      on(el, 'mousedown', (e) => { e.preventDefault(); if (Layar.adaPena()) return; this.focus(); this._handleMouseButton(...p(e), true, bit(e.button)); });
      on(window, 'mouseup', (e) => { if (this.mask) this._handleMouseButton(...p(e), false, bit(e.button)); });
      on(window, 'mousemove', (e) => { if (!Layar.adaPena() && (this.mask || el.contains(e.target))) this._handleMouseMove(...p(e)); });
      on(el, 'contextmenu', (e) => e.preventDefault());
      on(el, 'wheel', (e) => {
        e.preventDefault();
        const k = e.deltaMode ? 19 : 1, q = p(e);
        this.ax += e.deltaX * k; this.ay += e.deltaY * k;
        while (Math.abs(this.ay) >= WSTEP) { this.click(q, this.ay < 0 ? 8 : 16); this.ay -= Math.sign(this.ay) * WSTEP; }
        while (Math.abs(this.ax) >= WSTEP) { this.click(q, this.ax < 0 ? 32 : 64); this.ax -= Math.sign(this.ax) * WSTEP; }
      }, { passive: false });
      if (Keyboard) { this.kb = new Keyboard(c); this.kb.onkeyevent = (s, code, down) => this.sendKey(s, code, down); this.kb.grab(); }
      L.layarMulai();
    }
    click(q, m) { this._handleMouseButton(q[0], q[1], true, m); this._handleMouseButton(q[0], q[1], false, m); }
    fit() {
      if (!this.w) return;
      const s = Math.min(innerWidth / this.w, innerHeight / this.h), W = this.w * s, H = this.h * s;
      this.s = s;
      Object.assign(this.canvas.style, { width: W + 'px', height: H + 'px', left: (innerWidth - W) / 2 + 'px', top: (innerHeight - H) / 2 + 'px' });
    }
    kirim(x, y) { if (this.ok) this.L.titik(Math.round(x / this.s), Math.round(y / this.s), this.mask); }
    _handleMouseMove(x, y) { this.kirim(x, y); }
    _handleMouseButton(x, y, down, m) { if (down) this.mask |= m; else this.mask &= ~m; this.kirim(x, y); }
    sendKey(sym, code, down) {
      if (down === undefined) { this.sendKey(sym, code, true); this.sendKey(sym, code, false); return; }
      if (this.ok && sym) this.L.tombol(sym, !!down);
    }
    focus() { this.canvas.focus({ preventScroll: true }); }
    disconnect() { this.L.layarTutup(); this.tutup(''); }
    tutup(why) {
      if (now !== this) return;
      now = null; this.ok = false;
      this.on.forEach((f) => f()); if (this.kb) this.kb.ungrab();
      this.canvas.remove(); this.dot.remove(); document.documentElement.classList.remove('langsung');
      this.dispatchEvent(new CustomEvent('disconnect', { detail: { why, seen: !!this.w } }));
    }
  }
  // Kabar dari Android
  window.onLayar = (jenis, a, b, c) => {
    if (!now) return;
    if (jenis === 'sambung') {
      const baru = !now.w;
      now.w = now.canvas.width = a; now.h = now.canvas.height = b; now.ok = true; now.fit();
      if (baru) {
        now.el.appendChild(now.canvas); document.documentElement.classList.add('langsung');
        now.dispatchEvent(new CustomEvent('connect'));
      }
    } else if (jenis === 'kursor') now.canvas.style.cursor = a ? 'url(' + a + ') ' + b + ' ' + c + ', default' : 'none';
    else if (jenis === 'putus') now.tutup(a);
  };
  // Selama pena menulis atau baru saja diangkat, telapak tangan yang menempel di layar diabaikan
  Layar.pena = 0; Layar.penaT = -1e9;
  Layar.adaPena = () => !!Layar.pena || performance.now() - Layar.penaT < 350;
  window.Layar = Layar;
})();
