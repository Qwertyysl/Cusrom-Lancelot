package com.android.server.cusrom;

import android.app.KeyguardManager;
import android.app.UiModeManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.graphics.Point;
import android.net.ConnectivityManager;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.telephony.TelephonyManager;
import android.util.Slog;
import android.view.MotionEvent;
import android.view.WindowManager;

/**
 * Pusat Kawalan CusRom (sisi system_server).
 *
 * 1. Gerak isyarat: satu jari bermula di bucu kanan atas (zon bar status, 38% kanan) dan turun
 *    -> sentuhan dirampas (pilferPointers, panel Android tidak turun) dan Assistant diminta membuka
 *    panel melalui {@link #KEY_OPEN}. Hanya aktif bila Assistant melapor panel sedia
 *    ({@link #KEY_READY}); jika Assistant tidak mengaku (ack) dalam 1.5 s, zon dimatikan semula
 *    supaya bucu itu tidak pernah "mati" (panel asal kembali).
 * 2. Tindakan yang perlukan kebenaran sistem (Wi-Fi, Bluetooth, data, mod pesawat, penjimat bateri,
 *    mod gelap): Assistant menulis {@link #KEY_REQ} "tindakan:nilai:nonce", dijalankan di sini
 *    sebagai uid sistem. Tiada kebenaran privileged baharu untuk Assistant.
 */
final class ControlCentre {
    static final String KEY_READY = "cusrom_cc_ready";
    static final String KEY_OPEN = "cusrom_cc_open";
    static final String KEY_ACK = "cusrom_cc_ack";
    static final String KEY_REQ = "cusrom_cc_req";
    /** 1 = monitor gerak isyarat wujud (leretan boleh dirampas); Assistant hanya sorok QS bila 1. */
    static final String KEY_CAPABLE = "cusrom_cc_capable";
    /** Pusat Pemberitahuan CusRom (zon kiri atas): sedia / buka / ack, sama seperti Pusat Kawalan. */
    static final String KEY_NC_READY = "cusrom_nc_ready", KEY_NC_OPEN = "cusrom_nc_open", KEY_NC_ACK = "cusrom_nc_ack";

    private final Context c;
    private final Handler h;
    private final ContentResolver cr;
    private final float edge, slop;
    private volatile boolean ready, ncReady;
    private boolean leftZone;

    // keadaan sentuhan (thread input sahaja)
    private boolean armed;
    private float downX, downY;
    private String lastNonce = "";

    private final CcNet net;

    ControlCentre(Context c, Handler h) {
        this.c = c;
        this.h = h;
        net = new CcNet(c, h, this::reply);
        cr = c.getContentResolver();
        float d = c.getResources().getDisplayMetrics().density;
        edge = 40 * d;
        // di bawah touch slop SystemUI (~8 dp): kita pilfer dahulu sebelum panel Android mula bergerak
        slop = 6 * d;
    }

    void start() {
        try {
            Settings.Global.putInt(cr, KEY_READY, 0);
            Settings.Global.putInt(cr, KEY_CAPABLE, 0);
            Settings.Global.putInt(cr, KEY_NC_READY, 0);
        } catch (Throwable ignored) { }
        cr.registerContentObserver(Settings.Global.getUriFor(KEY_NC_READY), false, new ContentObserver(h) {
            @Override public void onChange(boolean self) {
                ncReady = Settings.Global.getInt(cr, KEY_NC_READY, 0) == 1;
                Slog.i(CusRomGestureService.TAG, "pusat pemberitahuan " + (ncReady ? "sedia" : "tidak aktif"));
            }
        });
        cr.registerContentObserver(Settings.Global.getUriFor(KEY_READY), false, new ContentObserver(h) {
            @Override public void onChange(boolean self) { readReady(); }
        });
        cr.registerContentObserver(Settings.Global.getUriFor(KEY_REQ), false, new ContentObserver(h) {
            @Override public void onChange(boolean self) { handleRequest(); }
        });
        net.start();
        readReady();
    }

    private void readReady() {
        ready = Settings.Global.getInt(cr, KEY_READY, 0) == 1;
        Slog.i(CusRomGestureService.TAG, "pusat kawalan " + (ready ? "sedia" : "tidak aktif"));
    }

    /**
     * Dipanggil dari thread input untuk setiap acara. Pulang true jika gerak isyarat ini milik
     * Pusat Kawalan (pemanggil perlu pilfer).
     */
    boolean onPointer(MotionEvent e, boolean canPilfer, boolean blocked) {
        int act = e.getActionMasked();
        if (act == MotionEvent.ACTION_DOWN) {
            armed = false;
            if ((!ready && !ncReady) || !canPilfer || blocked || e.getPointerCount() != 1) return false;
            float y = e.getRawY(), x = e.getRawX();
            if (y > edge) return false;
            int w = screenWidth();
            if (w <= 0) return false;
            leftZone = x < w * 0.62f;
            if (leftZone ? !ncReady : !ready) return false;   // zon tanpa panel CusRom: panel Android biasa
            if (locked()) return false;
            armed = true;
            downX = x;
            downY = y;
            return false;
        }
        if (!armed) return false;
        if (act == MotionEvent.ACTION_MOVE) {
            if (e.getPointerCount() != 1) { armed = false; return false; }
            float dy = e.getRawY() - downY, dx = Math.abs(e.getRawX() - downX);
            if (dy > slop && dy > dx) {
                armed = false;
                if (leftZone) h.post(this::openNc); else h.post(this::open);
                return true;
            }
            return false;
        }
        if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL || act == MotionEvent.ACTION_POINTER_DOWN) {
            armed = false;
        }
        return false;
    }

    private int screenWidth() {
        try {
            Point p = new Point();
            c.getSystemService(WindowManager.class).getDefaultDisplay().getRealSize(p);
            return p.x;
        } catch (Throwable t) {
            return c.getResources().getDisplayMetrics().widthPixels;
        }
    }

    private boolean locked() {
        try {
            KeyguardManager km = c.getSystemService(KeyguardManager.class);
            return km != null && km.isKeyguardLocked();
        } catch (Throwable t) {
            return true;
        }
    }

    private void open() {
        final String nonce = Long.toString(SystemClock.uptimeMillis());
        try {
            Settings.Global.putString(cr, KEY_OPEN, nonce);
        } catch (Throwable t) {
            Slog.w(CusRomGestureService.TAG, "pusat kawalan: buka", t);
            return;
        }
        h.postDelayed(() -> {
            String ack = Settings.Global.getString(cr, KEY_ACK);
            if (!acked(nonce, ack)) {
                Slog.w(CusRomGestureService.TAG, "pusat kawalan: Assistant tidak menjawab, zon dimatikan");
                try { Settings.Global.putInt(cr, KEY_READY, 0); } catch (Throwable ignored) { }
                ready = false;
            }
        }, 1500);
    }

    static final String LIST_ACTION = "my.cusrom.assistant.action.CC_LIST";
    static final String ASSISTANT = "my.cusrom.assistant";

    /** SSID dari konfigurasi / sambungan datang berpetik; hasil imbasan tidak. */
    private static String unq(String s) {
        if (s == null) return "";
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) return s.substring(1, s.length() - 1);
        return s;
    }

    /** Siaran hanya kepada pakej Assistant (SSID/alamat tidak didedahkan kepada app lain). */
    private void reply(android.content.Intent i) {
        i.setPackage(ASSISTANT);
        int user = 0;
        try {
            user = (Integer) android.app.ActivityManager.class.getMethod("getCurrentUser").invoke(null);
        } catch (Throwable ignored) { }
        try {
            android.os.UserHandle uh = (android.os.UserHandle) android.os.UserHandle.class
                    .getMethod("of", int.class).invoke(null, user);
            c.sendBroadcastAsUser(i, uh);
        } catch (Throwable t) {
            Slog.w(CusRomGestureService.TAG, "pusat kawalan: hantar senarai", t);
        }
    }

    /**
     * Leretan berulang: Assistant hanya mengaku nonce TERBARU, jadi semakan nonce lama dahulu
     * gagal dan zon dimatikan (panel Android terlepas). Ack yang sama atau lebih baharu = OK.
     */
    private static boolean acked(String nonce, String ack) {
        if (ack == null) return false;
        try { return Long.parseLong(ack) >= Long.parseLong(nonce); }
        catch (NumberFormatException e) { return nonce.equals(ack); }
    }

    private void openNc() {
        final String nonce = Long.toString(SystemClock.uptimeMillis());
        try {
            Settings.Global.putString(cr, KEY_NC_OPEN, nonce);
        } catch (Throwable t) {
            Slog.w(CusRomGestureService.TAG, "pusat pemberitahuan: buka", t);
            return;
        }
        h.postDelayed(() -> {
            String ack = Settings.Global.getString(cr, KEY_NC_ACK);
            if (!acked(nonce, ack)) {
                Slog.w(CusRomGestureService.TAG, "pusat pemberitahuan: Assistant tidak menjawab, zon dimatikan");
                try { Settings.Global.putInt(cr, KEY_NC_READY, 0); } catch (Throwable ignored) { }
                ncReady = false;
            }
        }, 1500);
    }

    private void handleRequest() {
        String r = Settings.Global.getString(cr, KEY_REQ);
        if (r == null || r.equals(lastNonce)) return;
        lastNonce = r;
        String[] p = r.split(":");
        if (p.length < 2) return;
        boolean on = "1".equals(p[1]);
        // skrin kunci CusRom: rangkaian & sambungan hanya selepas buka kunci (bukan sekadar ikon kunci di jubin)
        switch (p[0]) {
            case "wlist": case "wconn": case "blist": case "bconn": case "bdisc": case "bpair":
            case "wifi": case "bt": case "air": case "data":
                if (locked()) {
                    Slog.w(CusRomGestureService.TAG, "pusat kawalan: " + p[0] + " ditolak, skrin berkunci");
                    return;
                }
                break;
            default:
                break;
        }
        try {
            switch (p[0]) {
                // senarai & sambungan untuk kad tekan lama (jawapan melalui siaran khusus kepada Assistant)
                case "wlist":
                    net.wifiList(p.length > 2 ? p[2] : "");
                    return;
                case "wconn":
                    net.wifiTap(p[1]);
                    return;
                case "blist":
                    net.btList(p.length > 2 ? p[2] : "", on);
                    return;
                case "bconn":
                case "bdisc":
                case "bpair":
                    net.btTap(p[0], p[1]);
                    return;
                case "lstop":
                    net.btStop();
                    return;
                case "wifi":
                    c.getSystemService(WifiManager.class).setWifiEnabled(on);
                    break;
                case "bt": {
                    BluetoothAdapter a = c.getSystemService(BluetoothManager.class).getAdapter();
                    if (a != null) {
                        boolean ok = on ? a.enable() : a.disable();
                        Slog.i(CusRomGestureService.TAG, "pusat kawalan: bt " + (on ? "enable" : "disable") + " -> " + ok
                                + " keadaan=" + a.getState());
                        if (!ok && on) {
                            // API awam boleh ditolak (sasaran SDK baharu): cuba API sistem
                            try {
                                Object o = a.getClass().getMethod("enableNoAutoConnect").invoke(a);
                                Slog.i(CusRomGestureService.TAG, "pusat kawalan: bt enableNoAutoConnect -> " + o);
                            } catch (Throwable t) { Slog.w(CusRomGestureService.TAG, "pusat kawalan: bt", t); }
                        }
                    }
                    break;
                }
                case "data":
                    c.getSystemService(TelephonyManager.class)
                            .setDataEnabledForReason(TelephonyManager.DATA_ENABLED_REASON_USER, on);
                    break;
                case "air": {
                    ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
                    cm.getClass().getMethod("setAirplaneMode", boolean.class).invoke(cm, on);
                    break;
                }
                case "saver": {
                    PowerManager pm = c.getSystemService(PowerManager.class);
                    pm.getClass().getMethod("setPowerSaveModeEnabled", boolean.class).invoke(pm, on);
                    break;
                }
                case "dark":
                    c.getSystemService(UiModeManager.class)
                            .setNightMode(on ? UiModeManager.MODE_NIGHT_YES : UiModeManager.MODE_NIGHT_NO);
                    break;
                default:
                    Slog.w(CusRomGestureService.TAG, "pusat kawalan: tindakan tidak dikenali " + p[0]);
                    return;
            }
            Slog.i(CusRomGestureService.TAG, "pusat kawalan: " + p[0] + "=" + on);
        } catch (Throwable t) {
            Slog.w(CusRomGestureService.TAG, "pusat kawalan: " + p[0], t);
        }
    }
}
