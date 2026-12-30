package app.linuxtab;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Berperan sebagai sisi Android. Menulis tiga garis dengan S Pen dan menguji papan klip dua arah. Argumen x y lebar gambar.png berkas-perintah */
public class UjiLayar {
    static int gagal;
    static void cek(boolean b, String m) { System.out.println((b ? "LULUS " : "GAGAL ") + m); if (!b) gagal++; }
    public static void main(String[] a) throws Exception {
        final VncClient[] c = new VncClient[1];
        final StringBuilder klip = new StringBuilder();
        final int[] minta = {0}, uk = {0, 0};
        final ByteBuffer[] f = new ByteBuffer[1];
        final String dari = "dari Android \u2192 \u03a9\nbaris dua";
        c[0] = new VncClient("127.0.0.1", 5901, new VncClient.Listener() {
            public void onSize(VncClient d, int w, int h, ByteBuffer fb) { f[0] = fb; uk[0] = w; uk[1] = h; }
            public void onDirty(int x, int y, int w, int h) { }
            public void onFrame() { c[0].lanjut(); }
            public void onCursor(int w, int h, int hx, int hy, int[] p) { }
            public void onClosed(VncClient d, String w) { System.out.println("tertutup " + w); }
            public void onKlip(String t) { klip.setLength(0); klip.append(t); }
            public String mintaKlip() { minta[0]++; return dari; }
        });
        c[0].start();
        Thread.sleep(1500);
        cek(c[0].adaPena(), "X server punya perangkat S Pen");
        int X = Integer.parseInt(a[0]), Y = Integer.parseInt(a[1]), L = Integer.parseInt(a[2]);
        int[] awal = gambar(f[0], uk);
        for (int k = 0; k < 3; k++) {
            for (int i = 0; i <= 120; i++) {
                float t = i / 120f, p = (float) Math.sin(t * Math.PI);
                c[0].titikPena(X + t * L, (float) (Y + k * 90 + 30 * Math.sin(t * 12)), Math.max(.02f, p), k * 20, -10, i < 120, false);
                Thread.sleep(5);
            }
            Thread.sleep(250);
        }
        Thread.sleep(1200);
        int[] akhir = gambar(f[0], uk);
        int tepi = tebal(awal, akhir, uk[0], X + L / 12, Y), tengah = tebal(awal, akhir, uk[0], X + L / 2, Y);
        System.out.println("tebal garis dekat ujung " + tepi + ", di tengah " + tengah);
        cek(tengah > tepi && tepi > 0, "garis menebal mengikuti tekanan S Pen (" + tepi + " lalu " + tengah + " piksel)");
        java.awt.image.BufferedImage im = new java.awt.image.BufferedImage(uk[0], uk[1], 1);
        im.setRGB(0, 0, uk[0], uk[1], akhir, 0, uk[0]);
        javax.imageio.ImageIO.write(im, "png", new File(a[3]));

        // Perintah berkas menjalankan program di dalam Linux, dengan argumen salin atau tempel
        c[0].kabarKlip();
        Thread.sleep(800);
        String t = jalan(a[4], "tempel");
        cek(t.trim().equals(dari) && minta[0] > 0, "teks dari Android ditempel di Linux [" + t.trim().replace("\n", " / ") + "]");
        klip.setLength(0);
        jalan(a[4], "salin");
        for (int i = 0; i < 30 && klip.length() == 0; i++) Thread.sleep(200);
        cek(klip.toString().startsWith("dari Linux \u20ac"), "teks yang disalin di Linux sampai ke Android [" + klip + "]");
        System.exit(gagal);
    }
    static String jalan(String... p) throws Exception {
        Process q = new ProcessBuilder(p).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        String s = new String(q.getInputStream().readAllBytes(), "UTF-8");
        q.waitFor();
        return s;
    }
    static int[] gambar(ByteBuffer b, int[] uk) {
        int[] p = new int[uk[0] * uk[1]];
        b.duplicate().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(p);
        for (int i = 0; i < p.length; i++) p[i] &= 0xffffff;
        return p;
    }
    static int tebal(int[] a, int[] b, int W, int x, int y) { // jumlah piksel berubah di kolom x sekitar garis pertama
        int n = 0;
        for (int j = y - 42; j < y + 42; j++) if (Math.abs((a[j * W + x] & 255) + (a[j * W + x] >> 8 & 255) - (b[j * W + x] & 255) - (b[j * W + x] >> 8 & 255)) > 60) n++;
        return n;
    }
}
