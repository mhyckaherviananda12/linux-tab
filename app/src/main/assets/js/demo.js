// Pratinjau tampilan di Chrome biasa (tanpa Android). Tidak dipakai di aplikasi asli.
export function demo() {
  const d = document.getElementById('desk');
  d.style.background = 'radial-gradient(ellipse 55% 60% at 25% 85%, #2f7fe6 0%, rgba(47,127,230,0) 70%), radial-gradient(ellipse 50% 55% at 80% 20%, #a9d0ff 0%, rgba(169,208,255,0) 70%), radial-gradient(ellipse 45% 50% at 85% 90%, #4aa0f5 0%, rgba(74,160,245,0) 70%), #cfe0f7';
  const win = (x, y, w, h, title, body, dark) => `
  <div style="position:absolute;left:${x}px;top:${y}px;width:${w}px;height:${h}px;border-radius:8px;overflow:hidden;background:${dark ? '#0c0c0c' : '#fff'};box-shadow:0 12px 40px rgba(0,0,0,.35),0 0 0 1px rgba(0,0,0,.18);display:flex;flex-direction:column">
    <div style="height:34px;background:${dark ? '#202020' : '#f3f3f3'};color:${dark ? '#eee' : '#1a1a1a'};display:flex;align-items:center;justify-content:space-between;padding-left:12px;font-size:12px"><span>${title}</span>
      <span style="display:flex;height:100%"><b style="width:46px;display:flex;align-items:center;justify-content:center;font-weight:400">&#8211;</b><b style="width:46px;display:flex;align-items:center;justify-content:center;font-weight:400">&#9633;</b><b style="width:46px;display:flex;align-items:center;justify-content:center;font-weight:400">&#10005;</b></span></div>
    ${body}</div>`;
  const files = ['robot', 'kuliah', 'esp32', 'proyek'].map((n) => `<div style="width:84px;text-align:center;font-size:12px;color:#1a1a1a"><span class="ic ic-folder" style="width:48px;height:48px"></span><br>${n}</div>`).join('') +
    ['main.py', 'catatan.txt'].map((n) => `<div style="width:84px;text-align:center;font-size:12px;color:#1a1a1a"><span class="ic ic-note" style="width:48px;height:48px"></span><br>${n}</div>`).join('');
  const explorer = `<div style="height:40px;background:#f9f9f9;border-bottom:1px solid #e5e5e5;display:flex;align-items:center;padding:0 14px;gap:16px;font-size:12px;color:#333"><span>+ Baru</span><span>Potong</span><span>Salin</span><span>Tempel</span><span>Urutkan</span></div>
    <div style="display:flex;flex:1"><div style="width:170px;background:#f3f3f3;padding:12px 10px;font-size:12px;line-height:2.3;color:#1a1a1a"><div style="background:#e5e5e5;border-radius:4px;padding:0 10px">Beranda</div><div style="padding:0 10px">Dokumen</div><div style="padding:0 10px">Unduhan</div><div style="padding:0 10px">Proyek</div></div>
    <div style="flex:1;padding:16px;display:flex;flex-wrap:wrap;gap:10px;align-content:flex-start">${files}</div></div>`;
  const term = `<div style="padding:12px 14px;font:13px/1.7 'DejaVu Sans Mono',monospace;color:#ccc"><div><span style="color:#16c60c">mhycka@linuxtab</span>:<span style="color:#3b78ff">~</span>$ uname -m</div><div>aarch64</div><div><span style="color:#16c60c">mhycka@linuxtab</span>:<span style="color:#3b78ff">~</span>$ python3 robot.py</div><div style="color:#999">ESP32 terhubung, motor siap</div><div><span style="color:#16c60c">mhycka@linuxtab</span>:<span style="color:#3b78ff">~</span>$ <span style="background:#ccc"> </span></div></div>`;
  d.innerHTML = win(60, 40, 640, 380, 'Berkas', explorer) + win(380, 200, 560, 300, 'Terminal', term, true);
}
