#!/usr/bin/env python3
# Server web kecil untuk uji webcam di Chromium. Menyajikan halaman getUserMedia dan mencatat hasilnya.
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import unquote

log = sys.argv[1]
PAGE = b'''<!doctype html><html><body><video id=v autoplay muted playsinline></video><canvas id=c width=160 height=120></canvas><script>
function lapor(t){fetch('/hasil?'+encodeURIComponent(t));}
(async()=>{try{
lapor('mulai');
const s=await navigator.mediaDevices.getUserMedia({video:{width:640,height:480}});
lapor('getUserMedia berhasil '+s.getVideoTracks()[0].label);
const v=document.getElementById('v');v.srcObject=s;
await new Promise(r=>{v.onplaying=r;setTimeout(r,15000);});
await new Promise(r=>setTimeout(r,1500));
const c=document.getElementById('c').getContext('2d');c.drawImage(v,0,0,160,120);const d=c.getImageData(80,10,1,1).data;
const devs=(await navigator.mediaDevices.enumerateDevices()).filter(x=>x.kind=='videoinput').map(x=>x.label);
lapor('OK '+v.videoWidth+'x'+v.videoHeight+' warna='+d[0]+','+d[1]+','+d[2]+' kamera='+devs.join('|'));
}catch(e){lapor('ERR '+e.name+' '+e.message);}})();
</script></body></html>'''

class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_GET(self):
        if self.path.startswith('/hasil?'):
            open(log, 'a').write(unquote(self.path[7:]) + '\n')
            b = b'ok'
        else:
            open(log, 'a').write('halaman dimuat ' + self.path + '\n')
            b = PAGE
        self.send_response(200); self.send_header('Content-Type', 'text/html'); self.send_header('Content-Length', str(len(b))); self.end_headers(); self.wfile.write(b)

ThreadingHTTPServer(('127.0.0.1', 8097), H).serve_forever()
