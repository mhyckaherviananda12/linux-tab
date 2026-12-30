package app.linuxtab;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream;
import org.tukaani.xz.SeekableFileInputStream;
import org.tukaani.xz.SeekableXZInputStream;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.util.EnumSet;
import java.util.Set;

/** Mengunduh, memeriksa, dan membongkar Linux dasar. Tidak bergantung pada Android supaya bisa diuji di komputer. */
final class Pemasang {
    interface Kemajuan { void maju(long sudah, long total); }

    private Pemasang() { }

    /* ---------------- Unduhan ---------------- */

    /** Mengunduh ke dst. Unduhan yang terputus dilanjutkan dari dst.part, juga setelah aplikasi ditutup. */
    static void unduh(String url, File dst, long size, String sha256, Kemajuan k) throws IOException {
        if (dst.isFile() && dst.length() == size) return;
        File part = new File(dst.getPath() + ".part");
        int gagal = 0;
        while (part.length() < size) {
            long from = part.length();
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                c.setRequestProperty("Accept-Encoding", "identity");
                if (from > 0) c.setRequestProperty("Range", "bytes=" + from + "-");
                int code = c.getResponseCode();
                if (code == 200) from = 0; // server tidak bisa melanjutkan, ulang dari awal
                else if (code != 206) throw new IOException("server menjawab " + code);
                try (InputStream in = c.getInputStream(); RandomAccessFile o = new RandomAccessFile(part, "rw")) {
                    o.setLength(from);
                    o.seek(from);
                    byte[] b = new byte[1 << 17];
                    int n;
                    while ((n = in.read(b)) > 0) {
                        o.write(b, 0, n);
                        from += n;
                        gagal = 0;
                        k.maju(from, size);
                    }
                }
            } catch (IOException e) {
                if (Thread.currentThread().isInterrupted()) throw e;
                if (++gagal >= 8) throw new IOException("Internet terputus. Unduhan tersimpan, ketuk Coba lagi untuk melanjutkan", e);
                try { Thread.sleep(Math.min(10000, 1000L << Math.min(gagal, 3))); } catch (InterruptedException ie) { throw e; }
            } finally {
                if (c != null) c.disconnect();
            }
        }
        if (part.length() != size || !sha(part).equals(sha256)) {
            part.delete();
            throw new IOException("Berkas unduhan rusak dan sudah dihapus. Ketuk Coba lagi untuk mengunduh ulang");
        }
        if (!part.renameTo(dst)) throw new IOException("Gagal menyimpan unduhan");
    }

    static String sha(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            byte[] b = new byte[1 << 17];
            int n;
            while ((n = in.read(b)) > 0) d.update(b, 0, n);
            StringBuilder s = new StringBuilder();
            for (byte x : d.digest()) s.append(String.format("%02x", x));
            return s.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    /* ---------------- Bongkar ---------------- */

    private static final class Hitung extends FilterInputStream {
        long n;
        Hitung(InputStream in) { super(in); }
        @Override public int read() throws IOException { int r = super.read(); if (r >= 0) n++; return r; }
        @Override public int read(byte[] b, int o, int l) throws IOException { int r = super.read(b, o, l); if (r > 0) n += r; return r; }
    }

    static void izin(Path p, int mode) {
        Set<PosixFilePermission> s = EnumSet.noneOf(PosixFilePermission.class);
        PosixFilePermission[] a = {PosixFilePermission.OTHERS_EXECUTE, PosixFilePermission.OTHERS_WRITE, PosixFilePermission.OTHERS_READ,
            PosixFilePermission.GROUP_EXECUTE, PosixFilePermission.GROUP_WRITE, PosixFilePermission.GROUP_READ,
            PosixFilePermission.OWNER_EXECUTE, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_READ};
        for (int i = 0; i < 9; i++) if ((mode >> i & 1) != 0) s.add(a[i]);
        try { Files.setPosixFilePermissions(p, s); } catch (IOException | UnsupportedOperationException ignored) { }
    }

    private static String rapi(String n) {
        while (n.startsWith("./")) n = n.substring(2);
        while (n.endsWith("/")) n = n.substring(0, n.length() - 1);
        return n;
    }

    /**
     * Membongkar tar.xz ke dir. Tautan keras dijadikan tautan simbolik, karena Android melarang tautan keras dan
     * menyalinnya memboroskan sekitar 1 GB. Bila jagaRoot, berkas di root/ yang sudah ada tidak ditimpa.
     */
    static void bongkar(InputStream src, long total, File dir, boolean jagaRoot, Kemajuan k) throws IOException {
        Hitung h = new Hitung(src);
        bongkarTar(new XZCompressorInputStream(new BufferedInputStream(h, 1 << 16)), h, total, dir, jagaRoot, k);
    }

    /** Sama seperti bongkar, tetapi dari berkas dan memakai beberapa inti prosesor sekaligus. */
    static void bongkarCepat(File xz, File dir, Kemajuan k) throws IOException {
        XzParalel x = new XzParalel(xz, Math.max(1, Math.min(5, Runtime.getRuntime().availableProcessors() - 2)));
        Hitung h = new Hitung(x);
        bongkarTar(h, h, x.ukuran, dir, false, k);
    }

    /** Berkas xz terdiri dari banyak blok yang berdiri sendiri. Tiap blok dibuka di utas berbeda, lalu dibaca berurutan. */
    private static final class XzParalel extends InputStream {
        final long ukuran;
        private final java.util.concurrent.ExecutorService pool;
        private final java.util.ArrayDeque<java.util.concurrent.Future<byte[]>> antre = new java.util.ArrayDeque<>();
        private final File f;
        private final int blok, muat;
        private int next, pos;
        private byte[] now = new byte[0];

        XzParalel(File f, int utas) throws IOException {
            this.f = f;
            try (SeekableXZInputStream s = new SeekableXZInputStream(new SeekableFileInputStream(f))) {
                blok = s.getBlockCount();
                ukuran = s.length();
                if (s.getLargestBlockSize() > (64 << 20)) throw new IOException("blok xz terlalu besar");
            }
            muat = utas + 1;
            pool = java.util.concurrent.Executors.newFixedThreadPool(utas);
            isi();
        }
        private void isi() {
            while (next < blok && antre.size() < muat) {
                final int i = next++;
                antre.add(pool.submit(() -> {
                    try (SeekableXZInputStream s = new SeekableXZInputStream(new SeekableFileInputStream(f))) {
                        s.seekToBlock(i);
                        byte[] b = new byte[(int) s.getBlockSize(i)];
                        int n = 0, r;
                        while (n < b.length && (r = s.read(b, n, b.length - n)) > 0) n += r;
                        if (n < b.length) throw new IOException("blok " + i + " terpotong");
                        return b;
                    }
                }));
            }
        }
        private boolean siap() throws IOException {
            while (pos >= now.length) {
                java.util.concurrent.Future<byte[]> a = antre.poll();
                if (a == null) return false;
                try { now = a.get(); } catch (Exception e) { throw new IOException("Isi Linux gagal dibuka", e); }
                pos = 0;
                isi();
            }
            return true;
        }
        @Override public int read() throws IOException { return siap() ? now[pos++] & 0xff : -1; }
        @Override public int read(byte[] b, int o, int l) throws IOException {
            if (l == 0) return 0;
            if (!siap()) return -1;
            int n = Math.min(l, now.length - pos);
            System.arraycopy(now, pos, b, o, n);
            pos += n;
            return n;
        }
        @Override public void close() { pool.shutdownNow(); }
    }

    private static void bongkarTar(InputStream isi, Hitung h, long total, File dir, boolean jagaRoot, Kemajuan k) throws IOException {
        long tick = 0;
        byte[] buf = new byte[1 << 16];
        try (TarArchiveInputStream tin = new TarArchiveInputStream(isi)) {
            TarArchiveEntry e;
            while ((e = tin.getNextTarEntry()) != null) {
                String name = rapi(e.getName());
                if (name.isEmpty() || name.equals(".") || name.startsWith("/") || name.equals("..") || name.startsWith("../") || name.contains("/../") || name.endsWith("/..")) continue;
                Path p = new File(dir, name).toPath();
                int mode = e.getMode();
                if (e.isDirectory()) {
                    if (!Files.isDirectory(p)) { Files.deleteIfExists(p); Files.createDirectories(p); }
                    izin(p, mode | 0700);
                } else {
                    if (jagaRoot && name.startsWith("root/") && Files.exists(p, LinkOption.NOFOLLOW_LINKS)) continue;
                    if (p.getParent() != null && !Files.isDirectory(p.getParent())) Files.createDirectories(p.getParent());
                    if (e.isSymbolicLink()) {
                        Files.deleteIfExists(p);
                        Files.createSymbolicLink(p, Paths.get(e.getLinkName()));
                    } else if (e.isLink()) {
                        String t = rapi(e.getLinkName());
                        Files.deleteIfExists(p);
                        Files.createSymbolicLink(p, relatif(name, t));
                    } else if (e.isFile()) {
                        // Tulis ke berkas baru lalu ganti nama, supaya skrip yang sedang jalan tidak berubah di tengah
                        Path tmp = p.resolveSibling(".mhyos-baru");
                        try (FileOutputStream o = new FileOutputStream(tmp.toFile())) {
                            int n;
                            while ((n = tin.read(buf)) > 0) o.write(buf, 0, n);
                        }
                        izin(tmp, mode | 0600);
                        if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) hapus(p.toFile());
                        Files.move(tmp, p, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    }
                }
                long now = System.currentTimeMillis();
                if (now - tick > 300) { tick = now; k.maju(h.n, total); }
            }
        }
    }

    private static Path relatif(String dari, String ke) {
        Path a = Paths.get("/" + dari).getParent(), b = Paths.get("/" + ke);
        return a.relativize(b);
    }

    /* ---------------- Berkas pengguna dan kebersihan ---------------- */

    /** Memindahkan isi lama ke tujuan. Berkas lama menang, folder digabung. */
    static void gabung(File lama, File baru) throws IOException {
        File[] isi = lama.listFiles();
        if (isi == null) return;
        if (!Files.isDirectory(baru.toPath())) Files.createDirectories(baru.toPath());
        for (File f : isi) {
            File t = new File(baru, f.getName());
            boolean fd = Files.isDirectory(f.toPath(), LinkOption.NOFOLLOW_LINKS), td = Files.isDirectory(t.toPath(), LinkOption.NOFOLLOW_LINKS);
            if (fd && td) { gabung(f, t); continue; }
            if (td) hapus(t);
            Files.move(f.toPath(), t.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        hapus(lama);
    }

    static void hapus(File f) {
        if (f == null) return;
        Path p = f.toPath();
        if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) return;
        if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) {
            izin(p, 0700);
            File[] kids = f.listFiles();
            if (kids != null) for (File x : kids) hapus(x);
        }
        try { Files.deleteIfExists(p); } catch (IOException ignored) { }
    }

    /** Pemasangan lama menyalin satu driver layar puluhan kali. Sisakan satu, lainnya jadi tautan. */
    static long hematDriver(File root) {
        File d = new File(root, "usr/lib/aarch64-linux-gnu/dri"), inti = new File(d, "swrast_dri.so");
        long hemat = 0;
        File[] a = d.listFiles();
        if (a == null || !inti.isFile() || Files.isSymbolicLink(inti.toPath())) return 0;
        for (File f : a) {
            if (f.equals(inti) || !f.getName().endsWith("_dri.so") || Files.isSymbolicLink(f.toPath()) || f.length() != inti.length()) continue;
            long n = f.length();
            if (f.delete()) hemat += n;
        }
        return hemat;
    }
}
