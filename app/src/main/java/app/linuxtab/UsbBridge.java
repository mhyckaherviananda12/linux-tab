package app.linuxtab;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbManager;
import android.os.Build;

import com.hoho.android.usbserial.driver.CdcAcmSerialDriver;
import com.hoho.android.usbserial.driver.ProbeTable;
import com.hoho.android.usbserial.driver.UsbSerialDriver;
import com.hoho.android.usbserial.driver.UsbSerialPort;
import com.hoho.android.usbserial.driver.UsbSerialProber;
import com.hoho.android.usbserial.util.SerialInputOutputManager;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Jembatan USB serial. Android memegang papan (Arduino, ESP32, CH340, CP210x, FTDI) lewat izin USB miliknya,
 * lalu meneruskan data dan sinyal DTR/RTS ke Linux lewat 127.0.0.1:7010. Di Linux, serialbridge membuat port
 * virtual /run/linuxtab/ttyUSB0 sehingga Arduino IDE, avrdude, esptool, dan pyserial bisa memakainya.
 *
 * Bingkai: 1 byte jenis, 4 byte panjang, lalu isi.
 * Android ke Linux: A terpasang (json), D dilepas, R data dari papan.
 * Linux ke Android: O port dibuka (json baud), C ditutup, W data ke papan, B baud (json), L garis (json dtr rts).
 */
public final class UsbBridge {
    public static final int PORT = 7010;
    private static final String ACTION_PERM = "app.linuxtab.USB_PERMISSION";
    private static UsbBridge inst;

    public interface Listener { void onUsbMessage(String msg); }

    private final Context ctx;
    private final UsbManager um;
    private Listener listener;
    private volatile Socket client;
    private DataOutputStream out;
    private final Object outLock = new Object();

    private UsbSerialDriver driver;
    private UsbSerialPort port;
    private SerialInputOutputManager io;
    private final Set<String> asked = new HashSet<>();
    private int baud = 9600;
    private boolean dtr = true, rts = true, wantOpen = false;
    private final ByteArrayOutputStream pending = new ByteArrayOutputStream();
    private volatile String lastError = "";
    private boolean started;

    public static synchronized UsbBridge get(Context c) {
        if (inst == null) inst = new UsbBridge(c.getApplicationContext());
        return inst;
    }

    private UsbBridge(Context c) {
        ctx = c;
        um = (UsbManager) c.getSystemService(Context.USB_SERVICE);
    }

    public void setListener(Listener l) { listener = l; }

    public synchronized void start() {
        if (started) return;
        started = true;
        IntentFilter f = new IntentFilter();
        f.addAction(ACTION_PERM);
        f.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        f.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { scan(); }
        };
        if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(r, f, Context.RECEIVER_EXPORTED);
        else ctx.registerReceiver(r, f);
        new Thread(this::serverLoop, "usb-bridge-server").start();
        new Thread(() -> {
            while (true) {
                scan();
                try { Thread.sleep(2000); } catch (InterruptedException e) { return; }
            }
        }, "usb-bridge-scan").start();
    }

    /** Status singkat untuk taskbar. */
    public synchronized String statusJson() {
        try {
            JSONObject o = new JSONObject();
            o.put("attached", driver != null);
            o.put("open", port != null);
            o.put("linux", client != null);
            if (driver != null) o.put("name", describe(driver));
            o.put("port", "/run/linuxtab/ttyUSB0");
            o.put("baud", baud);
            o.put("error", lastError);
            return o.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    private static String describe(UsbSerialDriver d) {
        String n = d.getClass().getSimpleName().replace("SerialDriver", "");
        UsbDevice dev = d.getDevice();
        String prod = Build.VERSION.SDK_INT >= 21 ? dev.getProductName() : null;
        return (prod != null && !prod.isEmpty() ? prod + " " : "") + "(" + n + String.format(", %04x:%04x)", dev.getVendorId(), dev.getProductId());
    }

    private UsbSerialProber prober() {
        ProbeTable t = UsbSerialProber.getDefaultProbeTable();
        // ESP32-S2, S3, C3, C6 dengan USB bawaan, Raspberry Pi Pico, dan beberapa klon Arduino
        t.addProduct(0x303A, 0x1001, CdcAcmSerialDriver.class);
        t.addProduct(0x303A, 0x0002, CdcAcmSerialDriver.class);
        t.addProduct(0x303A, 0x4001, CdcAcmSerialDriver.class);
        t.addProduct(0x2E8A, 0x000A, CdcAcmSerialDriver.class);
        t.addProduct(0x2E8A, 0x0005, CdcAcmSerialDriver.class);
        return new UsbSerialProber(t);
    }

    /** Mencari papan, meminta izin bila perlu, dan memberi tahu Linux. */
    public synchronized void scan() {
        try {
            List<UsbSerialDriver> ds = prober().findAllDrivers(um);
            if (ds.isEmpty()) {
                // Cadangan, perangkat apa pun yang punya antarmuka CDC ACM
                for (UsbDevice d : um.getDeviceList().values()) {
                    boolean cdc = false;
                    for (int k = 0; k < d.getInterfaceCount(); k++) {
                        int cl = d.getInterface(k).getInterfaceClass();
                        if (cl == 2 || cl == 10) cdc = true;
                    }
                    if (!cdc) continue;
                    try {
                        CdcAcmSerialDriver c = new CdcAcmSerialDriver(d);
                        if (!c.getPorts().isEmpty()) { ds.add(c); break; }
                    } catch (Exception ignored) { }
                }
            }
            if (ds.isEmpty()) {
                if (driver != null) detach();
                return;
            }
            UsbSerialDriver d = ds.get(0);
            if (driver != null && driver.getDevice().getDeviceName().equals(d.getDevice().getDeviceName())) return;
            if (driver != null) detach();
            if (!um.hasPermission(d.getDevice())) {
                String key = d.getDevice().getDeviceName();
                if (!asked.contains(key)) {
                    asked.add(key);
                    int fl = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
                    Intent i = new Intent(ACTION_PERM).setPackage(ctx.getPackageName());
                    um.requestPermission(d.getDevice(), PendingIntent.getBroadcast(ctx, 7, i, fl));
                }
                return;
            }
            driver = d;
            lastError = "";
            sendAttach();
            note("Papan USB tersambung, " + describe(d) + ". Port Linux /run/linuxtab/ttyUSB0");
            if (wantOpen) openPort();
        } catch (Exception e) {
            lastError = String.valueOf(e);
        }
    }

    private void detach() {
        closePort();
        driver = null;
        asked.clear();
        send('D', new byte[0]);
        note("Papan USB dilepas");
    }

    private void sendAttach() {
        if (driver == null) return;
        try {
            JSONObject o = new JSONObject();
            o.put("name", "ttyUSB0");
            o.put("desc", describe(driver));
            send('A', o.toString().getBytes("UTF-8"));
        } catch (Exception ignored) { }
    }

    private void note(String m) {
        Listener l = listener;
        if (l != null) l.onUsbMessage(m);
    }

    /* ---------------- Port USB ---------------- */

    private synchronized void openPort() {
        if (driver == null || port != null) return;
        try {
            UsbDeviceConnection c = um.openDevice(driver.getDevice());
            if (c == null) { lastError = "Tidak bisa membuka papan USB (izin?)"; return; }
            UsbSerialPort p = driver.getPorts().get(0);
            p.open(c);
            p.setParameters(baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE);
            try { p.setDTR(dtr); } catch (Exception ignored) { }
            try { p.setRTS(rts); } catch (Exception ignored) { }
            port = p;
            io = new SerialInputOutputManager(p, new SerialInputOutputManager.Listener() {
                @Override public void onNewData(byte[] data) { send('R', data); }
                @Override public void onRunError(Exception e) { lastError = String.valueOf(e); }
            });
            io.start();
            byte[] q = pending.toByteArray();
            pending.reset();
            if (q.length > 0) p.write(q, 2000);
        } catch (Exception e) {
            lastError = String.valueOf(e);
            closePort();
        }
    }

    private synchronized void closePort() {
        try { if (io != null) io.stop(); } catch (Exception ignored) { }
        io = null;
        try { if (port != null) port.close(); } catch (Exception ignored) { }
        port = null;
    }

    private synchronized void onFrame(char t, byte[] b) {
        try {
            switch (t) {
                case 'O': {
                    JSONObject o = new JSONObject(new String(b, "UTF-8"));
                    baud = o.optInt("baud", baud);
                    // Seperti Linux, membuka port menyalakan DTR dan RTS
                    dtr = true; rts = true;
                    wantOpen = true;
                    pending.reset();
                    openPort();
                    break;
                }
                case 'C':
                    wantOpen = false;
                    dtr = false; rts = false;
                    if (port != null) { try { port.setDTR(false); port.setRTS(false); } catch (Exception ignored) { } }
                    closePort();
                    break;
                case 'W':
                    if (port != null) port.write(b, 2000);
                    else if (wantOpen && pending.size() < 1 << 20) pending.write(b);
                    break;
                case 'B': {
                    JSONObject o = new JSONObject(new String(b, "UTF-8"));
                    baud = o.optInt("baud", baud);
                    if (port != null) port.setParameters(baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE);
                    break;
                }
                case 'L': {
                    JSONObject o = new JSONObject(new String(b, "UTF-8"));
                    dtr = o.optBoolean("dtr", dtr);
                    rts = o.optBoolean("rts", rts);
                    if (port != null) {
                        try { port.setDTR(dtr); } catch (Exception ignored) { }
                        try { port.setRTS(rts); } catch (Exception ignored) { }
                    }
                    break;
                }
                default:
            }
        } catch (Exception e) {
            lastError = String.valueOf(e);
        }
    }

    /* ---------------- Sambungan ke Linux ---------------- */

    private void serverLoop() {
        while (true) {
            try (ServerSocket ss = new ServerSocket(PORT, 4, InetAddress.getByName("127.0.0.1"))) {
                ss.setReuseAddress(true);
                while (true) {
                    Socket s = ss.accept();
                    s.setTcpNoDelay(true);
                    Socket old = client;
                    if (old != null) try { old.close(); } catch (IOException ignored) { }
                    synchronized (outLock) {
                        client = s;
                        out = new DataOutputStream(s.getOutputStream());
                    }
                    synchronized (this) { sendAttach(); }
                    new Thread(() -> readLoop(s), "usb-bridge-read").start();
                }
            } catch (IOException e) {
                lastError = String.valueOf(e);
                try { Thread.sleep(2000); } catch (InterruptedException ie) { return; }
            }
        }
    }

    private void readLoop(Socket s) {
        try (DataInputStream in = new DataInputStream(s.getInputStream())) {
            while (true) {
                int t = in.read();
                if (t < 0) break;
                int n = in.readInt();
                if (n < 0 || n > 1 << 22) break;
                byte[] b = new byte[n];
                in.readFully(b);
                onFrame((char) t, b);
            }
        } catch (IOException ignored) {
        } finally {
            if (client == s) {
                client = null;
                synchronized (this) { wantOpen = false; closePort(); }
            }
        }
    }

    private void send(char t, byte[] b) {
        synchronized (outLock) {
            if (out == null || client == null) return;
            try {
                out.write(t);
                out.writeInt(b.length);
                out.write(b);
                out.flush();
            } catch (IOException e) {
                try { client.close(); } catch (IOException ignored) { }
                client = null;
                out = null;
            }
        }
    }
}
