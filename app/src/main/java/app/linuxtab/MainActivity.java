package app.linuxtab;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentInfo;
import android.print.PrintDocumentAdapter;
import android.print.PrintManager;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Linux Tab. Isi aplikasi berupa halaman web di folder assets yang dilayani
 * lewat alamat https palsu, jadi aplikasi berjalan penuh tanpa internet.
 * Jembatan "Android" memberi halaman akses ke berkas, bagikan, cetak, getar dan papan klip.
 */
public class MainActivity extends Activity {

    private static final String HOST = "appassets.androidplatform.net";
    private static final String START_URL = "https://" + HOST + "/assets/index.html";

    private static final int REQ_OPEN = 3001;
    private static final int REQ_SAVE = 3002;
    private static final int REQ_CHOOSER = 3003;
    private static final int REQ_PERM = 3004;
    private static final long MAX_FILE = 200L * 1024 * 1024;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());

    private WebView web;
    private DesktopView desk;
    private Suara suara;
    private ValueCallback<Uri[]> chooserCallback;
    private PermissionRequest pendingPerm;

    private volatile byte[] toSave;
    private volatile String opened;      // JSON {name, mime, b64} berkas terakhir yang dibuka
    private volatile String sharedIn;    // JSON berkas yang dikirim aplikasi lain lewat VIEW atau SEND

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Bisa diperiksa lewat DevTools hanya pada build debug (dipakai uji emulator)
        if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            WebView.setWebContentsDebuggingEnabled(true);
        }
        web = new WebView(this);
        klip = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        klip.addPrimaryClipChangedListener(this::cekKlip);
        // Halaman tembus pandang di depan, layar Linux digambar GPU di belakangnya
        web.setBackgroundColor(0);
        desk = new DesktopView(this, new DesktopView.Events() {
            @Override public void connected(int w, int h) {
                js("onLayar('sambung'," + w + "," + h + ")");
                ui.postDelayed(() -> { klipWaktu = -1; cekKlip(); }, 1500);
            }
            @Override public void klip(String t) { ui.post(() -> klip.setPrimaryClip(ClipData.newPlainText(KLIP_LINUX, t))); }
            @Override public String mintaKlip() {
                try {
                    ClipData d = klip.getPrimaryClip();
                    CharSequence t = d == null || d.getItemCount() == 0 ? null : d.getItemAt(0).coerceToText(MainActivity.this);
                    return t == null ? "" : t.toString();
                } catch (Exception e) { return ""; }
            }
            @Override public void closed(String why) { js("onLayar('putus'," + org.json.JSONObject.quote(why) + ")"); }
            @Override public void cursor(int w, int h, int hx, int hy, int[] a) {
                if (w == 0 || h == 0) { js("onLayar('kursor','')"); return; }
                java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
                android.graphics.Bitmap.createBitmap(a, w, h, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, o);
                js("onLayar('kursor','data:image/png;base64," + Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP) + "'," + hx + "," + hy + ")");
            }
        });
        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        root.addView(desk, -1, -1);
        root.addView(web, -1, -1);
        setContentView(root);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setTextZoom(100);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);

        web.addJavascriptInterface(new Bridge(), "Android");
        web.addJavascriptInterface(new LinuxBridge(), "Linux");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        applyImmersive(true);

        WsBridge.start();
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        suara = Suara.mulai(LinuxRuntime.get(this).folderRun());
        PaketTambahan.get(this).pendengar = (m) -> ui.post(() -> { toast(m); callJs("window.onPaket && window.onPaket()"); });
        UsbBridge usb = UsbBridge.get(this);
        usb.setListener((m) -> ui.post(() -> toast(m)));
        usb.start();

        CameraBridge cam = CameraBridge.get(this);
        cam.setListener(new CameraBridge.Listener() {
            @Override public void needPermission() {
                ui.post(() -> {
                    if (checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                        requestPermissions(new String[]{android.Manifest.permission.CAMERA}, 42);
                });
            }
            @Override public void onCameraMessage(String m) { ui.post(() -> toast(m)); }
        });
        cam.start();

        PrintBridge pr = PrintBridge.get(this);
        pr.setListener((pdf, title) -> ui.post(() -> printPdf(pdf, title)));
        pr.start();

        // Flashdisk atau kartu SD dicolok, beri tahu dan tampilkan di MhyOs
        IntentFilter mf = new IntentFilter();
        mf.addAction(Intent.ACTION_MEDIA_MOUNTED);
        mf.addAction(Intent.ACTION_MEDIA_REMOVED);
        mf.addAction(Intent.ACTION_MEDIA_UNMOUNTED);
        mf.addDataScheme("file");
        registerReceiver(mediaReceiver, mf);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri u = request.getUrl();
                if (HOST.equals(u.getHost())) return serveAsset(u);
                return null;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request.getUrl();
                if (HOST.equals(u.getHost())) return false;
                openExternal(u.toString());
                return true;
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (chooserCallback != null) chooserCallback.onReceiveValue(null);
                chooserCallback = callback;
                try {
                    Intent i = params.createIntent();
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    if (params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                    startActivityForResult(i, REQ_CHOOSER);
                } catch (ActivityNotFoundException e) {
                    chooserCallback = null;
                    return false;
                }
                return true;
            }

            // Kamera atau mikrofon untuk getUserMedia. Izin Android diminta dulu bila perlu.
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                List<String> need = new ArrayList<>();
                for (String r : request.getResources()) {
                    if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r)) need.add(android.Manifest.permission.CAMERA);
                    if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r)) need.add(android.Manifest.permission.RECORD_AUDIO);
                }
                List<String> missing = new ArrayList<>();
                for (String p : need) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) missing.add(p);
                if (missing.isEmpty()) { request.grant(request.getResources()); return; }
                pendingPerm = request;
                requestPermissions(missing.toArray(new String[0]), REQ_PERM);
            }
        });

        handleIntent(getIntent());
        web.loadUrl(START_URL);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code != REQ_PERM || pendingPerm == null) return;
        boolean ok = true;
        for (int r : results) ok &= r == PackageManager.PERMISSION_GRANTED;
        if (ok) pendingPerm.grant(pendingPerm.getResources()); else pendingPerm.deny();
        pendingPerm = null;
    }

    /* ---------------- Penyajian assets ---------------- */

    private WebResourceResponse serveAsset(Uri uri) {
        String path = uri.getPath();
        Map<String, String> headers = new HashMap<>();
        headers.put("Access-Control-Allow-Origin", "*");
        headers.put("Cache-Control", "no-cache");
        if (path == null || !path.startsWith("/assets/") || path.contains("..")) {
            return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", headers, new ByteArrayInputStream(new byte[0]));
        }
        String rel = path.substring("/assets/".length());
        try {
            InputStream in = getAssets().open(rel);
            return new WebResourceResponse(mimeFor(rel), "UTF-8", 200, "OK", headers, in);
        } catch (IOException e) {
            return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", headers, new ByteArrayInputStream(new byte[0]));
        }
    }

    private static String mimeFor(String name) {
        String n = name.toLowerCase();
        if (n.endsWith(".html")) return "text/html";
        if (n.endsWith(".js") || n.endsWith(".mjs")) return "text/javascript";
        if (n.endsWith(".css")) return "text/css";
        if (n.endsWith(".json")) return "application/json";
        if (n.endsWith(".svg")) return "image/svg+xml";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".gif")) return "image/gif";
        if (n.endsWith(".woff2")) return "font/woff2";
        if (n.endsWith(".woff")) return "font/woff";
        if (n.endsWith(".ttf")) return "font/ttf";
        if (n.endsWith(".mp3")) return "audio/mpeg";
        if (n.endsWith(".ogg")) return "audio/ogg";
        if (n.endsWith(".wav")) return "audio/wav";
        if (n.endsWith(".mp4")) return "video/mp4";
        if (n.endsWith(".wasm")) return "application/wasm";
        return "application/octet-stream";
    }

    /* ---------------- Berkas ---------------- */

    /** Berkas yang dibuka atau dibagikan dari aplikasi Android lain. Lokasinya diberikan ke halaman setelah desktop siap. */
    private final java.util.ArrayDeque<String> antreBuka = new java.util.ArrayDeque<>();

    private void handleIntent(Intent intent) {
        if (intent == null) return;
        String a = intent.getAction();
        final List<Uri> l = new ArrayList<>();
        if (Intent.ACTION_VIEW.equals(a) || Intent.ACTION_EDIT.equals(a)) { if (intent.getData() != null) l.add(intent.getData()); }
        else if (Intent.ACTION_SEND.equals(a)) { Uri u = intent.getParcelableExtra(Intent.EXTRA_STREAM); if (u != null) l.add(u); }
        else if (Intent.ACTION_SEND_MULTIPLE.equals(a)) { List<Uri> m = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM); if (m != null) l.addAll(m); }
        if (l.isEmpty()) return;
        intent.setAction(Intent.ACTION_MAIN); // supaya tidak dibuka dua kali bila aktivitas dibuat ulang
        io.execute(() -> {
            for (Uri u : l) {
                String p = lokasiLinux(u);
                if (p == null) { ui.post(() -> toast("Berkas tidak bisa dibuka")); continue; }
                synchronized (antreBuka) { antreBuka.add(p); }
            }
            ui.post(() -> callJs("window.onBuka && window.onBuka()"));
        });
    }

    /** Lokasi asli bila ada, supaya hasil suntingan tersimpan di berkas yang sama. Bila tidak, disalin ke Download/MhyOs. */
    private String lokasiLinux(Uri u) {
        String asli = null;
        if ("file".equals(u.getScheme())) asli = u.getPath();
        else try (ParcelFileDescriptor f = getContentResolver().openFileDescriptor(u, "r")) {
            if (f != null) asli = android.system.Os.readlink("/proc/self/fd/" + f.getFd());
        } catch (Exception ignored) { }
        if (asli != null) {
            asli = asli.replaceFirst("^/(?:mnt/(?:user|pass_through|runtime/[a-z]+)/\\d+|storage)/emulated/", "/storage/emulated/").replaceFirst("^/data/media/", "/storage/emulated/")
                    .replaceFirst("^/(?:sdcard|mnt/sdcard|storage/self/primary|mnt/user/\\d+/primary)/", "/storage/emulated/0/");
            if (asli.startsWith("/storage/") && new File(asli).canRead())
                return asli.startsWith("/storage/emulated/0/") ? "/sdcard/" + asli.substring(20) : asli;
        }
        File d = new File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "MhyOs");
        if (!d.isDirectory() && !d.mkdirs()) return null;
        String n = nameOf(u).replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        File t = new File(d, n);
        for (int i = 2; t.exists(); i++) {
            int k = n.lastIndexOf('.');
            t = new File(d, k > 0 ? n.substring(0, k) + " " + i + n.substring(k) : n + " " + i);
        }
        try (InputStream in = getContentResolver().openInputStream(u); OutputStream o = new java.io.FileOutputStream(t)) {
            byte[] b = new byte[1 << 16];
            int k;
            while ((k = in.read(b)) > 0) o.write(b, 0, k);
        } catch (Exception e) { t.delete(); return null; }
        return "/sdcard/Download/MhyOs/" + t.getName();
    }

    /* ---------------- Papan klip bersama Linux ---------------- */

    private static final String KLIP_LINUX = "MhyOs Linux";
    private ClipboardManager klip;
    private long klipWaktu = -1;

    /** Hanya memberi tahu Linux bahwa ada isi baru. Isinya dibaca saat ditempel, jadi Android tidak menampilkan pemberitahuan terus. */
    private void cekKlip() {
        android.content.ClipDescription d = klip.getPrimaryClipDescription();
        if (d == null || (d.getLabel() != null && KLIP_LINUX.contentEquals(d.getLabel()))) return;
        if (!d.hasMimeType("text/*") || d.getTimestamp() == klipWaktu) return;
        klipWaktu = d.getTimestamp();
        io.execute(() -> desk.kabarKlip());
    }

    @Override
    public void onWindowFocusChanged(boolean ada) {
        super.onWindowFocusChanged(ada);
        if (ada && klip != null) ui.postDelayed(this::cekKlip, 300);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && "android.hardware.usb.action.USB_DEVICE_ATTACHED".equals(intent.getAction())) {
            UsbBridge.get(this).scan();
            return;
        }
        handleIntent(intent);
    }

    private String nameOf(Uri u) {
        String name = "berkas";
        if ("file".equals(u.getScheme()) && u.getLastPathSegment() != null) return u.getLastPathSegment();
        try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null) name = n;
            }
        } catch (Exception ignored) { }
        return name;
    }

    private String readAsJson(Uri u) {
        try (InputStream in = getContentResolver().openInputStream(u)) {
            if (in == null) return null;
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > MAX_FILE) throw new IOException("berkas terlalu besar");
                bo.write(buf, 0, n);
            }
            JSONObject o = new JSONObject();
            o.put("name", nameOf(u));
            String mime = getContentResolver().getType(u);
            o.put("mime", mime == null ? "" : mime);
            o.put("b64", Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP));
            return o.toString();
        } catch (Exception e) {
            ui.post(() -> toast("Gagal membaca berkas"));
            return null;
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_CHOOSER) {
            if (chooserCallback != null) {
                Uri[] r = null;
                if (res == RESULT_OK && data != null) {
                    if (data.getClipData() != null) {
                        ClipData cd = data.getClipData();
                        r = new Uri[cd.getItemCount()];
                        for (int i = 0; i < r.length; i++) r[i] = cd.getItemAt(i).getUri();
                    } else if (data.getData() != null) {
                        r = new Uri[]{data.getData()};
                    }
                }
                chooserCallback.onReceiveValue(r);
                chooserCallback = null;
            }
            return;
        }
        if (req == REQ_OPEN) {
            if (res != RESULT_OK || data == null || data.getData() == null) { callJs("window.onAndroidOpen && window.onAndroidOpen(false)"); return; }
            final Uri u = data.getData();
            io.execute(() -> {
                opened = readAsJson(u);
                final boolean ok = opened != null;
                ui.post(() -> callJs("window.onAndroidOpen && window.onAndroidOpen(" + ok + ")"));
            });
            return;
        }
        if (req == REQ_SAVE) {
            final byte[] bytes = toSave;
            toSave = null;
            if (res != RESULT_OK || data == null || data.getData() == null || bytes == null) { callJs("window.onAndroidSave && window.onAndroidSave(false)"); return; }
            final Uri u = data.getData();
            io.execute(() -> {
                boolean ok = false;
                try (OutputStream os = getContentResolver().openOutputStream(u, "wt")) {
                    if (os != null) { os.write(bytes); ok = true; }
                } catch (Exception ignored) { }
                final boolean fin = ok;
                final String nm = JSONObject.quote(nameOf(u));
                ui.post(() -> {
                    toast(fin ? "Tersimpan" : "Gagal menyimpan");
                    callJs("window.onAndroidSave && window.onAndroidSave(" + fin + "," + nm + ")");
                });
            });
        }
    }

    /* ---------------- Lain-lain ---------------- */

    private void callJs(String code) {
        if (web != null) web.evaluateJavascript(code, null);
    }

    /** Dari utas mana pun. */
    private void js(String code) { ui.post(() -> callJs("window.onLayar && " + code)); }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private void openExternal(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            toast("Tidak ada aplikasi untuk membuka tautan");
        }
    }

    // Tombol kembali ditanyakan dulu ke halaman. Kalau halaman menjawab true, aplikasi tidak ditutup.
    @Override
    public void onBackPressed() {
        if (web == null) { super.onBackPressed(); return; }
        web.evaluateJavascript("(function(){try{return !!(window.onAndroidBack && window.onAndroidBack())}catch(e){return false}})()", v -> {
            if (!"true".equals(v)) finish();
        });
    }

    // onStop dan onStart, bukan onPause, supaya layar tetap hidup saat jendela terbagi atau ada dialog izin
    @Override protected void onStop() { desk.onPause(); super.onStop(); }
    @Override protected void onStart() { super.onStart(); if (desk != null) desk.onResume(); }

    @Override
    protected void onPause() {
        super.onPause();
        callJs("window.onAndroidPause && window.onAndroidPause()");
    }

    private final BroadcastReceiver mediaReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (Intent.ACTION_MEDIA_MOUNTED.equals(i.getAction())) toast("Penyimpanan USB tersambung. Buka dari File Explorer, bagian USB.");
            else if (Intent.ACTION_MEDIA_REMOVED.equals(i.getAction())) toast("Penyimpanan USB dilepas");
            callJs("window.onStorageChange && window.onStorageChange()");
        }
    };

    /** Daftar penyimpanan lepas-pasang (flashdisk USB, kartu SD) yang bisa dibuka dari Linux di /storage. */
    String storageJson() {
        org.json.JSONArray arr = new org.json.JSONArray();
        try {
            StorageManager sm = (StorageManager) getSystemService(Context.STORAGE_SERVICE);
            for (StorageVolume v : sm.getStorageVolumes()) {
                if (v.isPrimary() || !v.isRemovable()) continue;
                if (!Environment_MOUNTED.equals(v.getState()) && !"mounted_ro".equals(v.getState())) continue;
                String path = null;
                if (Build.VERSION.SDK_INT >= 30 && v.getDirectory() != null) path = v.getDirectory().getPath();
                else if (v.getUuid() != null) path = "/storage/" + v.getUuid();
                if (path == null) continue;
                File f = new File(path);
                JSONObject o = new JSONObject();
                o.put("name", v.getDescription(this));
                o.put("path", path);
                o.put("readable", f.canRead());
                o.put("writable", f.canWrite());
                o.put("readonly", "mounted_ro".equals(v.getState()));
                arr.put(o);
            }
        } catch (Exception ignored) { }
        return arr.toString();
    }
    private static final String Environment_MOUNTED = "mounted";

    /** Membuka dialog Cetak Android untuk PDF dari printer MhyOs di Linux. */
    private void printPdf(final File pdf, final String title) {
        try {
            PrintManager pm = (PrintManager) getSystemService(Context.PRINT_SERVICE);
            final String name = title == null || title.isEmpty() ? "Dokumen MhyOs" : title;
            PrintDocumentAdapter ad = new PrintDocumentAdapter() {
                @Override
                public void onLayout(PrintAttributes oldA, PrintAttributes newA, CancellationSignal cancel, LayoutResultCallback cb, Bundle extras) {
                    if (cancel.isCanceled()) { cb.onLayoutCancelled(); return; }
                    cb.onLayoutFinished(new PrintDocumentInfo.Builder(name.replaceAll("[^A-Za-z0-9 ._-]", "_") + ".pdf")
                            .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(), true);
                }

                @Override
                public void onWrite(PageRange[] pages, ParcelFileDescriptor dest, CancellationSignal cancel, WriteResultCallback cb) {
                    try (java.io.InputStream in = new java.io.FileInputStream(pdf);
                         java.io.OutputStream out = new java.io.FileOutputStream(dest.getFileDescriptor())) {
                        byte[] b = new byte[65536];
                        int n;
                        while ((n = in.read(b)) > 0) {
                            if (cancel.isCanceled()) { cb.onWriteCancelled(); return; }
                            out.write(b, 0, n);
                        }
                        cb.onWriteFinished(new PageRange[]{PageRange.ALL_PAGES});
                    } catch (Exception e) {
                        cb.onWriteFailed(String.valueOf(e.getMessage()));
                    }
                }

                @Override
                public void onFinish() { pdf.delete(); }
            };
            pm.print(name, ad, new PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).build());
        } catch (Exception e) {
            toast("Gagal membuka dialog cetak");
        }
    }

    @Override
    protected void onDestroy() {
        try { unregisterReceiver(mediaReceiver); } catch (Exception ignored) { }
        io.shutdown();
        if (desk != null) desk.disconnect();
        if (web != null) web.destroy();
        super.onDestroy();
    }


    private void applyImmersive(boolean on) {
        View d = getWindow().getDecorView();
        d.setSystemUiVisibility(on
                ? View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                  | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                : View.SYSTEM_UI_FLAG_VISIBLE);
    }

    private void askStorage() {
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE, android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 3010);
        }
    }

    /** Jembatan ke Linux di dalam proot, dipanggil halaman lewat window.Linux */
    private class LinuxBridge {
        @JavascriptInterface public String status() { return LinuxRuntime.get(MainActivity.this).statusJson(); }

        @JavascriptInterface public void layarMulai() { ui.post(() -> desk.connect()); }
        @JavascriptInterface public void layarTutup() { ui.post(() -> desk.disconnect()); }
        @JavascriptInterface public void titik(int x, int y, int mask) { desk.pointer(x, y, mask); }
        @JavascriptInterface public void tombol(int sym, boolean down) { desk.key(sym, down); }
        @JavascriptInterface public void pena(String titik) { desk.pena(titik); }
        @JavascriptInterface public boolean adaPena() { return desk.adaPena(); }

        /** Volume media tablet dalam persen. Nilai negatif hanya membaca. */
        @JavascriptInterface public int volume(int v) {
            android.media.AudioManager am = (android.media.AudioManager) getSystemService(Context.AUDIO_SERVICE);
            int max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC);
            if (v >= 0) am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, Math.round(Math.min(100, v) * max / 100f), 0);
            return Math.round(am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) * 100f / max);
        }
        /** Untuk uji, apakah isi papan klip Android sekarang berasal dari Linux dan berapa panjangnya. */
        @JavascriptInterface public String klipInfo() {
            android.content.ClipDescription d = klip.getPrimaryClipDescription();
            boolean linux = d != null && d.getLabel() != null && KLIP_LINUX.contentEquals(d.getLabel());
            ClipData c = linux ? klip.getPrimaryClip() : null;
            return linux + " " + (c == null || c.getItemCount() == 0 ? 0 : c.getItemAt(0).getText().length());
        }
        @JavascriptInterface public String suaraInfo() { return "{\"bunyi\":" + suara.bunyi + ",\"byte\":" + suara.diputar + "}"; }

        /** Berkas dari Android yang menunggu dibuka, berupa daftar lokasi di Linux. */
        @JavascriptInterface public String ambilBuka() {
            synchronized (antreBuka) {
                org.json.JSONArray a = new org.json.JSONArray(antreBuka);
                antreBuka.clear();
                return a.toString();
            }
        }

        @JavascriptInterface public String paket() { return PaketTambahan.get(MainActivity.this).json(); }
        @JavascriptInterface public void paketPasang(String id) { PaketTambahan.get(MainActivity.this).pasang(id); }
        @JavascriptInterface public void paketHapus(String id) { io.execute(() -> { PaketTambahan.get(MainActivity.this).hapus(id); ui.post(() -> callJs("window.onPaket && window.onPaket()")); }); }
        @JavascriptInterface public void paketOtomatis() { io.execute(() -> PaketTambahan.get(MainActivity.this).otomatis()); }

        @JavascriptInterface public String layarInfo() {
            return "{\"gambar\":" + desk.frames + ",\"ms\":" + (desk.frames == 0 ? 0 : desk.drawNs / 1e6 / desk.frames) + "}";
        }

        @JavascriptInterface public String log() { return LinuxRuntime.get(MainActivity.this).logTail(); }

        @JavascriptInterface public String camera() { return CameraBridge.get(MainActivity.this).statusJson(); }

        @JavascriptInterface public String usb() { return UsbBridge.get(MainActivity.this).statusJson(); }

        /** Menyimpan foto dari aplikasi Kamera MhyOs ke DCIM/MhyOs. Mengembalikan lokasinya, atau teks kosong bila gagal. */
        @JavascriptInterface public String savePhoto(String name, String b64) {
            String safe = name.replaceAll("[^A-Za-z0-9_.-]", "_");
            File[] dirs = {
                new File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DCIM), "MhyOs"),
                getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES)
            };
            byte[] data = Base64.decode(b64, Base64.DEFAULT);
            for (File d : dirs) {
                if (d == null || (!d.isDirectory() && !d.mkdirs())) continue;
                File f = new File(d, safe);
                try (java.io.FileOutputStream o = new java.io.FileOutputStream(f)) {
                    o.write(data);
                } catch (java.io.IOException e) { continue; }
                android.media.MediaScannerConnection.scanFile(MainActivity.this, new String[]{f.getPath()}, new String[]{"image/jpeg"}, null);
                return f.getPath();
            }
            return "";
        }

        @JavascriptInterface public String storage() { return storageJson(); }

        @JavascriptInterface public String printer() { return PrintBridge.get(MainActivity.this).statusJson(); }

        @JavascriptInterface public String windows() { return LinuxRuntime.get(MainActivity.this).windowsJson(); }

        @JavascriptInterface public void start(int w, int h, int dpi) {
            ui.post(() -> {
                askStorage();
                startForegroundService(new Intent(MainActivity.this, DesktopService.class));
            });
            LinuxRuntime.get(MainActivity.this).startAll(w, h, dpi);
        }

        @JavascriptInterface public void stop() {
            LinuxRuntime.get(MainActivity.this).stop();
            ui.post(() -> stopService(new Intent(MainActivity.this, DesktopService.class)));
        }

        @JavascriptInterface public void run(String cmd) {
            io.execute(() -> LinuxRuntime.get(MainActivity.this).run(cmd));
        }

        @JavascriptInterface public void reset() {
            io.execute(() -> LinuxRuntime.get(MainActivity.this).reset());
        }

        @JavascriptInterface public void keyboard(boolean show) {
            ui.post(() -> {
                InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm == null) return;
                if (show) { web.requestFocus(); imm.showSoftInput(web, InputMethodManager.SHOW_FORCED); }
                else imm.hideSoftInputFromWindow(web.getWindowToken(), 0);
            });
        }

        @JavascriptInterface public void immersive(boolean on) { ui.post(() -> applyImmersive(on)); }
    }

    /** Fungsi yang bisa dipanggil halaman lewat window.Android */
    private class Bridge {
        @JavascriptInterface public String version() {
            try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception e) { return ""; }
        }

        @JavascriptInterface public void toast(String msg) { ui.post(() -> MainActivity.this.toast(msg)); }

        /** Buka pemilih berkas Android. mimeCsv contoh "application/json,text/plain" atau "*\/*". Hasil lewat onAndroidOpen lalu takeOpened(). */
        @JavascriptInterface public void openFile(String mimeCsv) {
            ui.post(() -> {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                String[] types = (mimeCsv == null || mimeCsv.isEmpty() ? "*/*" : mimeCsv).split(",");
                i.setType(types.length == 1 ? types[0].trim() : "*/*");
                if (types.length > 1) i.putExtra(Intent.EXTRA_MIME_TYPES, types);
                try { startActivityForResult(i, REQ_OPEN); } catch (ActivityNotFoundException e) { MainActivity.this.toast("Pengelola berkas tidak ada"); }
            });
        }

        /** JSON {name, mime, b64} dari berkas yang terakhir dibuka, lalu dikosongkan. */
        @JavascriptInterface public String takeOpened() { String s = opened; opened = null; return s; }

        /** JSON berkas kiriman aplikasi lain (VIEW atau SEND), lalu dikosongkan. */
        @JavascriptInterface public String takeIncoming() { String s = sharedIn; sharedIn = null; return s; }

        /** Simpan berkas lewat dialog Android. Hasil lewat onAndroidSave(ok, nama). */
        @JavascriptInterface public void saveFile(String name, String mime, String b64) {
            try { toSave = Base64.decode(b64, Base64.DEFAULT); } catch (Exception e) { toSave = null; return; }
            ui.post(() -> {
                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType(mime == null || mime.isEmpty() ? "application/octet-stream" : mime);
                i.putExtra(Intent.EXTRA_TITLE, name);
                try { startActivityForResult(i, REQ_SAVE); } catch (ActivityNotFoundException e) { MainActivity.this.toast("Pengelola berkas tidak ada"); }
            });
        }

        /** Bagikan teks ke aplikasi lain (WhatsApp, Gmail, dan lain-lain). */
        @JavascriptInterface public void shareText(String subject, String text) {
            ui.post(() -> {
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_SUBJECT, subject);
                i.putExtra(Intent.EXTRA_TEXT, text);
                try { startActivity(Intent.createChooser(i, "Bagikan")); } catch (Exception ignored) { }
            });
        }

        @JavascriptInterface public void copyText(String text) {
            ui.post(() -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("teks", text));
            });
        }

        @JavascriptInterface public void openUrl(String url) { ui.post(() -> openExternal(url)); }

        @JavascriptInterface public void vibrate(int ms) {
            ui.post(() -> {
                Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
                if (v == null) return;
                if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(Math.max(1, ms), VibrationEffect.DEFAULT_AMPLITUDE));
            });
        }

        /** Layar tetap menyala selama on true (misalnya timer, presentasi, pemutar). */
        @JavascriptInterface public void keepScreenOn(boolean on) {
            ui.post(() -> {
                if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            });
        }

        /** Cetak halaman atau simpan sebagai PDF lewat dialog cetak Android. */
        @JavascriptInterface public void print(String jobName) {
            ui.post(() -> {
                PrintManager pm = (PrintManager) getSystemService(Context.PRINT_SERVICE);
                if (pm == null) return;
                String job = jobName == null || jobName.isEmpty() ? getString(R.string.app_name) : jobName;
                PrintDocumentAdapter ad = web.createPrintDocumentAdapter(job);
                pm.print(job, ad, new PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).build());
            });
        }

        @JavascriptInterface public void exitApp() { ui.post(MainActivity.this::finish); }
    }
}
