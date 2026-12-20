#!/usr/bin/env python3
# Papan USB tiruan untuk uji CI, berperan seperti sisi Android aplikasi MhyOs.
# Mode "gema" menggemakan data. Mode "stk" meniru bootloader Arduino Uno (STK500 seperti optiboot),
# jadi avrdude bisa mengunggah dan memverifikasi program sungguhan lewat jembatan.
import json, socket, struct, sys

log = open(sys.argv[1], 'a', buffering=1)
port = int(sys.argv[2]) if len(sys.argv) > 2 else 7010
mode = sys.argv[3] if len(sys.argv) > 3 else 'gema'
flash = bytearray(b'\xff' * 32768)
addr = 0
written = 0

def stk(buf):
    """Mengurai perintah STK500 lengkap dari buf, mengembalikan (balasan, sisa)."""
    global addr, written
    out = b''
    while buf:
        c = buf[0]
        if c == 0x64:  # PROG_PAGE
            if len(buf) < 4: break
            n = (buf[1] << 8) | buf[2]
            if len(buf) < 5 + n: break
            data = buf[4:4 + n]
            if buf[3] == ord('F'):
                flash[addr * 2:addr * 2 + n] = data
                written += n
            out += b'\x14\x10'; buf = buf[5 + n:]; continue
        need = {0x30: 2, 0x31: 2, 0x41: 3, 0x42: 22, 0x50: 2, 0x51: 2, 0x75: 2, 0x55: 4, 0x56: 6, 0x74: 5}.get(c)
        if c == 0x45:
            if len(buf) < 2: break
            need = 2 + buf[1]
        if need is None:
            buf = buf[1:]; continue
        if len(buf) < need: break
        cmd, buf = buf[:need], buf[need:]
        if c == 0x41:
            out += b'\x14' + bytes([{0x80: 2, 0x81: 4, 0x82: 4}.get(cmd[1], 3)]) + b'\x10'
        elif c == 0x75:
            out += b'\x14\x1e\x95\x0f\x10'
        elif c == 0x55:
            addr = cmd[1] | (cmd[2] << 8); out += b'\x14\x10'
        elif c == 0x56:
            out += b'\x14\x00\x10'
        elif c == 0x74:
            n = (cmd[1] << 8) | cmd[2]
            out += b'\x14' + bytes(flash[addr * 2:addr * 2 + n]) + b'\x10'
        else:
            out += b'\x14\x10'
    return out, buf

srv = socket.socket(); srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
srv.bind(('127.0.0.1', port)); srv.listen(1)
while True:
    c, _ = srv.accept()
    log.write('client\n')
    c.sendall(b'A' + struct.pack('>i', 2) + b'{}')
    buf = b''; sbuf = b''
    while True:
        try:
            d = c.recv(65536)
        except OSError:
            break
        if not d: break
        buf += d
        while len(buf) >= 5:
            t = chr(buf[0]); n = struct.unpack('>i', buf[1:5])[0]
            if len(buf) < 5 + n: break
            p, buf = buf[5:5 + n], buf[5 + n:]
            log.write('%s %s\n' % (t, p[:48].hex() if t == 'W' else p.decode(errors='replace')))
            if t == 'O':
                sbuf = b''
            if t == 'W':
                if mode == 'stk':
                    sbuf += p
                    r, sbuf = stk(sbuf)
                else:
                    r = p
                if r:
                    c.sendall(b'R' + struct.pack('>i', len(r)) + r)
                if mode == 'stk':
                    log.write('flash tertulis %d byte\n' % written)
