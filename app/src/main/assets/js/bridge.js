// Pembungkus jembatan Android. Di peramban biasa (uji lokal) memakai cadangan web,
// jadi halaman yang sama bisa diuji di Chrome tanpa emulator.
(function (global) {
  var A = global.Android;
  var waitOpen = null, waitSave = null;

  function b64ToBytes(b64) {
    var bin = atob(b64), out = new Uint8Array(bin.length);
    for (var i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
    return out;
  }
  function bytesToB64(bytes) {
    var s = '', CH = 0x8000;
    for (var i = 0; i < bytes.length; i += CH) s += String.fromCharCode.apply(null, bytes.subarray(i, i + CH));
    return btoa(s);
  }
  function toBytes(data) {
    if (data instanceof Uint8Array) return data;
    if (data instanceof ArrayBuffer) return new Uint8Array(data);
    return new TextEncoder().encode(String(data));
  }

  global.onAndroidOpen = function (ok) {
    var w = waitOpen; waitOpen = null;
    if (!w) return;
    if (!ok) return w(null);
    var j = JSON.parse(A.takeOpened() || 'null');
    w(j ? { name: j.name, mime: j.mime, bytes: b64ToBytes(j.b64) } : null);
  };
  global.onAndroidSave = function (ok, name) {
    var w = waitSave; waitSave = null;
    if (w) w(ok ? (name || true) : null);
  };

  var Native = {
    isAndroid: !!A,
    b64ToBytes: b64ToBytes,
    bytesToB64: bytesToB64,

    /** Pilih berkas. Hasil {name, mime, bytes} atau null bila batal. */
    openFile: function (mimeCsv) {
      return new Promise(function (res) {
        if (A) { waitOpen = res; A.openFile(mimeCsv || '*/*'); return; }
        var inp = document.createElement('input');
        inp.type = 'file';
        if (mimeCsv && mimeCsv !== '*/*') inp.accept = mimeCsv;
        inp.onchange = function () {
          var f = inp.files[0];
          if (!f) return res(null);
          f.arrayBuffer().then(function (b) { res({ name: f.name, mime: f.type, bytes: new Uint8Array(b) }); });
        };
        inp.click();
      });
    },

    /** Simpan berkas lewat dialog Android. data boleh teks, ArrayBuffer atau Uint8Array. Hasil nama berkas atau null. */
    saveFile: function (name, mime, data) {
      var bytes = toBytes(data);
      return new Promise(function (res) {
        if (A) { waitSave = res; A.saveFile(name, mime || 'application/octet-stream', bytesToB64(bytes)); return; }
        var a = document.createElement('a');
        a.href = URL.createObjectURL(new Blob([bytes], { type: mime }));
        a.download = name;
        a.click();
        setTimeout(function () { URL.revokeObjectURL(a.href); }, 2000);
        res(name);
      });
    },

    /** Berkas yang dikirim aplikasi lain saat membuka aplikasi ini (VIEW atau SEND). */
    takeIncoming: function () {
      if (!A) return null;
      var j = JSON.parse(A.takeIncoming() || 'null');
      return j ? { name: j.name, mime: j.mime, bytes: b64ToBytes(j.b64) } : null;
    },

    toast: function (msg) { if (A) A.toast(String(msg)); else Native._webToast(msg); },
    share: function (subject, text) {
      if (A) return A.shareText(subject || '', text || '');
      if (navigator.share) navigator.share({ title: subject, text: text }).catch(function () {});
    },
    copy: function (text) { if (A) A.copyText(String(text)); else if (navigator.clipboard) navigator.clipboard.writeText(String(text)); },
    openUrl: function (url) { if (A) A.openUrl(url); else global.open(url, '_blank'); },
    vibrate: function (ms) { if (A) A.vibrate(ms || 20); else if (navigator.vibrate) navigator.vibrate(ms || 20); },
    keepScreenOn: function (on) { if (A) A.keepScreenOn(!!on); },
    print: function (job) { if (A) A.print(job || document.title); else global.print(); },
    version: function () { return A ? A.version() : 'web'; },

    _webToast: function (msg) {
      var t = document.createElement('div');
      t.textContent = msg;
      t.style.cssText = 'position:fixed;left:50%;bottom:32px;transform:translateX(-50%);background:#323232;color:#fff;padding:10px 18px;border-radius:20px;font:14px system-ui;z-index:99999';
      document.body.appendChild(t);
      setTimeout(function () { t.remove(); }, 2000);
    }
  };

  global.Native = Native;
})(window);
