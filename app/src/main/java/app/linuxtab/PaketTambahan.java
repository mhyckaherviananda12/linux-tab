package app.linuxtab;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;

/** Paket besar yang tidak ikut di APK maupun Linux dasar, misalnya core dan compiler ESP32. Diunduh sekali, bisa dihapus lagi. */
final class PaketTambahan {
    private static PaketTambahan self;
    private final Context ctx;
    private final File base, rootfs;
    private final SharedPreferences pref;
    private volatile String aktif = "", pesan = "", galat = "", galatId = "";
    private volatile int persen;

    static synchronized PaketTambahan get(Context c) {
        if (self == null) self = new PaketTambahan(c.getApplicationContext());
        return self;
    }

    private PaketTambahan(Context c) {
        ctx = c;
        base = c.getFilesDir();
        rootfs = new File(base, "rootfs");
        pref = c.getSharedPreferences("paket", Context.MODE_PRIVATE);
    }

    private JSONArray daftar() {
        try {
            File uji = new File(base, "uji-paket.json"); // hanya untuk uji emulator pada build debug
            boolean debug = (ctx.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
            byte[] b;
            if (debug && uji.isFile()) b = Files.readAllBytes(uji.toPath());
            else try (java.io.InputStream in = ctx.getAssets().open("paket.json")) {
                java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
                byte[] k = new byte[8192];
                int n;
                while ((n = in.read(k)) > 0) o.write(k, 0, n);
                b = o.toByteArray();
            }
            return new JSONArray(new String(b, "UTF-8"));
        } catch (Exception e) { return new JSONArray(); }
    }

    private JSONObject cari(String id) {
        JSONArray a = daftar();
        for (int i = 0; i < a.length(); i++) if (id.equals(a.optJSONObject(i).optString("id"))) return a.optJSONObject(i);
        return null;
    }

    private File tanda(String id) { return new File(rootfs, ".paket-" + id); }

    private boolean terpasang(JSONObject p) {
        try { return new String(Files.readAllBytes(tanda(p.optString("id")).toPath()), "UTF-8").trim().equals(p.optString("versi")); } catch (IOException e) { return false; }
    }

    String json() {
        JSONArray o = new JSONArray(), a = daftar();
        try {
            for (int i = 0; i < a.length(); i++) {
                JSONObject p = a.getJSONObject(i), q = new JSONObject();
                String id = p.getString("id");
                q.put("id", id).put("nama", p.optString("nama")).put("ket", p.optString("ket")).put("mb", p.optLong("size") >> 20).put("besar", p.optLong("terpasang") >> 20);
                q.put("ada", terpasang(p)).put("aktif", id.equals(aktif)).put("persen", id.equals(aktif) ? persen : 0).put("pesan", id.equals(aktif) ? pesan : "").put("galat", id.equals(galatId) ? galat : "");
                o.put(q);
            }
        } catch (Exception ignored) { }
        return o.toString();
    }

    /** Dipanggil setelah desktop menyala. Hanya lewat WiFi tanpa kuota, dan tidak mengulang paket yang pernah dihapus pengguna. */
    void otomatis() {
        ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkCapabilities c = null;
        try { c = cm.getNetworkCapabilities(cm.getActiveNetwork()); } catch (Exception ignored) { }
        if (c == null || !c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) return;
        JSONArray a = daftar();
        for (int i = 0; i < a.length(); i++) {
            JSONObject p = a.optJSONObject(i);
            if (p.optBoolean("otomatis") && !terpasang(p) && !pref.getBoolean("tolak-" + p.optString("id"), false)) { pasang(p.optString("id")); return; }
        }
    }

    synchronized void pasang(final String id) {
        if (!aktif.isEmpty() || !rootfs.isDirectory()) return;
        final JSONObject p = cari(id);
        if (p == null) return;
        aktif = id;
        persen = 0;
        pesan = "Bersiap";
        galat = galatId = "";
        pref.edit().remove("tolak-" + id).apply();
        Thread t = new Thread(() -> {
            try {
                String butuh = p.optString("butuh");
                if (!butuh.isEmpty()) {
                    JSONObject q = cari(butuh);
                    if (q != null && !terpasang(q)) satu(q, p.optString("nama"));
                }
                satu(p, p.optString("nama"));
                kabar(p.optString("nama") + " siap dipakai");
            } catch (Throwable e) {
                galat = String.valueOf(e.getMessage() != null ? e.getMessage() : e);
                galatId = id;
                kabar(p.optString("nama") + " belum terpasang. " + galat);
            } finally { aktif = ""; }
        }, "paket-" + id);
        t.start();
    }

    private void satu(JSONObject p, String nama) throws Exception {
        String id = p.getString("id");
        File f = new File(base, "paket-" + id + "-" + p.getString("versi") + ".tar.xz");
        long size = p.getLong("size"), perlu = p.optLong("terpasang") + size - f.length() - new File(f.getPath() + ".part").length() + (150L << 20), ada = base.getUsableSpace();
        if (ada < perlu) throw new IOException("Ruang tablet kurang, butuh " + (perlu >> 20) + " MB dan tersedia " + (ada >> 20) + " MB");
        Pemasang.unduh(p.getString("url"), f, size, p.getString("sha256"), (n, t) -> {
            persen = (int) (n * 80 / t);
            pesan = "Mengunduh " + (n >> 20) + " dari " + (t >> 20) + " MB";
        });
        pesan = "Memasang";
        bersihkan(p);
        Pemasang.bongkarCepat(f, rootfs, (n, t) -> persen = (int) (80 + n * 19 / Math.max(1, t)));
        try (FileOutputStream o = new FileOutputStream(tanda(id))) { o.write(p.getString("versi").getBytes("UTF-8")); }
        f.delete();
        persen = 100;
    }

    private void bersihkan(JSONObject p) {
        tanda(p.optString("id")).delete();
        JSONArray h = p.optJSONArray("folder");
        for (int i = 0; h != null && i < h.length(); i++) {
            String n = h.optString(i);
            if (n.length() > 4 && !n.contains("..") && !n.startsWith("/")) Pemasang.hapus(new File(rootfs, n));
        }
    }

    synchronized void hapus(String id) {
        JSONObject p = cari(id);
        if (p == null || !aktif.isEmpty()) return;
        pref.edit().putBoolean("tolak-" + id, true).apply();
        JSONArray a = daftar();
        for (int i = 0; i < a.length(); i++) if (id.equals(a.optJSONObject(i).optString("butuh"))) bersihkan(a.optJSONObject(i));
        bersihkan(p);
    }

    interface Pendengar { void kabar(String teks); }
    volatile Pendengar pendengar;
    private void kabar(String t) { Pendengar l = pendengar; if (l != null) l.kabar(t); }
}
