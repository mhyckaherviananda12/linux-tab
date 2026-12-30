package app.linuxtab;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Size;
import android.view.Surface;
import android.view.WindowManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.Collections;

/**
 * Jembatan kamera. Android membuka kamera tablet lewat Camera2, lalu mengirim gambarnya sebagai aliran MJPEG di
 * http://127.0.0.1:8090/video?cam=front|back|external&w=640&h=480. Di Linux, OpenCV cv2.VideoCapture(0) diarahkan ke
 * aliran ini, pustaka mhyos-v4l2 menampilkannya sebagai /dev/video0, /dev/video1, dan /dev/video2 (webcam USB)
 * untuk Chromium dan aplikasi Linux lain, dan aplikasi Kamera MhyOs memakainya untuk memotret.
 */
public final class CameraBridge {
    public static final int PORT = 8090;
    private static CameraBridge inst;

    public interface Listener {
        void needPermission();
        void onCameraMessage(String msg);
    }

    private final Context ctx;
    private final CameraManager cm;
    private Listener listener;
    private HandlerThread thread;
    private Handler bg;

    private volatile CameraDevice device;
    private volatile CameraCaptureSession session;
    private ImageReader reader;
    private String openId;
    private int openW, openH;
    private int clients;
    private long lastClientGone;

    private final Object frameLock = new Object();
    private byte[] frame;
    private long frameNo;
    private volatile String lastError = "";

    public static synchronized CameraBridge get(Context c) {
        if (inst == null) inst = new CameraBridge(c.getApplicationContext());
        return inst;
    }

    private CameraBridge(Context c) {
        ctx = c;
        cm = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
    }

    public void setListener(Listener l) { listener = l; }

    private boolean started;

    public synchronized void start() {
        if (started) return;
        started = true;
        thread = new HandlerThread("kamera");
        thread.start();
        bg = new Handler(thread.getLooper());
        new Thread(this::serverLoop, "kamera-server").start();
        // Beri tahu saat webcam USB dicolok atau dicabut (hanya bila Android mendukung kamera eksternal)
        try {
            cm.registerAvailabilityCallback(new CameraManager.AvailabilityCallback() {
                @Override public void onCameraAvailable(String id) {
                    if (isExternal(id) && knownExternal.add(id)) {
                        Listener l = listener;
                        if (l != null) l.onCameraMessage("Webcam USB terdeteksi. Pakai sebagai kamera ketiga di aplikasi Linux.");
                    }
                }
                @Override public void onCameraUnavailable(String id) { }
            }, bg);
        } catch (Exception ignored) { }
        // Tutup kamera bila tidak ada yang menonton selama 3 detik
        new Thread(() -> {
            while (true) {
                try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
                synchronized (CameraBridge.this) {
                    if (clients == 0 && device != null && System.currentTimeMillis() - lastClientGone > 3000) closeCamera();
                }
            }
        }, "kamera-tutup").start();
    }

    private final java.util.Set<String> knownExternal = java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    private boolean isExternal(String id) {
        try {
            Integer f = cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
            return f != null && f == CameraCharacteristics.LENS_FACING_EXTERNAL;
        } catch (Exception e) {
            return false;
        }
    }

    private static String facingName(Integer f) {
        if (f == null) return "back";
        if (f == CameraCharacteristics.LENS_FACING_FRONT) return "front";
        if (f == CameraCharacteristics.LENS_FACING_EXTERNAL) return "external";
        return "back";
    }

    public synchronized String statusJson() {
        try {
            JSONObject o = new JSONObject();
            boolean ext = false;
            try { for (String id : cm.getCameraIdList()) if (isExternal(id)) ext = true; } catch (Exception ignored) { }
            o.put("external", ext);
            o.put("open", device != null);
            o.put("camera", openId == null ? "" : openId);
            o.put("size", openW + "x" + openH);
            o.put("clients", clients);
            o.put("error", lastError);
            return o.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    private boolean hasPermission() {
        return ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    /* ---------------- Kamera ---------------- */

    private String pickCamera(String cam) throws CameraAccessException {
        String any = null;
        for (String id : cm.getCameraIdList()) {
            Integer f = cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
            if (any == null) any = id;
            if (facingName(f).equals(cam)) return id;
        }
        // Webcam USB tidak boleh diganti diam-diam dengan kamera tablet
        return "external".equals(cam) ? null : any;
    }

    private Size pickSize(String id, int w, int h) throws CameraAccessException {
        StreamConfigurationMap m = cm.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        Size[] sizes = m == null ? null : m.getOutputSizes(ImageFormat.YUV_420_888);
        if (sizes == null || sizes.length == 0) return new Size(640, 480);
        Size best = sizes[0];
        long bestScore = Long.MAX_VALUE;
        for (Size s : sizes) {
            // Ukuran kamera dalam posisi sensor (mendatar), bandingkan juga dengan orientasi terbalik
            long a = Math.abs((long) s.getWidth() * s.getHeight() - (long) w * h);
            double ar = Math.abs((double) s.getWidth() / s.getHeight() - (double) Math.max(w, h) / Math.min(w, h));
            long score = a + (long) (ar * 2_000_000);
            if (score < bestScore) { bestScore = score; best = s; }
        }
        return best;
    }

    private synchronized void ensureCamera(String cam, int w, int h) throws Exception {
        if (!hasPermission()) {
            Listener l = listener;
            if (l != null) l.needPermission();
            throw new IOException("Izin kamera belum diberikan. Izinkan di layar tablet lalu coba lagi.");
        }
        String id = pickCamera(cam);
        if (id == null) throw new IOException("external".equals(cam) ? "Webcam USB tidak terdeteksi oleh Android" : "Tablet tidak punya kamera");
        Size s = pickSize(id, w, h);
        if (device != null && id.equals(openId) && s.getWidth() == openW && s.getHeight() == openH) return;
        closeCamera();
        openId = id;
        openW = s.getWidth();
        openH = s.getHeight();
        final CameraCharacteristics ch = cm.getCameraCharacteristics(id);
        final boolean isFront = Integer.valueOf(CameraCharacteristics.LENS_FACING_FRONT).equals(ch.get(CameraCharacteristics.LENS_FACING));
        final int sensor = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) == null ? 0 : ch.get(CameraCharacteristics.SENSOR_ORIENTATION);

        reader = ImageReader.newInstance(openW, openH, ImageFormat.YUV_420_888, 3);
        reader.setOnImageAvailableListener(r -> {
            Image img = null;
            try {
                img = r.acquireLatestImage();
                if (img == null) return;
                byte[] nv21 = toNv21(img);
                int iw = img.getWidth(), ih = img.getHeight();
                img.close();
                img = null;
                int rot = rotation(sensor, isFront);
                if (rot != 0) {
                    nv21 = rotateNv21(nv21, iw, ih, rot);
                    if (rot != 180) { int t = iw; iw = ih; ih = t; }
                }
                ByteArrayOutputStream bo = new ByteArrayOutputStream(iw * ih / 4);
                new YuvImage(nv21, ImageFormat.NV21, iw, ih, null).compressToJpeg(new Rect(0, 0, iw, ih), 70, bo);
                synchronized (frameLock) {
                    frame = bo.toByteArray();
                    frameNo++;
                    frameLock.notifyAll();
                }
            } catch (Exception e) {
                lastError = String.valueOf(e);
            } finally {
                if (img != null) img.close();
            }
        }, bg);

        final Object wait = new Object();
        final boolean[] done = {false};
        cm.openCamera(id, new CameraDevice.StateCallback() {
            @Override public void onOpened(CameraDevice d) {
                device = d;
                try {
                    final Surface surf = reader.getSurface();
                    d.createCaptureSession(Collections.singletonList(surf), new CameraCaptureSession.StateCallback() {
                        @Override public void onConfigured(CameraCaptureSession s) {
                            session = s;
                            try {
                                CaptureRequest.Builder b = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                                b.addTarget(surf);
                                b.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
                                b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO);
                                // Kunci di sekitar 30 gambar per detik, supaya di ruangan redup tidak turun ke 10 sampai 15
                                android.util.Range<Integer>[] rs = ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
                                android.util.Range<Integer> best = null;
                                if (rs != null) for (android.util.Range<Integer> r : rs) {
                                    if (r.getUpper() != 30) continue;
                                    if (best == null || r.getLower() > best.getLower()) best = r;
                                }
                                if (best != null) b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, best);
                                s.setRepeatingRequest(b.build(), null, bg);
                            } catch (Exception e) {
                                lastError = String.valueOf(e);
                            }
                            synchronized (wait) { done[0] = true; wait.notifyAll(); }
                        }
                        @Override public void onConfigureFailed(CameraCaptureSession s) {
                            lastError = "Sesi kamera gagal dibuat";
                            synchronized (wait) { done[0] = true; wait.notifyAll(); }
                        }
                    }, bg);
                } catch (Exception e) {
                    lastError = String.valueOf(e);
                    synchronized (wait) { done[0] = true; wait.notifyAll(); }
                }
            }
            @Override public void onDisconnected(CameraDevice d) { d.close(); if (device == d) device = null; }
            @Override public void onError(CameraDevice d, int e) {
                lastError = "Kamera error " + e;
                d.close();
                if (device == d) device = null;
                synchronized (wait) { done[0] = true; wait.notifyAll(); }
            }
        }, bg);
        // Tunggu kamera siap tanpa memegang kunci objek ini terlalu lama
        long t0 = System.currentTimeMillis();
        synchronized (wait) {
            while (!done[0] && System.currentTimeMillis() - t0 < 5000) wait.wait(200);
        }
        Listener l = listener;
        if (l != null) l.onCameraMessage("Kamera " + (isFront ? "depan" : "belakang") + " dipakai MhyOs");
    }

    private int rotation(int sensor, boolean front) {
        int devDeg = 0;
        try {
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            int r = wm.getDefaultDisplay().getRotation();
            devDeg = r == Surface.ROTATION_90 ? 90 : r == Surface.ROTATION_180 ? 180 : r == Surface.ROTATION_270 ? 270 : 0;
        } catch (Exception ignored) { }
        return front ? (sensor + devDeg) % 360 : (sensor - devDeg + 360) % 360;
    }

    private synchronized void closeCamera() {
        try { if (session != null) session.close(); } catch (Exception ignored) { }
        session = null;
        try { if (device != null) device.close(); } catch (Exception ignored) { }
        device = null;
        try { if (reader != null) reader.close(); } catch (Exception ignored) { }
        reader = null;
        openId = null;
        synchronized (frameLock) { frame = null; }
    }

    /** YUV_420_888 ke NV21, memperhitungkan rowStride dan pixelStride. */
    private static byte[] toNv21(Image img) {
        int w = img.getWidth(), h = img.getHeight();
        byte[] out = new byte[w * h * 3 / 2];
        Image.Plane[] p = img.getPlanes();
        ByteBuffer y = p[0].getBuffer();
        int ys = p[0].getRowStride();
        int pos = 0;
        for (int r = 0; r < h; r++) {
            y.position(r * ys);
            y.get(out, pos, w);
            pos += w;
        }
        ByteBuffer u = p[1].getBuffer(), v = p[2].getBuffer();
        int rs = p[1].getRowStride(), ps = p[1].getPixelStride();
        int rsv = p[2].getRowStride(), psv = p[2].getPixelStride();
        // Salin per baris dulu, jauh lebih cepat daripada mengambil tiap byte dari buffer kamera
        int cw = w / 2;
        byte[] ur = new byte[(cw - 1) * ps + 1], vr = new byte[(cw - 1) * psv + 1];
        for (int r = 0; r < h / 2; r++) {
            u.position(r * rs); u.get(ur, 0, ur.length);
            v.position(r * rsv); v.get(vr, 0, vr.length);
            for (int c = 0, a = 0, b = 0; c < cw; c++, a += psv, b += ps) {
                out[pos++] = vr[a];
                out[pos++] = ur[b];
            }
        }
        return out;
    }

    private static byte[] rotateNv21(byte[] in, int w, int h, int deg) {
        byte[] out = new byte[in.length];
        int frame = w * h;
        if (deg == 90) {
            int i = 0;
            for (int x = 0; x < w; x++) for (int y = h - 1; y >= 0; y--) out[i++] = in[y * w + x];
            i = frame;
            for (int x = 0; x < w; x += 2) for (int y = h / 2 - 1; y >= 0; y--) {
                out[i++] = in[frame + y * w + x];
                out[i++] = in[frame + y * w + x + 1];
            }
        } else if (deg == 180) {
            for (int i = 0; i < frame; i++) out[i] = in[frame - 1 - i];
            for (int i = 0; i < frame / 2; i += 2) {
                out[frame + i] = in[frame + frame / 2 - 2 - i];
                out[frame + i + 1] = in[frame + frame / 2 - 1 - i];
            }
        } else if (deg == 270) {
            int i = 0;
            for (int x = w - 1; x >= 0; x--) for (int y = 0; y < h; y++) out[i++] = in[y * w + x];
            i = frame;
            for (int x = w - 2; x >= 0; x -= 2) for (int y = 0; y < h / 2; y++) {
                out[i++] = in[frame + y * w + x];
                out[i++] = in[frame + y * w + x + 1];
            }
        } else {
            return in;
        }
        return out;
    }

    /* ---------------- Server HTTP MJPEG ---------------- */

    private void serverLoop() {
        while (true) {
            try (ServerSocket ss = new ServerSocket(PORT, 16, InetAddress.getByName("127.0.0.1"))) {
                while (true) {
                    Socket s = ss.accept();
                    new Thread(() -> handle(s), "kamera-klien").start();
                }
            } catch (IOException e) {
                lastError = String.valueOf(e);
                try { Thread.sleep(2000); } catch (InterruptedException ie) { return; }
            }
        }
    }

    private static String param(String q, String k, String def) {
        if (q == null) return def;
        for (String kv : q.split("&")) {
            int i = kv.indexOf('=');
            if (i > 0 && kv.substring(0, i).equals(k)) return kv.substring(i + 1);
        }
        return def;
    }

    private void handle(Socket s) {
        boolean counted = false;
        try (Socket sock = s) {
            sock.setTcpNoDelay(true);
            BufferedReader in = new BufferedReader(new InputStreamReader(sock.getInputStream()));
            String line = in.readLine();
            if (line == null) return;
            while (true) { String h = in.readLine(); if (h == null || h.isEmpty()) break; }
            String[] parts = line.split(" ");
            String target = parts.length > 1 ? parts[1] : "/";
            String path = target, query = null;
            int qi = target.indexOf('?');
            if (qi >= 0) { path = target.substring(0, qi); query = target.substring(qi + 1); }
            OutputStream out = sock.getOutputStream();

            if (path.equals("/info")) {
                JSONArray arr = new JSONArray();
                for (String id : cm.getCameraIdList()) {
                    Integer f = cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
                    arr.put(new JSONObject().put("id", id).put("facing", facingName(f)));
                }
                byte[] b = new JSONObject().put("cameras", arr).put("status", new JSONObject(statusJson())).toString().getBytes("UTF-8");
                out.write(("HTTP/1.0 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + b.length + "\r\n\r\n").getBytes());
                out.write(b);
                return;
            }
            String camq = param(query, "cam", "front");
            final String cam = camq.equals("back") || camq.equals("external") ? camq : "front";
            int w = Integer.parseInt(param(query, "w", "640"));
            int h = Integer.parseInt(param(query, "h", "480"));
            synchronized (this) { clients++; }
            counted = true;
            try {
                ensureCamera(cam, w, h);
            } catch (Exception e) {
                byte[] b = String.valueOf(e.getMessage()).getBytes("UTF-8");
                out.write(("HTTP/1.0 503 Service Unavailable\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: " + b.length + "\r\n\r\n").getBytes());
                out.write(b);
                return;
            }
            if (path.equals("/snapshot")) {
                byte[] f = nextFrame(0, 4000);
                if (f == null) throw new IOException("tidak ada gambar");
                out.write(("HTTP/1.0 200 OK\r\nContent-Type: image/jpeg\r\nContent-Length: " + f.length + "\r\n\r\n").getBytes());
                out.write(f);
                return;
            }
            out.write(("HTTP/1.0 200 OK\r\nCache-Control: no-cache\r\nConnection: close\r\n"
                    + "Content-Type: multipart/x-mixed-replace; boundary=mhyos\r\n\r\n").getBytes());
            long seen = 0;
            while (true) {
                byte[] f;
                long no;
                synchronized (frameLock) {
                    long t0 = System.currentTimeMillis();
                    while (frameNo == seen && System.currentTimeMillis() - t0 < 3000) frameLock.wait(500);
                    f = frame;
                    no = frameNo;
                }
                if (f == null || no == seen) {
                    synchronized (this) { if (device == null) ensureCamera(cam, w, h); }
                    continue;
                }
                seen = no;
                out.write(("--mhyos\r\nContent-Type: image/jpeg\r\nContent-Length: " + f.length + "\r\n\r\n").getBytes());
                out.write(f);
                out.write("\r\n".getBytes());
                out.flush();
            }
        } catch (Exception ignored) {
        } finally {
            if (counted) synchronized (this) { clients--; lastClientGone = System.currentTimeMillis(); }
        }
    }

    private byte[] nextFrame(long after, long timeoutMs) throws InterruptedException {
        long t0 = System.currentTimeMillis();
        synchronized (frameLock) {
            while ((frame == null || frameNo <= after) && System.currentTimeMillis() - t0 < timeoutMs) frameLock.wait(200);
            return frame;
        }
    }
}
