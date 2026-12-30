package app.linuxtab;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.system.Os;
import android.system.OsConstants;

import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;

/**
 * Suara Linux. PulseAudio di dalam Linux menulis PCM 48 kHz stereo ke pipa run/suara.pipa, di sini dibaca lalu diputar
 * lewat speaker, Bluetooth, atau headset tablet. Saat Linux hening pipa kosong, jadi pemutar ikut tidur dan tidak memakan baterai.
 */
final class Suara {
    private static final int LAJU = 48000;
    private static Suara self;
    private final File pipa;
    volatile long diputar; // jumlah byte yang sudah diputar
    volatile boolean bunyi;

    static synchronized Suara mulai(File runDir) {
        if (self == null) {
            self = new Suara(new File(runDir, "suara.pipa"));
            Thread t = new Thread(self::jalan, "suara-linux");
            t.setDaemon(true);
            t.start();
        }
        return self;
    }

    private Suara(File p) { pipa = p; }

    private void jalan() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);
        while (true) {
            try { putar(); } catch (Throwable e) { android.util.Log.w("Suara", "berhenti", e); }
            bunyi = false;
            try { Thread.sleep(1500); } catch (InterruptedException e) { return; }
        }
    }

    private void putar() throws Exception {
        pipa.getParentFile().mkdirs();
        // Pipa dibuat di sini dan tidak pernah dihapus, supaya sambungannya tetap ada walau desktop dinyalakan ulang
        if (!pipa.exists()) Os.mkfifo(pipa.getPath(), 0600);
        FileDescriptor fd = Os.open(pipa.getPath(), OsConstants.O_RDWR, 0);
        AudioTrack t = null;
        try (FileInputStream in = new FileInputStream(fd)) {
            // Pipa pendek supaya jeda suara kecil (bawaan 64 KB berarti sepertiga detik)
            if (android.os.Build.VERSION.SDK_INT >= 30) try { Os.fcntlInt(fd, 1031 /* F_SETPIPE_SZ */, 16384); } catch (Exception ignored) { }
            int min = AudioTrack.getMinBufferSize(LAJU, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            t = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(LAJU).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(Math.max(min, LAJU * 4 * 80 / 1000))
                    .build();
            byte[] b = new byte[LAJU * 4 / 50];
            int sisa = 0;
            while (true) {
                int n = in.read(b, sisa, b.length - sisa);
                if (n < 0) return;
                n += sisa;
                int utuh = n & ~3;
                if (!bunyi) { t.play(); bunyi = true; }
                for (int o = 0; o < utuh; ) {
                    int k = t.write(b, o, utuh - o);
                    if (k <= 0) return; // keluaran suara berganti, buat pemutar baru
                    o += k;
                }
                diputar += utuh;
                sisa = n - utuh;
                if (sisa > 0) System.arraycopy(b, utuh, b, 0, sisa);
                int diam = 0;
                while (diam < 500 && in.available() == 0) { Thread.sleep(10); diam += 10; }
                if (diam >= 500) { t.pause(); t.flush(); bunyi = false; }
            }
        } finally {
            if (t != null) t.release();
        }
    }
}
