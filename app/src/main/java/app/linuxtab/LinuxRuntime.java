package app.linuxtab;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.system.Os;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * Menyiapkan dan menjalankan Debian ARM64 di dalam proot. Desktop XFCE berjalan di Xtigervnc
 * dan dijembatani ke WebSocket di 127.0.0.1:6080 untuk ditampilkan noVNC di WebView.
 */
public final class LinuxRuntime {
    private static LinuxRuntime inst;

    public static synchronized LinuxRuntime get(Context c) {
        if (inst == null) inst = new LinuxRuntime(c.getApplicationContext());
        return inst;
    }

    private static final int WS_PORT = 6080;

    private final Context ctx;
    private final File base, rootfs, proot, loader, libDir, runDir, shmDir, ptmp, logFile;

    private volatile String state = "idle"; // idle, extracting, starting, running, error
    private volatile int progress = 0;
    private volatile String message = "";
    private volatile Process proc;
    private volatile Process xproc;
    private Thread worker;

    private LinuxRuntime(Context c) {
        ctx = c;
        base = c.getFilesDir();
        rootfs = new File(base, "rootfs");
        proot = new File(base, "proot");
        loader = new File(base, "proot-loader");
        libDir = new File(base, "lib");
        runDir = new File(base, "run");
        shmDir = new File(base, "shm");
        ptmp = new File(base, "ptmp");
        logFile = new File(base, "desktop.log");
    }

    /** Rootfs dianggap terpasang bila penandanya cocok dengan ukuran rootfs di APK, jadi APK baru memasang Linux versi barunya. */
    public boolean installed() {
        try {
            String have = new String(Files.readAllBytes(new File(rootfs, ".installed").toPath()), "UTF-8").trim();
            return have.equals(rootfsStamp());
        } catch (Exception e) {
            return false;
        }
    }

    private String rootfsStamp() {
        try (AssetFileDescriptor a = ctx.getAssets().openFd("rootfs.tar.xz")) {
            return String.valueOf(a.getLength());
        } catch (Exception e) {
            return "?";
        }
    }

    public String statusJson() {
        try {
            JSONObject o = new JSONObject();
            o.put("state", state);
            o.put("progress", progress);
            o.put("message", message);
            o.put("installed", installed());
            return o.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    public String windowsJson() {
        if (!"running".equals(state)) return "{\"w\":[]}";
        try {
            return new String(Files.readAllBytes(new File(runDir, "windows.json").toPath()), "UTF-8");
        } catch (Exception e) {
            return "{\"w\":[]}";
        }
    }

    public String logTail() {
        try {
            byte[] b = Files.readAllBytes(logFile.toPath());
            int from = Math.max(0, b.length - 4000);
            return new String(b, from, b.length - from, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    public synchronized void startAll(final int w, final int h, final int dpi) {
        if (worker != null && worker.isAlive()) return;
        if ("running".equals(state) && proc != null && proc.isAlive()) return;
        worker = new Thread(() -> {
            try {
                installRuntime();
                if (!installed()) install();
                boot(w, h, dpi);
            } catch (Throwable t) {
                logLine("== gagal: " + t);
                state = "error";
                message = String.valueOf(t.getMessage() != null ? t.getMessage() : t);
            }
        }, "linux-start");
        worker.start();
    }

    public synchronized void stop() {
        Process p = proc;
        proc = null;
        Process x = xproc;
        xproc = null;
        if (x != null) x.destroy();
        if (p != null) {
            p.destroy();
            try { Thread.sleep(300); } catch (InterruptedException ignored) { }
            if (p.isAlive()) p.destroyForcibly();
        }
        if (!"error".equals(state)) { state = "idle"; progress = 0; message = ""; }
    }

    /** Menjalankan perintah di dalam desktop yang sedang jalan lewat FIFO. */
    public boolean run(String cmd) {
        File f = new File(runDir, "cmd.fifo");
        if (!f.exists()) return false;
        try (OutputStream o = new FileOutputStream(f)) {
            o.write((cmd + "\n").getBytes("UTF-8"));
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public synchronized void reset() {
        stop();
        deleteRecursive(rootfs);
        deleteRecursive(new File(base, "rootfs.tmp"));
        state = "idle"; progress = 0; message = "";
    }

    /* ---------------- Pemasangan ---------------- */

    private static final class Counting extends FilterInputStream {
        long count;
        Counting(InputStream in) { super(in); }
        @Override public int read() throws IOException { int r = super.read(); if (r >= 0) count++; return r; }
        @Override public int read(byte[] b, int o, int l) throws IOException { int r = super.read(b, o, l); if (r > 0) count += r; return r; }
    }

    /** Menyalin proot (versi Termux untuk Android) beserta loader dan pustakanya. Dilakukan setiap mulai supaya ikut diperbarui. */
    private void installRuntime() throws IOException {
        libDir.mkdirs();
        copyAsset("proot", proot);
        if (hasAsset("proot-loader")) copyAsset("proot-loader", loader);
        for (String lib : new String[]{"libtalloc.so.2", "libandroid-shmem.so"}) {
            if (hasAsset(lib)) copyAsset(lib, new File(libDir, lib));
        }
    }

    private boolean hasAsset(String name) {
        try (InputStream in = ctx.getAssets().open(name)) { return true; } catch (IOException e) { return false; }
    }

    private void copyAsset(String name, File dst) throws IOException {
        File tmp = new File(dst.getPath() + ".new");
        try (InputStream in = ctx.getAssets().open(name); FileOutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
        if (!tmp.renameTo(dst)) { dst.delete(); if (!tmp.renameTo(dst)) throw new IOException("Gagal menyalin " + name); }
        try { Os.chmod(dst.getPath(), 0755); } catch (Exception e) { dst.setExecutable(true, false); dst.setReadable(true, false); }
    }

    private void logLine(String line) {
        try (FileOutputStream o = new FileOutputStream(logFile, true)) {
            o.write((line + "\n").getBytes("UTF-8"));
        } catch (IOException ignored) { }
    }

    private void install() throws Exception {
        state = "extracting";
        progress = 0;
        message = "Menyiapkan MhyOs";

        File tmpRoot = new File(base, "rootfs.tmp");
        deleteRecursive(tmpRoot);
        deleteRecursive(rootfs);
        tmpRoot.mkdirs();

        AssetFileDescriptor afd = ctx.getAssets().openFd("rootfs.tar.xz");
        final long total = Math.max(1, afd.getLength());
        Counting cs = new Counting(afd.createInputStream());
        long lastTick = 0;
        int files = 0;
        try (TarArchiveInputStream tin = new TarArchiveInputStream(
                new XZCompressorInputStream(new BufferedInputStream(cs, 1 << 16)))) {
            TarArchiveEntry e;
            while ((e = tin.getNextTarEntry()) != null) {
                String name = e.getName();
                while (name.startsWith("./")) name = name.substring(2);
                if (name.isEmpty() || name.equals(".")) continue;
                if (name.contains("../")) continue;
                File out = new File(tmpRoot, name);
                Path p = out.toPath();
                int mode = e.getMode() & (e.isDirectory() ? 01777 : 0777);

                if (e.isDirectory()) {
                    if (!Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) Files.createDirectories(p);
                    Os.chmod(out.getPath(), mode | 0700);
                } else if (e.isSymbolicLink()) {
                    makeParent(out);
                    Files.deleteIfExists(p);
                    Files.createSymbolicLink(p, Paths.get(e.getLinkName()));
                } else if (e.isLink()) {
                    makeParent(out);
                    File target = new File(tmpRoot, e.getLinkName().replaceFirst("^\\./", ""));
                    Files.deleteIfExists(p);
                    Files.copy(target.toPath(), p);
                    Os.chmod(out.getPath(), mode | 0600);
                } else if (e.isFile()) {
                    makeParent(out);
                    Files.deleteIfExists(p);
                    try (FileOutputStream fo = new FileOutputStream(out)) {
                        byte[] buf = new byte[1 << 16];
                        int n;
                        while ((n = tin.read(buf)) > 0) fo.write(buf, 0, n);
                    }
                    Os.chmod(out.getPath(), mode | 0600);
                }
                files++;
                long now = System.currentTimeMillis();
                if (now - lastTick > 300) {
                    lastTick = now;
                    progress = (int) Math.min(99, cs.count * 100 / total);
                }
            }
        }
        for (String d : new String[]{"tmp", "run", "dev/shm", "proc", "sys", "sdcard", "root"}) new File(tmpRoot, d).mkdirs();
        Os.chmod(new File(tmpRoot, "tmp").getPath(), 01777);
        if (!tmpRoot.renameTo(rootfs)) throw new IOException("Gagal memindahkan rootfs");
        try (FileOutputStream o = new FileOutputStream(new File(rootfs, ".installed"))) {
            o.write(rootfsStamp().getBytes("UTF-8"));
        }
        progress = 100;
    }

    private static void makeParent(File f) {
        File par = f.getParentFile();
        if (par != null && !par.exists()) par.mkdirs();
    }

    private static void deleteRecursive(File f) {
        if (f == null) return;
        try {
            Path p = f.toPath();
            if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) return;
            if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) {
                try { Os.chmod(f.getPath(), 0700); } catch (Exception ignored) { }
                File[] kids = f.listFiles();
                if (kids != null) for (File k : kids) deleteRecursive(k);
            }
            Files.deleteIfExists(p);
        } catch (Exception ignored) { }
    }

    /* ---------------- Menyalakan desktop ---------------- */

    private void boot(int w, int h, int dpi) throws Exception {
        state = "starting";
        progress = 0;
        message = "Menyalakan desktop";
        runDir.mkdirs();
        shmDir.mkdirs();
        ptmp.mkdirs();
        new File(runDir, "cmd.fifo").delete();
        new File(runDir, "windows.json").delete();
        logFile.delete();
        logLine("MhyOs, Android " + android.os.Build.VERSION.RELEASE + " (SDK " + android.os.Build.VERSION.SDK_INT + "), " + android.os.Build.MODEL + ", ABI " + android.os.Build.SUPPORTED_ABIS[0]);
        logLine("proot " + proot.length() + " byte, loader " + (loader.exists() ? loader.length() + " byte" : "tidak ada") + ", talloc " + new File(libDir, "libtalloc.so.2").exists() + ", shmem " + new File(libDir, "libandroid-shmem.so").exists());
        try {
            List<String> v = new ArrayList<>();
            v.add(proot.getPath()); v.add("--version");
            ProcessBuilder vb = new ProcessBuilder(v);
            env(vb, false);
            vb.redirectErrorStream(true);
            vb.redirectOutput(ProcessBuilder.Redirect.appendTo(logFile));
            Process vp = vb.start();
            boolean done = vp.waitFor(15, java.util.concurrent.TimeUnit.SECONDS);
            logLine("== proot --version selesai=" + done + " kode=" + (done ? vp.exitValue() : -1));
            if (!done) vp.destroyForcibly();
        } catch (Exception e) {
            logLine("== proot --version gagal: " + e);
        }

        for (int attempt = 1; attempt <= 2; attempt++) {
            long t0 = System.currentTimeMillis();
            logLine("== percobaan " + attempt + (attempt == 2 ? " tanpa seccomp" : ""));
            Process xp = launch(w, h, dpi, attempt == 2, "/usr/local/bin/start-x", true);
            xproc = xp;
            Thread.sleep(1500);
            Process p = launch(w, h, dpi, attempt == 2, "/usr/local/bin/start-desktop", false);
            proc = p;
            boolean up = false;
            while (System.currentTimeMillis() - t0 < 180000) {
                if (!p.isAlive()) break;
                if (portOpen()) { up = true; break; }
                progress = (int) Math.min(95, (System.currentTimeMillis() - t0) / 1500);
                Thread.sleep(500);
            }
            if (up) {
                progress = 100;
                state = "running";
                message = "";
                final Process pp = p;
                new Thread(() -> {
                    try { pp.waitFor(); } catch (InterruptedException ignored) { }
                    if (proc == pp) { proc = null; state = "error"; message = "Desktop berhenti"; }
                }, "linux-watch").start();
                return;
            }
            logLine("== desktop " + (p.isAlive() ? "masih jalan tapi port 6080 tidak terbuka" : "berhenti, kode " + p.exitValue())
                    + "; server X " + (xp.isAlive() ? "jalan" : "berhenti, kode " + xp.exitValue()));
            p.destroy();
            xp.destroy();
            if (attempt == 1 && System.currentTimeMillis() - t0 < 60000) {
                message = "Mencoba mode kompatibel";
                continue;
            }
            break;
        }
        state = "error";
        message = "Desktop tidak mau menyala. Lihat log.";
    }

    private Process launch(int w, int h, int dpi, boolean noSeccomp, String script, boolean fakeRoot) throws IOException {
        List<String> c = new ArrayList<>();
        c.add(proot.getPath());
        c.add("--link2symlink");
        if (fakeRoot) c.add("-0");
        c.add("--kill-on-exit");
        c.add("-r"); c.add(rootfs.getPath());
        c.add("-b"); c.add("/dev");
        c.add("-b"); c.add("/proc");
        c.add("-b"); c.add("/sys");
        c.add("-b"); c.add(shmDir.getPath() + ":/dev/shm");
        c.add("-b"); c.add(runDir.getPath() + ":/run/linuxtab");
        if (new File("/storage/emulated/0").canRead()) {
            c.add("-b"); c.add("/storage/emulated/0:/sdcard");
        }
        // Flashdisk USB dan kartu SD dipasang Android di /storage/XXXX-XXXX, ikut terlihat walau dicolok belakangan
        if (new File("/storage").exists()) { c.add("-b"); c.add("/storage"); }
        c.add("-w"); c.add("/root");
        c.add("/usr/bin/env"); c.add("-i");
        c.add("HOME=/root");
        c.add("LANG=C.UTF-8");
        c.add("PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin");
        c.add("GEOM=" + w + "x" + h);
        c.add("DPI=" + dpi);
        c.add(script);

        ProcessBuilder pb = new ProcessBuilder(c);
        env(pb, noSeccomp);
        pb.redirectErrorStream(true);
        pb.redirectOutput(ProcessBuilder.Redirect.appendTo(logFile));
        return pb.start();
    }

    private void env(ProcessBuilder pb, boolean noSeccomp) {
        java.util.Map<String, String> e = pb.environment();
        e.put("PROOT_TMP_DIR", ptmp.getPath());
        e.put("TMPDIR", ptmp.getPath());
        if (loader.exists()) e.put("PROOT_LOADER", loader.getPath());
        if (libDir.exists()) e.put("LD_LIBRARY_PATH", libDir.getPath());
        e.remove("LD_PRELOAD");
        if (noSeccomp) e.put("PROOT_NO_SECCOMP", "1");
    }

    private boolean portOpen() {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", WS_PORT), 300);
            return true;
        } catch (IOException e) {
            return false;
        }
    }
}
