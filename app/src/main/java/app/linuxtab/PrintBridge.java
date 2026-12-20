package app.linuxtab;

import android.content.Context;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;

/**
 * Jembatan cetak. Printer "MhyOs" di Linux (CUPS) mengirim PDF ke http://127.0.0.1:8091/print, lalu aplikasi
 * membuka dialog Cetak Android. Dari dialog itu dokumen bisa dicetak ke printer USB atau WiFi lewat layanan
 * cetak Android, atau disimpan sebagai PDF.
 */
public final class PrintBridge {
    public static final int PORT = 8091;
    private static PrintBridge inst;

    public interface Listener {
        void onPrint(File pdf, String title);
    }

    private final Context ctx;
    private volatile Listener listener;
    private boolean started;
    private volatile int jobs;
    private volatile String lastTitle = "";

    private PrintBridge(Context c) { ctx = c.getApplicationContext(); }

    public static synchronized PrintBridge get(Context c) {
        if (inst == null) inst = new PrintBridge(c);
        return inst;
    }

    public void setListener(Listener l) { listener = l; }

    public synchronized void start() {
        if (started) return;
        started = true;
        new Thread(this::serverLoop, "cetak-server").start();
    }

    public String statusJson() {
        return "{\"jobs\":" + jobs + ",\"last\":" + org.json.JSONObject.quote(lastTitle) + "}";
    }

    private void serverLoop() {
        while (true) {
            try (ServerSocket ss = new ServerSocket(PORT, 8, InetAddress.getByName("127.0.0.1"))) {
                while (true) {
                    Socket s = ss.accept();
                    new Thread(() -> handle(s), "cetak").start();
                }
            } catch (IOException e) {
                try { Thread.sleep(2000); } catch (InterruptedException ie) { return; }
            }
        }
    }

    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) >= 0 && c != '\n') if (c != '\r') b.write(c);
        if (c < 0 && b.size() == 0) return null;
        return b.toString("UTF-8");
    }

    private static String param(String q, String k, String def) {
        if (q == null) return def;
        for (String kv : q.split("&")) {
            int i = kv.indexOf('=');
            try {
                if (i > 0 && kv.substring(0, i).equals(k)) return URLDecoder.decode(kv.substring(i + 1), "UTF-8");
            } catch (Exception ignored) { }
        }
        return def;
    }

    private void reply(OutputStream out, int code, String msg) throws IOException {
        byte[] b = msg.getBytes("UTF-8");
        out.write(("HTTP/1.0 " + code + (code == 200 ? " OK" : " Error") + "\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: "
                + b.length + "\r\n\r\n").getBytes("UTF-8"));
        out.write(b);
    }

    private void handle(Socket s) {
        try (Socket sock = s) {
            sock.setSoTimeout(60000);
            InputStream in = new BufferedInputStream(sock.getInputStream());
            OutputStream out = sock.getOutputStream();
            String req = line(in);
            if (req == null) return;
            long len = -1;
            String h;
            while ((h = line(in)) != null && !h.isEmpty()) {
                if (h.toLowerCase().startsWith("content-length:")) len = Long.parseLong(h.substring(15).trim());
            }
            String[] parts = req.split(" ");
            String target = parts.length > 1 ? parts[1] : "/";
            String path = target, query = null;
            int qi = target.indexOf('?');
            if (qi >= 0) { path = target.substring(0, qi); query = target.substring(qi + 1); }
            if (path.equals("/status")) { reply(out, 200, statusJson()); return; }
            if (!parts[0].equals("POST") || !path.equals("/print") || len <= 0 || len > 512L * 1024 * 1024) {
                reply(out, 400, "Kirim PDF dengan POST /print");
                return;
            }
            File dir = new File(ctx.getCacheDir(), "cetak");
            dir.mkdirs();
            File[] old = dir.listFiles();
            if (old != null) for (File f : old) if (System.currentTimeMillis() - f.lastModified() > 3600_000L) f.delete();
            File pdf = new File(dir, "cetak-" + System.currentTimeMillis() + ".pdf");
            try (FileOutputStream fo = new FileOutputStream(pdf)) {
                byte[] buf = new byte[65536];
                long left = len;
                while (left > 0) {
                    int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                    if (n < 0) throw new IOException("terputus");
                    fo.write(buf, 0, n);
                    left -= n;
                }
            }
            String title = param(query, "title", "Dokumen MhyOs");
            jobs++;
            lastTitle = title;
            Listener l = listener;
            if (l == null) { reply(out, 503, "Aplikasi MhyOs belum terbuka"); return; }
            l.onPrint(pdf, title);
            reply(out, 200, "ok");
        } catch (Exception ignored) {
        }
    }
}
