package com.android.server.cusrom;

import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.SystemProperties;
import android.provider.Settings;
import android.util.Slog;
import android.view.Display;
import java.io.BufferedReader;
import java.io.FileReader;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Kadar segar semula skrin 60 / 75 / 90 Hz.
 *
 * Assistant hanya menulis pilihan ke Settings.Global; servis ini menghantarnya ke kernel (melalui prop + init),
 * menunggu Android melihat mod baharu itu, kemudian menetapkan julat kadar Android:
 *   auto  = puncak 75/90, minimum bebas: SurfaceFlinger turun ke 60 bila skrin diam atau untuk video
 *   paksa = puncak dan minimum sama
 *
 * Keselamatan: setiap but bermula pada masa skrin asal; pilihan hanya dikenakan selepas but siap, dan prop
 * hz_ok ditulis 0 sebelum itu. Ia menjadi 1 hanya selepas pengguna membuka kunci. Jika telefon terpaksa
 * dimatikan kerana skrin gelap, but berikutnya melihat 0 dan pilihan itu dibatalkan.
 */
final class RefreshRate {
    private static final String TAG = "CusRomHz";
    static final String KEY = "cusrom_hz";              // 0 (asal), 75, 90
    static final String KEY_FORCE = "cusrom_hz_force";  // 1 = tidak pernah turun
    static final String KEY_TEST = "cusrom_hz_test";    // "90:<masa>"
    /** Keadaan untuk Assistant dan log: baris nod kernel + " fasa=… nota=…". */
    static final String KEY_STATE = "cusrom_hz_state";
    private static final String PROP = "sys.cusrom.hz", PROP_OK = "persist.sys.cusrom.hz_ok";
    private static final String NODE = "/sys/power/state_cusrom_hz";
    private static final String PEAK = "peak_refresh_rate", MIN = "min_refresh_rate";
    private static final Pattern MEDAN = Pattern.compile("(\\w+)=([\\d.-]+)");
    static final int TEST_MS = 15000;

    private final Context c;
    private final ContentResolver r;
    private Handler h;
    private boolean testing, booted;
    private String nota = "-";
    private final Runnable selamat = this::selamat;

    RefreshRate(Context c) { this.c = c; r = c.getContentResolver(); }

    void start() {
        if (!"1".equals(SystemProperties.get("ro.cusrom.hz", "0"))) {
            Settings.Global.putString(r, KEY_STATE, null);
            return;
        }
        HandlerThread t = new HandlerThread("cusrom-hz");   // membaca nod mengambil ~0.5 s (ukuran vsync)
        t.start();
        h = new Handler(t.getLooper());
        ContentObserver pilih = new ContentObserver(h) {
            @Override public void onChange(boolean self) { if (booted) kenakan(); }
        };
        r.registerContentObserver(Settings.Global.getUriFor(KEY), false, pilih);
        r.registerContentObserver(Settings.Global.getUriFor(KEY_FORCE), false, pilih);
        r.registerContentObserver(Settings.Global.getUriFor(KEY_TEST), false, new ContentObserver(h) {
            @Override public void onChange(boolean self) { if (booted) uji(); }
        });
        c.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context x, Intent i) { selamat(); }
        }, new IntentFilter(Intent.ACTION_USER_PRESENT), null, h, Context.RECEIVER_NOT_EXPORTED);
        c.getSystemService(DisplayManager.class).registerDisplayListener(new DisplayManager.DisplayListener() {
            @Override public void onDisplayAdded(int id) { }
            @Override public void onDisplayRemoved(int id) { }
            @Override public void onDisplayChanged(int id) {
                if (id != Display.DEFAULT_DISPLAY || !booted || testing || pilihan() == 60) return;
                if (!adaMod(pilihan())) { h.removeCallbacks(jatuh); h.postDelayed(jatuh, 1500); }
            }
        }, h);
        h.post(() -> terbit("sedia"));
    }

    /** Selepas but siap. */
    void boot() {
        if (h == null) return;
        h.post(() -> {
            booted = true;
            if (pilihan() == 60) { julat(0, false); terbit("sedia"); return; }
            if ("0".equals(SystemProperties.get(PROP_OK, "1"))) {
                Slog.w(TAG, "but lepas tidak sampai ke buka kunci pada " + pilihan() + " Hz: kembali ke 60");
                batal("but");
                return;
            }
            kenakan();
        });
    }

    private int pilihan() {
        int v = Settings.Global.getInt(r, KEY, 0);
        return v == 75 || v == 90 ? v : 60;
    }

    private void kenakan() {
        if (testing) return;   // tamat ujian memanggil semula
        int hz = pilihan();
        boolean paksa = Settings.Global.getInt(r, KEY_FORCE, 0) == 1;
        if (medan(baca(), "max") != hz) {
            nota = "-";
            terbit("tukar");
            h.removeCallbacks(selamat);
            SystemProperties.set(PROP_OK, hz > 60 ? "0" : "1");
            julat(60, false);
            String s = hantar(String.valueOf(hz), "max", hz);
            if (hz > 60 && (medan(s, "max") != hz || !tungguMod(hz))) {
                Slog.w(TAG, "gagal: " + s + " mod=" + adaMod(hz));
                batal(medan(s, "max") == hz ? "android" : "kernel");
                return;
            }
            // skrin tidak berkunci: 20 s tanpa masalah sudah cukup (pengguna baru mengesahkan ujian)
            if (hz > 60) h.postDelayed(selamat, 20000);
        }
        julat(hz > 60 ? hz : 0, paksa);
        terbit("sedia");
        Slog.i(TAG, hz + " Hz" + (hz > 60 ? paksa ? " paksa" : " auto" : ""));
    }

    private void selamat() {
        h.removeCallbacks(selamat);
        if (!booted || pilihan() == 60) return;
        KeyguardManager k = c.getSystemService(KeyguardManager.class);
        PowerManager p = c.getSystemService(PowerManager.class);
        if (p.isInteractive() && !k.isKeyguardLocked()) SystemProperties.set(PROP_OK, "1");
    }

    /** Kernel menarik balik tawaran sendiri: semakan panel gagal. */
    private final Runnable jatuh = () -> {
        if (testing || pilihan() == 60) return;
        String s = baca();
        if (medan(s, "busy") == 0 && medan(s, "max") == 60) batal(medan(s, "fallback") > 0 ? "panel" : "kernel");
    };

    private void batal(String sebab) {
        nota = sebab;
        SystemProperties.set(PROP_OK, "1");
        Settings.Global.putInt(r, KEY, 0);
        if (medan(baca(), "max") > 60) hantar("60", "max", 60);
        julat(0, false);
        terbit("sedia");
    }

    /** 15 saat pada kadar baharu; kernel sendiri menamatkannya walaupun Android tergantung. */
    private void uji() {
        String v = Settings.Global.getString(r, KEY_TEST);
        if (v == null) return;
        int hz = v.startsWith("90:") ? 90 : v.startsWith("75:") ? 75 : 0;
        if (hz == 0) {   // "tamat": pengguna menekan butang sebelum masa habis
            if (testing) { h.removeCallbacks(tamat); hantar(String.valueOf(medan(baca(), "max")), "test", 0); tamat.run(); }
            return;
        }
        if (testing) return;
        testing = true;
        nota = "-";
        julat(60, false);   // Android kekal 60 semasa ujian; kernel sahaja yang bertukar
        terbit("uji");
        String s = hantar("test " + hz, "test", 1);
        if (medan(s, "test") != 1) {
            testing = false;
            nota = "kernel";
            terbit("sedia");
            kenakan();
            return;
        }
        Slog.i(TAG, "ujian: " + s);
        terbit("uji");
        h.postDelayed(tamat, TEST_MS + 1500);
    }

    private final Runnable tamat = () -> {
        testing = false;
        if (medan(baca(), "fallback") > 0) nota = "panel";
        terbit("tamat");
        kenakan();
    };

    /**
     * Hantar ke kernel (init menulis nod secara tak segerak) dan tunggu medan itu mencapai nilai dikehendaki.
     * Kegagalan sebenar kelihatan sebagai busy=0 dengan nilai lama selepas 4 saat.
     */
    private String hantar(String v, String nama, int nilai) {
        SystemProperties.set(PROP, v);
        long mula = SystemClock.uptimeMillis();
        while (true) {
            SystemClock.sleep(200);
            String s = baca();
            long lalu = SystemClock.uptimeMillis() - mula;
            if (medan(s, "busy") == 0 && (medan(s, nama) == nilai || lalu > 4000) || lalu > 12000) return s;
        }
    }

    private boolean adaMod(int hz) {
        Display d = c.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        if (d != null) for (Display.Mode m : d.getSupportedModes()) if (Math.round(m.getRefreshRate()) == hz) return true;
        return false;
    }

    private boolean tungguMod(int hz) {
        for (int i = 0; i < 25; i++) {
            if (adaMod(hz)) return true;
            SystemClock.sleep(200);
        }
        return false;
    }

    /** 0 = biar Android (satu mod sahaja). */
    private void julat(int puncak, boolean paksa) {
        String p = puncak == 0 ? null : puncak + ".0", m = paksa ? puncak + ".0" : null;
        try {
            Settings.System.putString(r, PEAK, p);
            Settings.System.putString(r, MIN, m);
        } catch (Throwable t) { Slog.w(TAG, "julat", t); }
    }

    static int medan(String s, String nama) {
        Matcher m = MEDAN.matcher(s);
        while (m.find()) if (m.group(1).equals(nama)) return (int) Float.parseFloat(m.group(2));
        return -1;
    }

    private String baca() {
        try (BufferedReader b = new BufferedReader(new FileReader(NODE))) {
            String s = b.readLine();
            return s == null ? "" : s;
        } catch (Throwable t) { return "ralat " + t.getClass().getSimpleName(); }
    }

    private void terbit(String fasa) {
        String s = baca() + " fasa=" + fasa + " nota=" + nota;
        try { Settings.Global.putString(r, KEY_STATE, s); } catch (Throwable ignored) { }
        Slog.i(TAG, s);
    }
}
