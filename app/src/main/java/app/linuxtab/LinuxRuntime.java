package app.linuxtab;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.system.Os;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Menyiapkan dan menjalankan Debian ARM64 di dalam proot. Desktop XFCE berjalan di Xtigervnc
 * di 127.0.0.1:5901 dan digambar DesktopView, atau noVNC lewat WsBridge sebagai cadangan.
 */
public final class LinuxRuntime {
    private static LinuxRuntime inst;

    public static synchronized LinuxRuntime get(Context c) {
        if (inst == null) inst = new LinuxRuntime(c.getApplicationContext());
        return inst;
    }

    private static final int VNC_PORT = 5901;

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

    /* Linux dasar (besar, jarang berubah) dan bagian MhyOs (kecil, ikut setiap versi) dipasang terpisah. base.json menyebut
       Linux dasar yang dipakai versi ini, letak unduhannya, dan pemasangan lama yang masih cocok. */
    private JSONObject dasar() throws Exception {
        File uji = new File(base, "uji-base.json"); // hanya untuk uji emulator pada build debug
        if (debug() && uji.isFile()) return new JSONObject(new String(Files.readAllBytes(uji.toPath()), "UTF-8"));
        try (InputStream in = ctx.getAssets().open("base.json")) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[4096];
            int n;
            while ((n = in.read(b)) > 0) o.write(b, 0, n);
            return new JSONObject(o.toString("UTF-8"));
        }
    }

    private boolean debug() { return (ctx.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0; }

    private static String isi(File f) {
        try { return new String(Files.readAllBytes(f.toPath()), "UTF-8").trim(); } catch (IOException e) { return ""; }
    }

    private static void tulis(File f, String s) throws IOException {
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(s.getBytes("UTF-8")); }
    }

    File folderRun() { return runDir; }

    public boolean installed() {
        String have = isi(new File(rootfs, ".installed"));
        if (have.isEmpty()) return false;
        try {
            JSONObject d = dasar();
            if (have.equals(d.getString("id"))) return true;
            org.json.JSONArray k = d.optJSONArray("cocok");
            for (int i = 0; k != null && i < k.length(); i++) if (have.equals(k.getString(i))) return true;
        } catch (Exception ignored) { }
        return false;
    }

    private String versi() {
        try {
            android.content.pm.PackageInfo i = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return i.versionName + " " + i.lastUpdateTime;
        } catch (Exception e) { return "?"; }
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
                if (debug() && new File(base, "uji-layar").exists()) { runDir.mkdirs(); state = "running"; return; } // uji emulator, server layar di luar
                installRuntime();
                if (!installed()) install();
                lapisan();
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
        for (String n : new String[]{"rootfs", "rootfs.tmp", "rumah-lama"}) Pemasang.hapus(new File(base, n));
        state = "idle"; progress = 0; message = "";
    }

    /* ---------------- Pemasangan ---------------- */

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
        JSONObject d = dasar();
        File tmp = new File(base, "rootfs.tmp"), rumah = new File(base, "rumah-lama"), unduhan = new File(base, "rootfs.tar.xz");
        Pemasang.hapus(tmp);

        // Berkas pengguna di Folder pribadi disisihkan dulu, lalu dikembalikan setelah Linux dasar yang baru terpasang
        File lama = new File(rootfs, "root");
        if (lama.isDirectory() && rumah.isDirectory()) Pemasang.gabung(rumah, lama); // pemasangan sebelumnya terhenti saat mengembalikan berkas
        if (lama.isDirectory() && !lama.renameTo(rumah)) throw new IOException("Gagal mengamankan Folder pribadi, pemasangan dibatalkan");
        Pemasang.hapus(rootfs);

        boolean bawaan = hasAsset("rootfs.tar.xz");
        long size = d.optLong("size"), perlu = (d.optLong("terpasang", 3300L << 20) + (bawaan ? 0 : size - unduhan.length() - new File(unduhan.getPath() + ".part").length()));
        long ada = base.getUsableSpace();
        if (ada < perlu + (200L << 20))
            throw new IOException("Ruang tablet kurang. Butuh " + gb(perlu + (200L << 20)) + " GB, tersedia " + gb(ada) + " GB");
        InputStream in = null;
        if (bawaan) {
            AssetFileDescriptor afd = ctx.getAssets().openFd("rootfs.tar.xz");
            size = afd.getLength();
            in = afd.createInputStream();
        } else {
            final long t0 = System.currentTimeMillis(), awal = new File(unduhan.getPath() + ".part").length();
            message = "Mengunduh isi Linux";
            Pemasang.unduh(d.getString("url"), unduhan, size, d.getString("sha256"), (n, t) -> {
                progress = (int) (n * 60 / t);
                long ms = Math.max(1, System.currentTimeMillis() - t0), laju = (n - awal) / ms; // KB per detik
                message = "Mengunduh isi Linux, " + (n >> 20) + " dari " + (t >> 20) + " MB" + (laju > 0 && ms > 4000 ? ", sisa sekitar " + Math.max(1, (t - n) / laju / 60000) + " menit" : "");
            });
        }
        final int mulai = bawaan ? 0 : 60;
        message = "Memasang Linux";
        tmp.mkdirs();
        Pemasang.Kemajuan maju = (n, t) -> {
            progress = (int) Math.min(99, mulai + n * (100 - mulai) / t);
            message = "Memasang Linux, " + Math.min(99, n * 100 / t) + " persen";
        };
        if (bawaan) Pemasang.bongkar(in, Math.max(1, size), tmp, false, maju);
        else Pemasang.bongkarCepat(unduhan, tmp, maju);
        for (String x : new String[]{"tmp", "run", "dev/shm", "proc", "sys", "sdcard", "root"}) new File(tmp, x).mkdirs();
        Os.chmod(new File(tmp, "tmp").getPath(), 01777);
        if (!tmp.renameTo(rootfs)) throw new IOException("Gagal memindahkan rootfs");
        if (rumah.isDirectory()) Pemasang.gabung(rumah, new File(rootfs, "root"));
        tulis(new File(rootfs, ".installed"), d.getString("id"));
        unduhan.delete();
        progress = 100;
    }

    /** Skrip dan pustaka MhyOs versi ini dipasang di atas Linux dasar. Hanya beberapa detik, dan tidak menyentuh berkas pengguna. */
    private void lapisan() throws Exception {
        File tanda = new File(rootfs, ".lapisan");
        if (!hasAsset("overlay.tar.xz") || isi(tanda).equals(versi())) return;
        state = "extracting";
        progress = 95;
        message = "Memperbarui MhyOs";
        try (InputStream in = ctx.getAssets().open("overlay.tar.xz")) {
            Pemasang.bongkar(in, 1, rootfs, true, (n, t) -> { });
        }
        long hemat = Pemasang.hematDriver(rootfs);
        if (hemat > 0) logLine("== ruang dihemat " + (hemat >> 20) + " MB");
        tulis(tanda, versi());
    }

    private static String gb(long n) { return String.format(java.util.Locale.ROOT, "%.1f", n / 1e9); }

    /* ---------------- Menyalakan desktop ---------------- */

    private void boot(int w, int h, int dpi) throws Exception {
        state = "starting";
        progress = 0;
        message = "Menyalakan desktop";
        runDir.mkdirs();
        shmDir.mkdirs();
        ptmp.mkdirs();
        for (String n : new String[]{"cmd.fifo", "siap"}) new File(runDir, n).delete();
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
                Thread.sleep(150);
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
            logLine("== desktop " + (p.isAlive() ? "masih jalan tapi layar belum siap" : "berhenti, kode " + p.exitValue())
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

    /** start-desktop menulis berkas siap setelah pengelola jendela jalan. */
    private boolean portOpen() {
        if (!new File(runDir, "siap").exists()) return false;
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", VNC_PORT), 300);
            return true;
        } catch (IOException e) {
            return false;
        }
    }
}
