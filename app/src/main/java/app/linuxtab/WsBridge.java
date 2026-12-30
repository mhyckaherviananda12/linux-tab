package app.linuxtab;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * Jembatan WebSocket ke VNC yang berjalan langsung di Android, menggantikan websockify (Python di dalam proot)
 * supaya gambar layar dan sentuhan lewat jalur yang lebih pendek. Dipakai noVNC, yaitu mesin gambar cadangan bila DesktopView tidak bisa dipakai.
 */
public final class WsBridge {
    public static final int PORT = 6081;
    private static WsBridge self;
    private final int port, target;

    public static synchronized void start() {
        if (self == null) { self = new WsBridge(PORT, 5901); self.listen(); }
    }

    WsBridge(int port, int target) { this.port = port; this.target = target; }

    void listen() {
        Thread t = new Thread(() -> {
            while (true) {
                try (ServerSocket ss = new ServerSocket()) {
                    ss.setReuseAddress(true);
                    ss.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 8);
                    while (true) {
                        Socket s = ss.accept();
                        new Thread(() -> handle(s), "ws-klien").start();
                    }
                } catch (IOException e) {
                    try { Thread.sleep(1000); } catch (InterruptedException ie) { return; }
                }
            }
        }, "ws-jembatan");
        t.setDaemon(true);
        t.start();
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        int c;
        while ((c = in.read()) >= 0 && c != '\n') {
            if (c != '\r') b.append((char) c);
            if (b.length() > 8192) throw new IOException("baris terlalu panjang");
        }
        return c < 0 && b.length() == 0 ? null : b.toString();
    }

    private static boolean originOk(String o) {
        return o == null || o.equals("https://appassets.androidplatform.net")
                || o.startsWith("http://127.0.0.1") || o.startsWith("http://localhost");
    }

    private void handle(Socket ws) {
        Socket vnc = null;
        try {
            ws.setTcpNoDelay(true);
            DataInputStream in = new DataInputStream(new BufferedInputStream(ws.getInputStream(), 8192));
            OutputStream out = ws.getOutputStream();
            String key = null, origin = null, proto = null, l;
            if (readLine(in) == null) return;
            while ((l = readLine(in)) != null && !l.isEmpty()) {
                int i = l.indexOf(':');
                if (i < 0) continue;
                String k = l.substring(0, i).trim().toLowerCase(java.util.Locale.ROOT), v = l.substring(i + 1).trim();
                if (k.equals("sec-websocket-key")) key = v;
                else if (k.equals("origin")) origin = v;
                else if (k.equals("sec-websocket-protocol")) proto = v;
            }
            if (key == null || !originOk(origin)) {
                out.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes("US-ASCII"));
                return;
            }
            vnc = new Socket();
            vnc.setTcpNoDelay(true);
            vnc.setReceiveBufferSize(1 << 20);
            vnc.connect(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), target), 3000);
            String acc = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1")
                    .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes("US-ASCII")));
            out.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: " + acc
                    + (proto != null && proto.contains("binary") ? "\r\nSec-WebSocket-Protocol: binary" : "") + "\r\n\r\n").getBytes("US-ASCII"));
            out.flush();

            final Socket v = vnc;
            Thread down = new Thread(() -> pump(v, ws, out), "ws-turun");
            down.start();
            OutputStream vo = vnc.getOutputStream();
            byte[] buf = new byte[65536], mask = new byte[4];
            while (true) {
                int b0 = in.read();
                if (b0 < 0) break;
                int b1 = in.readUnsignedByte();
                long len = b1 & 0x7f;
                if (len == 126) len = in.readUnsignedShort();
                else if (len == 127) len = in.readLong();
                boolean masked = (b1 & 0x80) != 0;
                if (masked) in.readFully(mask);
                int op = b0 & 0x0f;
                if (len < 0 || (op >= 8 && len > 125)) break;
                long pos = 0;
                byte[] ctl = op >= 8 ? new byte[(int) len] : null;
                while (pos < len) {
                    int n = (int) Math.min(buf.length, len - pos);
                    in.readFully(buf, 0, n);
                    if (masked) for (int i = 0; i < n; i++) buf[i] ^= mask[(int) ((pos + i) & 3)];
                    if (ctl != null) System.arraycopy(buf, 0, ctl, (int) pos, n); else vo.write(buf, 0, n);
                    pos += n;
                }
                if (op == 8) break;
                if (op == 9) {
                    synchronized (out) { out.write(0x8a); out.write(ctl.length); out.write(ctl); out.flush(); }
                }
            }
        } catch (Exception ignored) {
        } finally {
            close(vnc);
            close(ws);
        }
    }

    /** Data layar dari VNC ke WebView. Kepala bingkai ditulis di buffer yang sama supaya sekali kirim. */
    private static void pump(Socket vnc, Socket ws, OutputStream out) {
        byte[] b = new byte[10 + (256 << 10)];
        try {
            InputStream vi = vnc.getInputStream();
            int n;
            while ((n = vi.read(b, 10, b.length - 10)) > 0) {
                int s;
                if (n < 126) { s = 8; b[9] = (byte) n; }
                else if (n < 65536) { s = 6; b[7] = 126; b[8] = (byte) (n >> 8); b[9] = (byte) n; }
                else { s = 0; b[1] = 127; b[2] = b[3] = b[4] = b[5] = 0; b[6] = (byte) (n >> 24); b[7] = (byte) (n >> 16); b[8] = (byte) (n >> 8); b[9] = (byte) n; }
                b[s] = (byte) 0x82;
                synchronized (out) { out.write(b, s, 10 - s + n); out.flush(); }
            }
        } catch (IOException ignored) {
        } finally {
            close(vnc);
            close(ws);
        }
    }

    private static void close(Socket s) { try { if (s != null) s.close(); } catch (IOException ignored) { } }

    /** Untuk uji di komputer: java app.linuxtab.WsBridge portWs portVnc */
    public static void main(String[] a) throws Exception {
        new WsBridge(Integer.parseInt(a[0]), Integer.parseInt(a[1])).listen();
        Thread.currentThread().join();
    }
}
