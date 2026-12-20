#!/usr/bin/env python3
# Penerima cetak tiruan untuk uji CI, berperan seperti sisi Android jembatan cetak (127.0.0.1:8091/print).
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

out = sys.argv[1]
n = [0]

class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_POST(self):
        d = self.rfile.read(int(self.headers.get('Content-Length', 0)))
        n[0] += 1
        open('%s/cetak-%d.pdf' % (out, n[0]), 'wb').write(d)
        with open(out + '/cetak.log', 'a') as f:
            f.write('%s %d %s\n' % (self.path, len(d), d[:8]))
        self.send_response(200); self.send_header('Content-Length', '2'); self.end_headers(); self.wfile.write(b'ok')

ThreadingHTTPServer(('127.0.0.1', 8091), H).serve_forever()
