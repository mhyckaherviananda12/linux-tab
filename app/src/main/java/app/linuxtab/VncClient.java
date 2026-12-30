package app.linuxtab;

import java.io.EOFException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.StandardSocketOptions;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.SocketChannel;

/**
 * Penerima layar Linux (protokol RFB 3.8) yang ringan. Karena server ada di tablet yang sama, gambar dikirim mentah
 * tanpa dimampatkan, jadi tidak ada waktu terbuang untuk JPEG di Linux dan membukanya lagi di sini.
 * Tidak bergantung pada Android supaya bisa diuji di komputer.
 */
final class VncClient {
    interface Listener {
        /** Ukuran layar diketahui atau berubah. fb berisi piksel B G R X, baris demi baris. */
        void onSize(VncClient dari, int w, int h, ByteBuffer fb);
        void onDirty(int x, int y, int w, int h);
        /** Satu pembaruan selesai diterima. Panggil lanjut() setelah gambarnya diambil, supaya tidak tercampur dengan yang berikutnya. */
        void onFrame();
        void onCursor(int w, int h, int hx, int hy, int[] argb);
        void onClosed(VncClient dari, String why);
    }

    private final Listener l;
    private final String host;
    private final int port;
    private volatile SocketChannel ch;
    private volatile boolean closed, paused, menunggu;
    private final ByteBuffer in = ByteBuffer.allocateDirect(64 << 10).order(ByteOrder.BIG_ENDIAN);
    private ByteBuffer stage = ByteBuffer.allocateDirect(1 << 20);
    private ByteBuffer fb;
    private int W, H;

    VncClient(String host, int port, Listener l) { this.host = host; this.port = port; this.l = l; ((Buffer) in).flip(); }

    void start() {
        Thread t = new Thread(() -> {
            String why = "";
            try { session(); } catch (Throwable e) { why = String.valueOf(e); }
            boolean mine = closed;
            close();
            l.onClosed(this, mine ? "" : why);
        }, "layar-vnc");
        t.setPriority(Thread.MAX_PRIORITY - 1);
        t.start();
    }

    void close() {
        closed = true;
        SocketChannel c = ch;
        if (c != null) try { c.close(); } catch (IOException ignored) { }
    }

    /** Saat aplikasi di latar belakang layar tidak diminta, jadi Linux juga tidak perlu mengirim apa pun. */
    void setPaused(boolean p) {
        if (paused == p) return;
        paused = p;
        menunggu = false;
        if (!p) try { request(false); } catch (IOException ignored) { }
    }

    /* ---------------- Membaca ---------------- */

    /** Lewat Buffer, karena versi ByteBuffer dari position dan limit belum ada di Android lama. */
    private static void at(Buffer b, int pos, int lim) { b.clear(); b.limit(lim); b.position(pos); }

    private void need(int n) throws IOException {
        if (in.remaining() >= n) return;
        in.compact();
        while (in.position() < n) if (ch.read(in) < 0) throw new EOFException("layar ditutup");
        ((Buffer) in).flip();
    }
    private int u8() throws IOException { need(1); return in.get() & 0xff; }
    private int u16() throws IOException { need(2); return in.getShort() & 0xffff; }
    private int s32() throws IOException { need(4); return in.getInt(); }

    /** Mengisi dst sampai penuh, sisa penyangga dulu lalu langsung dari soket. */
    private void fill(ByteBuffer dst) throws IOException {
        int n = Math.min(in.remaining(), dst.remaining());
        if (n > 0) {
            int lim = in.limit();
            ((Buffer) in).limit(in.position() + n);
            dst.put(in);
            ((Buffer) in).limit(lim);
        }
        while (dst.hasRemaining()) if (ch.read(dst) < 0) throw new EOFException("layar ditutup");
    }
    private void skip(int n) throws IOException {
        while (n > 0) { int k = Math.min(n, 32768); need(k); ((Buffer) in).position(in.position() + k); n -= k; }
    }

    private synchronized void send(ByteBuffer b) throws IOException {
        SocketChannel c = ch;
        if (c == null || closed) throw new IOException("belum tersambung");
        ((Buffer) b).flip();
        while (b.hasRemaining()) c.write(b);
    }
    private static ByteBuffer buf(int n) { return ByteBuffer.allocate(n).order(ByteOrder.BIG_ENDIAN); }

    private void session() throws IOException {
        SocketChannel c = SocketChannel.open();
        ch = c;
        c.setOption(StandardSocketOptions.TCP_NODELAY, true);
        c.setOption(StandardSocketOptions.SO_RCVBUF, 4 << 20);
        c.connect(new InetSocketAddress(host, port));
        need(12);
        byte[] ver = new byte[12];
        in.get(ver);
        if (ver[0] != 'R' || ver[1] != 'F' || ver[2] != 'B') throw new IOException("bukan server layar");
        send((ByteBuffer) buf(12).put("RFB 003.008\n".getBytes("US-ASCII")));
        int n = u8();
        boolean none = false;
        for (int i = 0; i < n; i++) none |= u8() == 1;
        if (!none) throw new IOException("server layar meminta kata sandi");
        send((ByteBuffer) buf(1).put((byte) 1));
        if (s32() != 0) throw new IOException("server layar menolak");
        send((ByteBuffer) buf(1).put((byte) 1));
        int w = u16(), h = u16();
        skip(16);
        skip(s32());

        // 32 bit, urutan B G R X seperti di dalam X server, jadi server tinggal menyalin
        send((ByteBuffer) buf(20).put((byte) 0).put(new byte[3]).put((byte) 32).put((byte) 24).put((byte) 0).put((byte) 1)
                .putShort((short) 255).putShort((short) 255).putShort((short) 255)
                .put((byte) 16).put((byte) 8).put((byte) 0).put(new byte[3]));
        int[] enc = {0 /* mentah */, 1 /* salin dalam layar */, -239 /* kursor */, -223 /* ukuran */};
        ByteBuffer e = buf(4 + 4 * enc.length).put((byte) 2).put((byte) 0).putShort((short) enc.length);
        for (int x : enc) e.putInt(x);
        send(e);
        resize(w, h);
        pointer(w - 1, h - 1, 0); // tanpa ini server menggambar kursornya sendiri di layar sampai mouse pertama kali bergerak

        while (!closed) {
            int t = u8();
            if (t == 0) update();
            else if (t == 1) { skip(3); skip(6 * u16()); }
            else if (t == 2) { /* bel */ }
            else if (t == 3) { skip(3); skip(s32()); }
            else throw new IOException("pesan layar tidak dikenal " + t);
        }
    }

    private void resize(int w, int h) throws IOException {
        W = w; H = h;
        fb = ByteBuffer.allocateDirect(w * h * 4);
        l.onSize(this, w, h, fb);
        request(false);
    }

    private void request(boolean incremental) throws IOException {
        if (paused) return;
        send(buf(10).put((byte) 3).put((byte) (incremental ? 1 : 0)).putShort((short) 0).putShort((short) 0)
                .putShort((short) W).putShort((short) H));
    }

    private void update() throws IOException {
        skip(1);
        int n = u16();
        boolean drew = false;
        for (int i = 0; i < n; i++) {
            int x = u16(), y = u16(), w = u16(), h = u16(), enc = s32();
            if (enc == 0) { raw(x, y, w, h); l.onDirty(x, y, w, h); drew = true; }
            else if (enc == 1) { copy(u16(), u16(), x, y, w, h); l.onDirty(x, y, w, h); drew = true; }
            else if (enc == -239) cursor(x, y, w, h);
            else if (enc == -223) { resize(w, h); drew = true; }
            else throw new IOException("sandi layar tidak dikenal " + enc);
        }
        if (drew) { menunggu = true; l.onFrame(); } else request(true);
    }

    /** Gambar terakhir sudah dipakai, minta yang berikutnya. Server mengirim semua perubahan yang terkumpul sejak itu. */
    void lanjut() {
        if (!menunggu) return;
        menunggu = false;
        try { request(true); } catch (IOException ignored) { }
    }

    private void check(int x, int y, int w, int h) throws IOException {
        if (x + w > W || y + h > H) throw new IOException("kotak di luar layar");
    }

    private void raw(int x, int y, int w, int h) throws IOException {
        check(x, y, w, h);
        if (w == 0 || h == 0) return;
        ByteBuffer d = fb.duplicate();
        int row = w * 4, stride = W * 4, off = y * stride + x * 4;
        if (w == W) {
            at(d, off, off + h * stride);
            fill(d);
            return;
        }
        if (stage.capacity() < row) stage = ByteBuffer.allocateDirect(row * 64);
        int batch = stage.capacity() / row;
        for (int r = 0; r < h; ) {
            int k = Math.min(batch, h - r);
            at(stage, 0, k * row);
            fill(stage);
            for (int j = 0; j < k; j++, r++) {
                at(stage, j * row, (j + 1) * row);
                ((Buffer) d).position(off + r * stride);
                d.put(stage);
            }
        }
    }

    private void copy(int sx, int sy, int x, int y, int w, int h) throws IOException {
        check(x, y, w, h);
        check(sx, sy, w, h);
        byte[] tmp = new byte[w * 4];
        ByteBuffer d = fb.duplicate();
        for (int i = 0; i < h; i++) {
            int r = sy < y ? h - 1 - i : i; // urutan baris aman untuk daerah yang tumpang tindih
            ((Buffer) d).position((sy + r) * W * 4 + sx * 4);
            d.get(tmp);
            ((Buffer) d).position((y + r) * W * 4 + x * 4);
            d.put(tmp);
        }
    }

    private void cursor(int hx, int hy, int w, int h) throws IOException {
        int m = (w + 7) / 8;
        byte[] px = new byte[w * h * 4], mask = new byte[m * h];
        fill(ByteBuffer.wrap(px));
        fill(ByteBuffer.wrap(mask));
        int[] a = new int[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int i = y * w + x;
            if ((mask[y * m + x / 8] >> (7 - x % 8) & 1) != 0)
                a[i] = 0xff000000 | (px[i * 4 + 2] & 0xff) << 16 | (px[i * 4 + 1] & 0xff) << 8 | px[i * 4] & 0xff;
        }
        l.onCursor(w, h, hx, hy, a);
    }

    /* ---------------- Masukan ---------------- */

    void pointer(int x, int y, int mask) {
        try {
            send(buf(6).put((byte) 5).put((byte) mask).putShort((short) Math.max(0, Math.min(W - 1, x))).putShort((short) Math.max(0, Math.min(H - 1, y))));
        } catch (IOException ignored) { }
    }

    void key(int sym, boolean down) {
        try { send(buf(8).put((byte) 4).put((byte) (down ? 1 : 0)).putShort((short) 0).putInt(sym)); } catch (IOException ignored) { }
    }
}
