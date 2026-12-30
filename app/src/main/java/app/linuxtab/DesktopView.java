package app.linuxtab;

import android.content.Context;
import android.opengl.GLES30;
import android.opengl.GLSurfaceView;
import android.os.SystemClock;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * Menggambar layar Linux langsung lewat GPU, di belakang WebView yang tembus pandang. Hanya bagian yang berubah
 * yang dikirim ke GPU, dan tidak ada yang digambar ulang selama layar diam.
 */
final class DesktopView extends GLSurfaceView implements GLSurfaceView.Renderer, VncClient.Listener {
    interface Events {
        void connected(int w, int h);
        void closed(String why);
        void cursor(int w, int h, int hx, int hy, int[] argb);
        void klip(String teks);
        String mintaKlip();
    }

    private final Events ev;
    private final Object lock = new Object();
    private volatile VncClient vnc;
    private ByteBuffer fb;
    private int W, H, tw, th;
    private final int[] rects = new int[4 * 48];
    private int n;
    private int prog, tex, vw, vh;
    volatile int frames;
    volatile long drawNs;
    private final FloatBuffer quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer();

    DesktopView(Context c, Events ev) {
        super(c);
        this.ev = ev;
        quad.put(new float[]{-1, 1, -1, -1, 1, 1, 1, -1});
        ((java.nio.Buffer) quad).position(0);
        setEGLContextClientVersion(3);
        setEGLConfigChooser(8, 8, 8, 0, 0, 0);
        setPreserveEGLContextOnPause(true);
        setRenderer(this);
        setRenderMode(RENDERMODE_WHEN_DIRTY);
    }

    void connect() {
        disconnect();
        VncClient v = new VncClient("127.0.0.1", 5901, this);
        vnc = v;
        v.start();
    }

    void disconnect() {
        VncClient v = vnc;
        vnc = null;
        if (v != null) v.close();
    }

    boolean isConnected() { return vnc != null && W > 0; }
    void pointer(int x, int y, int mask) { VncClient v = vnc; if (v != null) v.pointer(x, y, mask); }
    /** Titik S Pen, dipisah titik koma, masing-masing x,y,tekan,miringX,miringY,turun,samping. */
    void pena(String titik) {
        VncClient v = vnc;
        if (v == null) return;
        for (String t : titik.split(";")) {
            String[] a = t.split(",");
            if (a.length < 7) continue;
            float x = Float.parseFloat(a[0]), y = Float.parseFloat(a[1]);
            boolean turun = a[5].equals("1"), samping = a[6].equals("1");
            if (v.adaPena()) v.titikPena(x, y, Float.parseFloat(a[2]), (int) Float.parseFloat(a[3]), (int) Float.parseFloat(a[4]), turun, samping);
            else v.pointer(Math.round(x), Math.round(y), turun ? (samping ? 4 : 1) : 0); // server tanpa pena, jadikan mouse
        }
    }
    boolean adaPena() { VncClient v = vnc; return v != null && v.adaPena(); }
    void kabarKlip() { VncClient v = vnc; if (v != null) v.kabarKlip(); }
    void key(int sym, boolean down) { VncClient v = vnc; if (v != null) v.key(sym, down); }

    @Override public void onPause() { VncClient v = vnc; if (v != null) v.setPaused(true); super.onPause(); }
    @Override public void onResume() {
        super.onResume();
        VncClient v = vnc;
        if (v != null) new Thread(() -> v.setPaused(false)).start();
    }

    /* ---------------- Dari VncClient, di utas jaringan ---------------- */

    @Override public void onSize(VncClient dari, int w, int h, ByteBuffer b) {
        if (dari != vnc) return;
        synchronized (lock) { fb = b; W = w; H = h; n = 0; }
        ev.connected(w, h);
    }

    @Override public void onDirty(int x, int y, int w, int h) {
        synchronized (lock) {
            // Gabungkan dengan kotak terakhir bila bersambung ke bawah, supaya jumlah pengiriman ke GPU sedikit
            if (n > 0) {
                int i = (n - 1) * 4;
                if (rects[i] == x && rects[i + 2] == w && rects[i + 1] + rects[i + 3] == y) { rects[i + 3] += h; return; }
            }
            if (n == rects.length / 4) {
                int x0 = W, y0 = H, x1 = 0, y1 = 0;
                for (int i = 0; i < n * 4; i += 4) {
                    x0 = Math.min(x0, rects[i]); y0 = Math.min(y0, rects[i + 1]);
                    x1 = Math.max(x1, rects[i] + rects[i + 2]); y1 = Math.max(y1, rects[i + 1] + rects[i + 3]);
                }
                rects[0] = x0; rects[1] = y0; rects[2] = x1 - x0; rects[3] = y1 - y0;
                n = 1;
            }
            int i = n++ * 4;
            rects[i] = x; rects[i + 1] = y; rects[i + 2] = w; rects[i + 3] = h;
        }
    }

    @Override public void onFrame() { requestRender(); }
    @Override public void onKlip(String t) { ev.klip(t); }
    @Override public String mintaKlip() { return ev.mintaKlip(); }
    @Override public void onCursor(int w, int h, int hx, int hy, int[] a) { ev.cursor(w, h, hx, hy, a); }
    @Override public void onClosed(VncClient dari, String why) { if (dari == vnc) { vnc = null; ev.closed(why); } }

    /* ---------------- Di utas GPU ---------------- */

    private static int shader(int type, String src) {
        int s = GLES30.glCreateShader(type);
        GLES30.glShaderSource(s, src);
        GLES30.glCompileShader(s);
        return s;
    }

    @Override public void onSurfaceCreated(GL10 g, EGLConfig c) {
        prog = GLES30.glCreateProgram();
        GLES30.glAttachShader(prog, shader(GLES30.GL_VERTEX_SHADER,
                "#version 300 es\nlayout(location=0) in vec2 p; out vec2 t; void main(){ t=vec2(p.x*.5+.5,.5-p.y*.5); gl_Position=vec4(p,0.,1.); }"));
        GLES30.glAttachShader(prog, shader(GLES30.GL_FRAGMENT_SHADER,
                "#version 300 es\nprecision mediump float; in highp vec2 t; uniform sampler2D s; out vec4 o; void main(){ o=vec4(texture(s,t).bgr,1.); }"));
        GLES30.glLinkProgram(prog);
        tw = th = 0; // tekstur lama hilang bersama permukaan lama
    }

    @Override public void onSurfaceChanged(GL10 g, int w, int h) { vw = w; vh = h; }

    @Override public void onDrawFrame(GL10 g) {
        long t0 = SystemClock.elapsedRealtimeNanos();
        ByteBuffer b;
        int[] r;
        int w, h;
        synchronized (lock) {
            b = fb == null ? null : fb.duplicate();
            w = W; h = H;
            r = java.util.Arrays.copyOf(rects, n * 4);
            n = 0;
        }
        GLES30.glViewport(0, 0, vw, vh);
        GLES30.glClearColor(0.055f, 0.07f, 0.125f, 1f);
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
        if (b == null || w == 0) return;
        if (tw != w || th != h) {
            int[] t = {tex};
            if (tex != 0) GLES30.glDeleteTextures(1, t, 0);
            GLES30.glGenTextures(1, t, 0);
            tex = t[0];
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex);
            GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, w, h);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
            tw = w; th = h;
            r = new int[]{0, 0, w, h};
        } else GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex);
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 4);
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ROW_LENGTH, w);
        for (int i = 0; i < r.length; i += 4) {
            if (r[i] + r[i + 2] > w || r[i + 1] + r[i + 3] > h) continue;
            ((java.nio.Buffer) b).position((r[i + 1] * w + r[i]) * 4);
            GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, r[i], r[i + 1], r[i + 2], r[i + 3], GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, b);
        }
        VncClient v = vnc;
        if (v != null) v.lanjut();
        // Perbandingan sisi dijaga, sama seperti hitungan di layar.js
        float s = Math.min((float) vw / w, (float) vh / h);
        int dw = Math.round(w * s), dh = Math.round(h * s);
        GLES30.glViewport((vw - dw) / 2, (vh - dh) / 2, dw, dh);
        GLES30.glUseProgram(prog);
        GLES30.glEnableVertexAttribArray(0);
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, quad);
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4);
        frames++;
        drawNs += SystemClock.elapsedRealtimeNanos() - t0;
    }
}
