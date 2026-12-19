// Menjalankan ekspresi JavaScript di WebView aplikasi lewat DevTools.
const WebSocket = require('ws');
const http = require('http');
const expr = process.argv[2];
function getJSON(url) {
  return new Promise((res, rej) => http.get(url, r => { let d = ''; r.on('data', c => d += c); r.on('end', () => { try { res(JSON.parse(d)); } catch (e) { rej(e); } }); }).on('error', rej));
}
(async () => {
  const list = await getJSON('http://127.0.0.1:9222/json');
  const t = list.find(x => x.type === 'page' && /appassets/.test(x.url)) || list[0];
  if (!t) { console.log('CDPFAIL tidak ada halaman'); process.exit(4); }
  const ws = new WebSocket('ws://127.0.0.1:9222/devtools/page/' + t.id);
  await new Promise((r, j) => { ws.on('open', r); ws.on('error', j); });
  ws.send(JSON.stringify({ id: 1, method: 'Runtime.evaluate', params: { expression: expr, awaitPromise: true, returnByValue: true } }));
  ws.on('message', m => {
    const d = JSON.parse(m);
    if (d.id !== 1) return;
    const r = d.result || {};
    if (r.exceptionDetails) { console.log('ERROR ' + JSON.stringify(r.exceptionDetails).slice(0, 600)); process.exit(2); }
    const v = r.result ? r.result.value : undefined;
    console.log(typeof v === 'string' ? v : JSON.stringify(v));
    process.exit(0);
  });
  setTimeout(() => { console.log('TIMEOUT'); process.exit(3); }, 60000);
})().catch(e => { console.log('CDPFAIL ' + e.message); process.exit(4); });
