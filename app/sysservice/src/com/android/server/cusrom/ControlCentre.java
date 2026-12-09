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

    ControlCentre(Context c, Handler h) {
        this.c = c;
        this.h = h;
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

    /** Rangkaian tersimpan yang berada dalam julat (atau sedang disambung), kuat dahulu. */
    private void sendWifiList(String nonce) {
        try {
            WifiManager wm = c.getSystemService(WifiManager.class);
            android.content.Intent i = new android.content.Intent(LIST_ACTION).putExtra("kind", "wifi").putExtra("nonce", nonce);
            boolean on = wm.isWifiEnabled();
            i.putExtra("on", on);
            java.util.List<String> ssid = new java.util.ArrayList<>();
            java.util.List<Integer> id = new java.util.ArrayList<>(), lvl = new java.util.ArrayList<>();
            java.util.List<Boolean> sec = new java.util.ArrayList<>(), cur = new java.util.ArrayList<>();
            if (on) {
                android.net.wifi.WifiInfo wi = wm.getConnectionInfo();
                String now = wi == null ? "" : unq(wi.getSSID());
                int nowId = wi == null ? -1 : wi.getNetworkId();
                java.util.Map<String, Integer> best = new java.util.HashMap<>();
                java.util.Map<String, Boolean> secure = new java.util.HashMap<>();
                java.util.List<android.net.wifi.ScanResult> scan = wm.getScanResults();
                if (scan != null) for (android.net.wifi.ScanResult r : scan) {
                    String sid = r.SSID;
                    if (sid == null || sid.isEmpty()) continue;
                    Integer b = best.get(sid);
                    if (b == null || r.level > b) best.put(sid, r.level);
                    String cap = r.capabilities == null ? "" : r.capabilities;
                    secure.put(sid, cap.contains("WEP") || cap.contains("PSK") || cap.contains("EAP") || cap.contains("SAE"));
                }
                java.util.List<android.net.wifi.WifiConfiguration> cfg = wm.getConfiguredNetworks();
                java.util.Set<String> seen = new java.util.HashSet<>();
                if (cfg != null) for (android.net.wifi.WifiConfiguration w : cfg) {
                    String sid = unq(w.SSID);
                    if (sid.isEmpty() || seen.contains(sid)) continue;
                    boolean connected = w.networkId == nowId || sid.equals(now);
                    if (!best.containsKey(sid) && !connected) continue;
                    seen.add(sid);
                    ssid.add(sid);
                    id.add(w.networkId);
                    Integer b = best.get(sid);
                    lvl.add(b == null ? 4 : WifiManager.calculateSignalLevel(b, 5));
                    Boolean s = secure.get(sid);
                    sec.add(s != null ? s : !w.allowedKeyManagement.get(android.net.wifi.WifiConfiguration.KeyMgmt.NONE));
                    cur.add(connected);
                }
            }
            // susun: disambung dahulu, kemudian isyarat terkuat
            Integer[] ord = new Integer[ssid.size()];
            for (int k = 0; k < ord.length; k++) ord[k] = k;
            java.util.Arrays.sort(ord, (a, b) -> !cur.get(a).equals(cur.get(b)) ? (cur.get(a) ? -1 : 1) : lvl.get(b) - lvl.get(a));
            int n = Math.min(ord.length, 12);
            String[] s1 = new String[n];
            int[] i1 = new int[n], l1 = new int[n];
            boolean[] b1 = new boolean[n], c1 = new boolean[n];
            for (int k = 0; k < n; k++) {
                int o = ord[k];
                s1[k] = ssid.get(o);
                i1[k] = id.get(o);
                l1[k] = lvl.get(o);
                b1[k] = sec.get(o);
                c1[k] = cur.get(o);
            }
            i.putExtra("name", s1).putExtra("id", i1).putExtra("level", l1).putExtra("secure", b1).putExtra("connected", c1);
            reply(i);
        } catch (Throwable t) {
            Slog.w(CusRomGestureService.TAG, "pusat kawalan: senarai wifi", t);
        }
    }

    private void wifiConnect(int netId) {
        WifiManager wm = c.getSystemService(WifiManager.class);
        try {
            if (!wm.isWifiEnabled()) wm.setWifiEnabled(true);
            Class<?> l = Class.forName("android.net.wifi.WifiManager$ActionListener");
            wm.getClass().getMethod("connect", int.class, l).invoke(wm, netId, null);
            Slog.i(CusRomGestureService.TAG, "pusat kawalan: sambung wifi " + netId);
        } catch (Throwable t) {
            Slog.w(CusRomGestureService.TAG, "pusat kawalan: connect wifi, cuba enableNetwork", t);
            try { wm.enableNetwork(netId, true); } catch (Throwable t2) { Slog.w(CusRomGestureService.TAG, "enableNetwork", t2); }
        }
    }

    private static boolean btConnected(android.bluetooth.BluetoothDevice d) {
        try { return (Boolean) d.getClass().getMethod("isConnected").invoke(d); }
        catch (Throwable t) { return false; }
    }

    /** Peranti berpasangan, yang disambung dahulu. */
    private void sendBtList(String nonce) {
        try {
            BluetoothAdapter a = c.getSystemService(BluetoothManager.class).getAdapter();
            android.content.Intent i = new android.content.Intent(LIST_ACTION).putExtra("kind", "bt").putExtra("nonce", nonce);
            boolean on = a != null && a.isEnabled();
            i.putExtra("on", on);
            java.util.List<android.bluetooth.BluetoothDevice> list = new java.util.ArrayList<>();
            if (on && a.getBondedDevices() != null) list.addAll(a.getBondedDevices());
            java.util.Map<String, Boolean> conn = new java.util.HashMap<>();
            for (android.bluetooth.BluetoothDevice d : list) conn.put(d.getAddress(), btConnected(d));
            list.sort((x, y) -> {
                boolean cx = conn.get(x.getAddress()), cy = conn.get(y.getAddress());
                if (cx != cy) return cx ? -1 : 1;
                String nx = x.getName() == null ? "" : x.getName(), ny = y.getName() == null ? "" : y.getName();
                return nx.compareToIgnoreCase(ny);
            });
            int n = Math.min(list.size(), 12);
            String[] nm = new String[n], ad = new String[n];
            boolean[] cn = new boolean[n];
            for (int k = 0; k < n; k++) {
                android.bluetooth.BluetoothDevice d = list.get(k);
                String alias = null;
                try { alias = d.getAlias(); } catch (Throwable ignored) { }
                nm[k] = alias != null ? alias : d.getName() != null ? d.getName() : d.getAddress();
                ad[k] = btKey(d.getAddress());
                cn[k] = conn.get(d.getAddress());
            }
            i.putExtra("name", nm).putExtra("addr", ad).putExtra("connected", cn);
            reply(i);
        } catch (Throwable t) {
            Slog.w(CusRomGestureService.TAG, "pusat kawalan: senarai bluetooth", t);
        }
    }

    /** Kunci pendek peranti (alamat tidak ditulis ke Settings yang boleh dibaca app lain). */
    private static String btKey(String addr) {
        return Integer.toHexString(("cusrom" + addr).hashCode());
    }

    private void btConnect(String key, boolean connect) {
        String addr = key;
        try {
            BluetoothAdapter a = c.getSystemService(BluetoothManager.class).getAdapter();
            if (a == null) return;
            android.bluetooth.BluetoothDevice d = null;
            for (android.bluetooth.BluetoothDevice b : a.getBondedDevices()) if (btKey(b.getAddress()).equals(key)) d = b;
            if (d == null) { Slog.w(CusRomGestureService.TAG, "pusat kawalan: peranti tidak dijumpai"); return; }
            addr = d.getName();
            Object r = d.getClass().getMethod(connect ? "connect" : "disconnect").invoke(d);
            Slog.i(CusRomGestureService.TAG, "pusat kawalan: bluetooth " + (connect ? "sambung" : "putus") + " = " + r);
        } catch (Throwable t) {
            Slog.w(CusRomGestureService.TAG, "pusat kawalan: bluetooth " + addr, t);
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
        try {
            switch (p[0]) {
                // senarai & sambungan untuk kad tekan lama (jawapan melalui siaran khusus kepada Assistant)
                case "wlist":
                    sendWifiList(p.length > 2 ? p[2] : "");
                    try { c.getSystemService(WifiManager.class).startScan(); } catch (Throwable ignored) { }
                    final String n = p.length > 2 ? p[2] : "";
                    h.postDelayed(() -> sendWifiList(n), 3000);
                    return;
                case "wconn":
                    wifiConnect(Integer.parseInt(p[1]));
                    return;
                case "blist":
                    sendBtList(p.length > 2 ? p[2] : "");
                    return;
                case "bconn":
                case "bdisc":
                    btConnect(p[1], "bconn".equals(p[0]));
                    return;
                case "wifi":
                    c.getSystemService(WifiManager.class).setWifiEnabled(on);
                    break;
                case "bt": {
                    BluetoothAdapter a = c.getSystemService(BluetoothManager.class).getAdapter();
                    if (a != null) {
                        boolean r = on ? a.enable() : a.disable();
                        Slog.i(CusRomGestureService.TAG, "pusat kawalan: bt " + (on ? "enable" : "disable") + " -> " + r
                                + " keadaan=" + a.getState());
                        if (!r && on) {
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
