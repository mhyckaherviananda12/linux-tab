#!/usr/bin/env python3
# Kamera tiruan untuk uji CI, berperan seperti sisi Android: aliran MJPEG di 127.0.0.1:8090/video.
import io, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs
from PIL import Image, ImageDraw

port = int(sys.argv[1]) if len(sys.argv) > 1 else 8090
log = open(sys.argv[2], 'a', buffering=1) if len(sys.argv) > 2 else sys.stderr

def frame(w, h, n, cam):
    im = Image.new('RGB', (w, h), {'front': (30, 90, 200), 'external': (40, 170, 80)}.get(cam, (200, 90, 30)))
    d = ImageDraw.Draw(im)
    x = (n * 12) % w
    d.ellipse((x, h // 3, x + h // 3, h // 3 * 2), fill=(255, 220, 60))
    d.rectangle((20, 20, 300, 70), fill=(0, 0, 0))
    d.text((30, 35), 'Kamera %s tiruan %d' % (cam, n), fill=(255, 255, 255))
    b = io.BytesIO(); im.save(b, 'JPEG', quality=80); return b.getvalue()

class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_GET(self):
        u = urlparse(self.path); q = parse_qs(u.query)
        cam = q.get('cam', ['front'])[0]; w = int(q.get('w', ['640'])[0]); h = int(q.get('h', ['480'])[0])
        log.write('GET %s\n' % self.path)
        if u.path == '/info':
            b = b'{"cameras":[{"id":"0","facing":"back"},{"id":"1","facing":"front"},{"id":"9","facing":"external"}],"status":{}}'
            self.send_response(200); self.send_header('Content-Type', 'application/json'); self.send_header('Content-Length', str(len(b))); self.end_headers(); self.wfile.write(b); return
        if u.path == '/snapshot':
            f = frame(w, h, 0, cam)
            self.send_response(200); self.send_header('Content-Type', 'image/jpeg'); self.send_header('Content-Length', str(len(f))); self.end_headers(); self.wfile.write(f); return
        self.send_response(200)
        self.send_header('Content-Type', 'multipart/x-mixed-replace; boundary=mhyos'); self.end_headers()
        n = 0
        try:
            while True:
                f = frame(w, h, n, cam); n += 1
                self.wfile.write(b'--mhyos\r\nContent-Type: image/jpeg\r\nContent-Length: %d\r\n\r\n' % len(f) + f + b'\r\n')
                self.wfile.flush(); time.sleep(1 / 15)
        except Exception:
            pass

ThreadingHTTPServer(('127.0.0.1', port), H).serve_forever()
