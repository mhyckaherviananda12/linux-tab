// Catatan kesalahan JavaScript untuk diagnosis (dibaca uji emulator).
(function () {
  var errs = window.__errs = [];
  function add(s) { if (errs.length < 30) errs.push(String(s).slice(0, 400)); }
  window.addEventListener('error', function (e) {
    add((e.message || 'error') + ' @' + (e.filename || '').replace(/^.*\//, '') + ':' + e.lineno + ':' + e.colno);
  });
  window.addEventListener('unhandledrejection', function (e) {
    var r = e.reason;
    add('promise: ' + (r && (r.stack || r.message) || r));
  });
  ['warn', 'error'].forEach(function (k) {
    var orig = console[k];
    console[k] = function () {
      try { add(k + ': ' + Array.prototype.map.call(arguments, function (a) { return a && a.stack ? a.stack : (typeof a === 'object' ? JSON.stringify(a) : a); }).join(' ')); } catch (x) { /* abaikan */ }
      return orig.apply(console, arguments);
    };
  });
})();
