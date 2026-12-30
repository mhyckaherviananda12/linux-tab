package app.linuxtab;

import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Menguji Pemasang di komputer. Argumen folder kerja, tar.xz dasar, tar.xz lapisan. */
public class UjiPemasang {
    static int gagal;
    static void cek(boolean b, String m) { System.out.println((b ? "LULUS " : "GAGAL ") + m); if (!b) gagal++; }
    static String baca(File f) throws IOException { return new String(Files.readAllBytes(f.toPath())); }
    public static void main(String[] a) throws Exception {
        File w = new File(a[0]), src = new File(a[1]), lap = new File(a[2]);
        byte[] data = Files.readAllBytes(src.toPath());
        AtomicInteger req = new AtomicInteger(); StringBuilder ranges = new StringBuilder();
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        s.createContext("/r", x -> {
            int n = req.incrementAndGet(), from = 0;
            String r = x.getRequestHeaders().getFirst("Range");
            if (r != null) { from = Integer.parseInt(r.replaceAll("\\D+", " ").trim().split(" ")[0]); ranges.append(from).append(' '); }
            x.sendResponseHeaders(r == null ? 200 : 206, data.length - from);
            OutputStream o = x.getResponseBody();
            int k = n <= 2 ? Math.min(data.length / 3, data.length - from) : data.length - from; // dua sambungan pertama putus di tengah
            o.write(data, from, k); o.flush();
            if (k < data.length - from) { x.close(); return; }
            o.close();
        });
        s.start();
        String url = "http://127.0.0.1:" + s.getAddress().getPort() + "/r", sha = Pemasang.sha(src);
        File d = new File(w, "rootfs.tar.xz"); long[] last = new long[1];
        Pemasang.unduh(url, d, data.length, sha, (n, t) -> last[0] = n);
        cek(d.length() == data.length && Pemasang.sha(d).equals(sha), "unduhan putus dua kali lalu dilanjutkan, mulai lagi dari " + ranges);
        cek(!ranges.toString().isEmpty() && last[0] == data.length, "kemajuan sampai akhir");
        File d2 = new File(w, "rusak"); boolean lempar = false;
        try { Pemasang.unduh(url, d2, data.length, "00", (n, t) -> { }); } catch (IOException e) { lempar = e.getMessage().contains("rusak"); }
        cek(lempar && !d2.exists() && !new File(w, "rusak.part").exists(), "unduhan rusak ditolak dan dihapus");
        s.stop(0);

        File r = new File(w, "rootfs");
        r.mkdirs();
        try (InputStream in = new FileInputStream(d)) { Pemasang.bongkar(in, d.length(), r, false, (n, t) -> { }); }
        cek(baca(new File(r, "usr/bin/halo")).equals("halo\n") && new File(r, "usr/bin/halo").canExecute(), "berkas dan izin");
        Path l = new File(r, "usr/lib/dri/b.so").toPath();
        cek(Files.isSymbolicLink(l) && baca(l.toFile()).equals("inti\n"), "tautan keras jadi tautan simbolik " + Files.readSymbolicLink(l));
        Path l2 = new File(r, "usr/bin/jauh").toPath();
        cek(Files.isSymbolicLink(l2) && baca(l2.toFile()).equals("inti\n"), "tautan keras beda folder " + Files.readSymbolicLink(l2));
        cek(!new File(w, "nakal").exists(), "nama yang keluar folder ditolak");
        cek(baca(new File(r, "root/.setelan")).equals("bawaan\n"), "setelan bawaan");

        // Pengguna menyimpan berkas, lalu Linux dasar diganti
        Files.write(new File(r, "root/tugas.txt").toPath(), "punyaku".getBytes());
        Files.write(new File(r, "root/.setelan").toPath(), "ubahanku".getBytes());
        new File(r, "root/Arduino/a").mkdirs(); Files.write(new File(r, "root/Arduino/a/a.ino").toPath(), "x".getBytes());
        File rumah = new File(w, "rumah"); new File(r, "root").renameTo(rumah);
        Pemasang.hapus(r); cek(!r.exists(), "Linux lama terhapus"); r.mkdirs();
        try (InputStream in = new FileInputStream(d)) { Pemasang.bongkar(in, d.length(), r, false, (n, t) -> { }); }
        Pemasang.gabung(rumah, new File(r, "root"));
        cek(baca(new File(r, "root/tugas.txt")).equals("punyaku") && baca(new File(r, "root/.setelan")).equals("ubahanku") && new File(r, "root/Arduino/a/a.ino").exists() && new File(r, "root/Arduino/bawaan.txt").exists() && !rumah.exists(), "berkas pengguna kembali setelah Linux diganti");
        try (InputStream in = new FileInputStream(lap)) { Pemasang.bongkar(in, 1, r, true, (n, t) -> { }); }
        cek(baca(new File(r, "usr/bin/halo")).equals("versi dua\n"), "lapisan memperbarui skrip");
        cek(baca(new File(r, "root/.setelan")).equals("ubahanku") && baca(new File(r, "root/.baru")).equals("baru\n"), "lapisan tidak menimpa setelan pengguna");
        File dri = new File(r, "usr/lib/aarch64-linux-gnu/dri"); dri.mkdirs();
        for (String n : new String[]{"swrast_dri.so", "x_dri.so", "y_dri.so"}) Files.write(new File(dri, n).toPath(), new byte[1000]);
        cek(Pemasang.hematDriver(r) == 2000 && new File(dri, "swrast_dri.so").exists() && Pemasang.hematDriver(r) == 0, "salinan driver dirapikan");
        File c = new File(w, "cepat"); c.mkdirs();
        Pemasang.bongkarCepat(d, c, (n, t) -> { });
        cek(baca(new File(c, "usr/bin/halo")).equals("halo\n") && Pemasang.sha(new File(c, "usr/isi")).equals(Pemasang.sha(new File(r, "usr/isi"))), "pembongkaran beberapa inti sama hasilnya");
        System.out.println("gagal=" + gagal); System.exit(gagal);
    }
}
