package com.android.server.cusrom;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Slog;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Senarai langsung Wi-Fi / Bluetooth untuk popup Pusat Kawalan, dan sambungan baharu.
 *
 * Wi-Fi: semua rangkaian dalam imbasan (tersimpan dan baharu). Kata laluan rangkaian baharu TIDAK
 * melalui Settings (boleh dibaca app lain): ia tiba sebagai siaran {@link #JOIN} yang hanya diterima
 * dari pemegang WRITE_SECURE_SETTINGS (app sistem CusRom) dan tidak pernah dilog.
 *
 * Bluetooth: peranti berpasangan + peranti berdekatan (penemuan berjalan selagi popup terbuka),
 * ketik untuk pasangkan. Permintaan pasangan dimaklumkan supaya Assistant memberi laluan kepada
 * dialog kod Android.
 */
final class CcNet {
    static final String JOIN = "my.cusrom.sys.WIFI_JOIN";
    private static final String TAG = CusRomGestureService.TAG;
    private static final long LIVE_MS = 15000;

    private final Context c;
    private final Handler h;
    private final Consumer<Intent> reply;

    /** kunci -> {ssid, jenis keselamatan} dari imbasan terakhir. */
    private final Map<String, String[]> nets = new HashMap<>();
    private long wifiLive, btLive, statLive;
    private String wifiNonce = "", btNonce = "";
    private final Map<String, BluetoothDevice> found = new LinkedHashMap<>();
    private final Map<String, Short> rssi = new HashMap<>();
    private boolean pushQueued;

    CcNet(Context c, Handler h, Consumer<Intent> reply) {
        this.c = c;
        this.h = h;
        this.reply = reply;
    }

    void start() {
        try {
            // kata laluan: hanya dari app sistem (pemegang WRITE_SECURE_SETTINGS)
            c.registerReceiver(new BroadcastReceiver() {
                @Override public void onReceive(Context x, Intent i) { join(i); }
            }, new IntentFilter(JOIN), android.Manifest.permission.WRITE_SECURE_SETTINGS, h, Context.RECEIVER_EXPORTED);
            IntentFilter f = new IntentFilter();
            f.addAction(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION);
            f.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION);
            f.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
            f.addAction("android.net.wifi.WIFI_AP_STATE_CHANGED");   // jubin hotspot
            f.addAction(BluetoothDevice.ACTION_FOUND);
            f.addAction(BluetoothDevice.ACTION_NAME_CHANGED);
            f.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
            f.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
            f.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
            f.addAction(BluetoothDevice.ACTION_PAIRING_REQUEST);
            f.addAction("android.bluetooth.device.action.BATTERY_LEVEL_CHANGED");
            f.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
            f.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
            c.registerReceiver(new BroadcastReceiver() {
                @Override public void onReceive(Context x, Intent i) { event(i); }
            }, f, null, h, Context.RECEIVER_EXPORTED);
        } catch (Throwable t) {
            Slog.w(TAG, "pusat kawalan: penerima rangkaian", t);
        }
    }

    private boolean live(long until) { return SystemClock.uptimeMillis() < until; }

    private void event(Intent i) {
        String a = i.getAction();
        if (a == null) return;
        if (live(statLive)) pushStatus();
        if (a.startsWith("android.net.wifi")) {
            if (live(wifiLive)) push(true);
            return;
        }
        if (BluetoothDevice.ACTION_FOUND.equals(a)) {
            BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class);
            if (d != null && live(btLive)) {
                found.put(d.getAddress(), d);
                rssi.put(d.getAddress(), i.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE));
            }
        } else if (BluetoothDevice.ACTION_PAIRING_REQUEST.equals(a)) {
            // dialog kod Android akan muncul: minta Assistant beri laluan
            if (live(btLive)) reply.accept(new Intent(ControlCentre.LIST_ACTION).putExtra("kind", "bt")
                    .putExtra("nonce", btNonce).putExtra("pairing", true));
            return;
        } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(a)) {
            if (live(btLive)) discover();
        }
        if (live(btLive)) push(false);
    }

    /** Hantar senarai (dihimpun 600 ms supaya banjir acara tidak membanjiri Assistant). */
    private void push(boolean wifi) {
        if (pushQueued) return;
        pushQueued = true;
        h.postDelayed(() -> {
            pushQueued = false;
            if (live(wifiLive)) sendWifi(wifiNonce);
            if (live(btLive)) sendBt(btNonce);
        }, 600);
    }

    // ------------------------------------------------------------------ status jubin
    private boolean statQueued;

    /** Panel dibuka: hantar status sekarang dan ikut perubahan selama 60 s (diperbaharui setiap buka). */
    void status() {
        statLive = SystemClock.uptimeMillis() + 60000;
        sendStatus();
    }

    private void pushStatus() {
        if (statQueued) return;
        statQueued = true;
        h.postDelayed(() -> { statQueued = false; if (live(statLive)) sendStatus(); }, 500);
    }

    private void sendStatus() {
        Intent out = new Intent(ControlCentre.LIST_ACTION).putExtra("kind", "status");
        try {
            WifiManager wm = c.getSystemService(WifiManager.class);
            WifiInfo wi = wm.isWifiEnabled() ? wm.getConnectionInfo() : null;
            if (wi != null && wi.getNetworkId() != -1) {
                String sid = unq(wi.getSSID());
                if (!sid.isEmpty() && !"<unknown ssid>".equals(sid)) {
                    out.putExtra("wifi", sid)
                            .putExtra("wlevel", wm.calculateSignalLevel(wi.getRssi()))
                            .putExtra("wmax", wm.getMaxSignalLevel())
                            .putExtra("wfreq", wi.getFrequency());
                }
            }
        } catch (Throwable t) { Slog.w(TAG, "pusat kawalan: status wifi", t); }
        try {
            BluetoothAdapter a = adapter();
            if (a != null && a.isEnabled() && a.getBondedDevices() != null) {
                for (BluetoothDevice d : a.getBondedDevices()) {
                    if (!connected(d)) continue;
                    String n = name(d);
                    out.putExtra("bt", n != null ? n : d.getAddress()).putExtra("btbat", battery(d));
                    break;
                }
            }
        } catch (Throwable t) { Slog.w(TAG, "pusat kawalan: status bt", t); }
        try {
            android.telephony.TelephonyManager tm = c.getSystemService(android.telephony.TelephonyManager.class);
            String op = tm.getNetworkOperatorName();
            if (op != null && !op.isEmpty()) out.putExtra("op", op);
            out.putExtra("net", gen(tm.getDataNetworkType()));
        } catch (Throwable t) { Slog.w(TAG, "pusat kawalan: status data", t); }
        CcExtra.sims(c, out);
        CcExtra.privacy(c, out);
        out.putExtra("hot", CcExtra.hotspotOn(c));
        reply.accept(out);
    }

    /** Jenis rangkaian -> label pendek (19 = LTE_CA tersembunyi). */
    static String gen(int t) {
        switch (t) {
            case android.telephony.TelephonyManager.NETWORK_TYPE_NR: return "5G";
            case 19: return "4G+";
            case android.telephony.TelephonyManager.NETWORK_TYPE_LTE:
            case android.telephony.TelephonyManager.NETWORK_TYPE_IWLAN: return "4G";
            case android.telephony.TelephonyManager.NETWORK_TYPE_HSPAP:
            case android.telephony.TelephonyManager.NETWORK_TYPE_HSPA:
            case android.telephony.TelephonyManager.NETWORK_TYPE_HSDPA:
            case android.telephony.TelephonyManager.NETWORK_TYPE_HSUPA:
            case android.telephony.TelephonyManager.NETWORK_TYPE_UMTS: return "3G";
            case android.telephony.TelephonyManager.NETWORK_TYPE_EDGE:
            case android.telephony.TelephonyManager.NETWORK_TYPE_GPRS:
            case android.telephony.TelephonyManager.NETWORK_TYPE_GSM: return "2G";
            default: return "";
        }
    }

    // ------------------------------------------------------------------ Wi-Fi

    void wifiList(String nonce) {
        wifiNonce = nonce;
        wifiLive = SystemClock.uptimeMillis() + LIVE_MS;
        sendWifi(nonce);
        try { c.getSystemService(WifiManager.class).startScan(); } catch (Throwable ignored) { }
    }

    private static String unq(String s) {
        if (s == null) return "";
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) return s.substring(1, s.length() - 1);
        return s;
    }

    private static String security(String cap) {
        if (cap == null) return "open";
        if (cap.contains("EAP")) return "eap";
        if (cap.contains("PSK")) return "psk";
        if (cap.contains("SAE")) return "sae";
        if (cap.contains("WEP")) return "wep";
        if (cap.contains("OWE")) return "owe";
        return "open";
    }

    private static String key(String ssid, String sec) {
        return "s" + Integer.toHexString(("cusrom" + ssid + "/" + sec).hashCode());
    }

    private void sendWifi(String nonce) {
        try {
            WifiManager wm = c.getSystemService(WifiManager.class);
            Intent out = new Intent(ControlCentre.LIST_ACTION).putExtra("kind", "wifi").putExtra("nonce", nonce);
            boolean on = wm.isWifiEnabled();
            out.putExtra("on", on);
            List<Object[]> rows = new ArrayList<>();   // {nama, kunci, tahap, jenis, tersimpan, disambung}
            if (on) {
                WifiInfo wi = wm.getConnectionInfo();
                String now = wi == null ? "" : unq(wi.getSSID());
                int nowId = wi == null ? -1 : wi.getNetworkId();
                Map<String, Integer> best = new HashMap<>();
                Map<String, String> sec = new HashMap<>();
                List<ScanResult> scan = wm.getScanResults();
                if (scan != null) for (ScanResult r : scan) {
                    String sid = r.SSID;
                    if (sid == null || sid.isEmpty()) continue;
                    Integer b = best.get(sid);
                    if (b == null || r.level > b) { best.put(sid, r.level); sec.put(sid, security(r.capabilities)); }
                }
                Map<String, Integer> saved = new HashMap<>();
                List<WifiConfiguration> cfg = wm.getConfiguredNetworks();
                if (cfg != null) for (WifiConfiguration w : cfg) {
                    String sid = unq(w.SSID);
                    if (!sid.isEmpty() && !saved.containsKey(sid)) saved.put(sid, w.networkId);
                }
                nets.clear();
                java.util.Set<String> names = new java.util.LinkedHashSet<>(best.keySet());
                if (!now.isEmpty() && saved.containsKey(now)) names.add(now);
                for (String sid : names) {
                    Integer id = saved.get(sid);
                    boolean conn = sid.equals(now) || (id != null && id == nowId);
                    String s = sec.containsKey(sid) ? sec.get(sid) : "psk";
                    String k = id != null ? "n" + id : key(sid, s);
                    nets.put(k, new String[]{sid, s});
                    Integer b = best.get(sid);
                    int lvl = b == null ? 4 : WifiManager.calculateSignalLevel(b, 5);
                    rows.add(new Object[]{sid, k, lvl, s, id != null, conn});
                }
                // disambung, kemudian tersimpan, kemudian isyarat terkuat
                rows.sort((x, y) -> {
                    if (!x[5].equals(y[5])) return (Boolean) x[5] ? -1 : 1;
                    if (!x[4].equals(y[4])) return (Boolean) x[4] ? -1 : 1;
                    return (Integer) y[2] - (Integer) x[2];
                });
            }
            int n = Math.min(rows.size(), 25);
            String[] nm = new String[n], ky = new String[n], sc = new String[n];
            int[] lv = new int[n];
            boolean[] sv = new boolean[n], cn = new boolean[n];
            for (int k = 0; k < n; k++) {
                Object[] r = rows.get(k);
                nm[k] = (String) r[0]; ky[k] = (String) r[1]; lv[k] = (Integer) r[2];
                sc[k] = (String) r[3]; sv[k] = (Boolean) r[4]; cn[k] = (Boolean) r[5];
            }
            out.putExtra("name", nm).putExtra("key", ky).putExtra("level", lv).putExtra("sec", sc)
                    .putExtra("saved", sv).putExtra("connected", cn);
            reply.accept(out);
        } catch (Throwable t) {
            Slog.w(TAG, "pusat kawalan: senarai wifi", t);
        }
    }

    /** Ketik rangkaian: tersimpan -> sambung; terbuka/OWE baharu -> tambah & sambung. */
    void wifiTap(String key) {
        WifiManager wm = c.getSystemService(WifiManager.class);
        if (!wm.isWifiEnabled()) wm.setWifiEnabled(true);
        if (key.startsWith("n")) {
            try { connectId(Integer.parseInt(key.substring(1)), key); } catch (NumberFormatException ignored) { }
            return;
        }
        String[] n = nets.get(key);
        if (n == null) return;
        if ("open".equals(n[1]) || "owe".equals(n[1])) connectNew(n[0], n[1], null, key);
    }

    /** Siaran kata laluan dari Assistant. */
    private boolean locked() {
        try {
            android.app.KeyguardManager km = c.getSystemService(android.app.KeyguardManager.class);
            return km == null || km.isKeyguardLocked();
        } catch (Throwable t) { return true; }
    }

    private void join(Intent i) {
        String key = i.getStringExtra("key"), pass = i.getStringExtra("pass");
        if (key == null || pass == null) return;
        if (locked()) { Slog.w(CusRomGestureService.TAG, "pusat kawalan: sertai wifi ditolak, skrin berkunci"); return; }
        String[] n = nets.get(key);
        if (n == null) { result(key, "fail"); return; }
        Slog.i(TAG, "pusat kawalan: sertai rangkaian baharu (" + n[1] + ")");
        connectNew(n[0], n[1], pass, key);
    }

    private void connectNew(String ssid, String sec, String pass, String key) {
        try {
            WifiConfiguration w = new WifiConfiguration();
            w.SSID = "\"" + ssid + "\"";
            switch (sec) {
                case "psk":
                    w.setSecurityParams(WifiConfiguration.SECURITY_TYPE_PSK);
                    w.preSharedKey = pass.length() == 64 && pass.matches("[0-9A-Fa-f]+") ? pass : "\"" + pass + "\"";
                    break;
                case "sae":
                    w.setSecurityParams(WifiConfiguration.SECURITY_TYPE_SAE);
                    w.preSharedKey = "\"" + pass + "\"";
                    break;
                case "wep":
                    w.setSecurityParams(WifiConfiguration.SECURITY_TYPE_WEP);
                    boolean hex = (pass.length() == 10 || pass.length() == 26 || pass.length() == 58) && pass.matches("[0-9A-Fa-f]+");
                    w.wepKeys[0] = hex ? pass : "\"" + pass + "\"";
                    w.wepTxKeyIndex = 0;
                    break;
                case "owe":
                    w.setSecurityParams(WifiConfiguration.SECURITY_TYPE_OWE);
                    break;
                default:
                    w.setSecurityParams(WifiConfiguration.SECURITY_TYPE_OPEN);
            }
            WifiManager wm = c.getSystemService(WifiManager.class);
            if (!invokeConnect(wm, WifiConfiguration.class, w, key)) {
                int id = wm.addNetwork(w);
                if (id < 0 || !wm.enableNetwork(id, true)) { result(key, "fail"); return; }
            }
            verify(ssid, key, pass != null, 0);
        } catch (Throwable t) {
            Slog.w(TAG, "pusat kawalan: sertai wifi", t);
            result(key, "fail");
        }
    }

    private void connectId(int netId, String key) {
        WifiManager wm = c.getSystemService(WifiManager.class);
        try {
            if (!invokeConnect(wm, int.class, netId, key)) wm.enableNetwork(netId, true);
        } catch (Throwable t) {
            Slog.w(TAG, "pusat kawalan: sambung wifi", t);
            try { wm.enableNetwork(netId, true); } catch (Throwable ignored) { }
        }
    }

    /** WifiManager.connect(x, ActionListener) (API sistem) dengan pendengar proksi. */
    private boolean invokeConnect(WifiManager wm, Class<?> argType, Object arg, String key) {
        try {
            Class<?> l = Class.forName("android.net.wifi.WifiManager$ActionListener");
            Object listener = Proxy.newProxyInstance(l.getClassLoader(), new Class<?>[]{l}, (p, m, args) -> {
                if ("onFailure".equals(m.getName())) {
                    Slog.w(TAG, "pusat kawalan: wifi connect gagal " + (args != null && args.length > 0 ? args[0] : ""));
                    h.post(() -> result(key, "fail"));
                }
                return null;
            });
            wm.getClass().getMethod("connect", argType, l).invoke(wm, arg, listener);
            return true;
        } catch (Throwable t) {
            Slog.w(TAG, "pusat kawalan: connect()", t);
            return false;
        }
    }

    /** Semak hasil: disambung -> ok; kata laluan salah -> buang konfigurasi dan beritahu. */
    private void verify(String ssid, String key, boolean withPass, int round) {
        h.postDelayed(() -> {
            WifiManager wm = c.getSystemService(WifiManager.class);
            WifiInfo wi = wm.getConnectionInfo();
            if (wi != null && ssid.equals(unq(wi.getSSID())) && wi.getNetworkId() != -1
                    && wi.getSupplicantState() == android.net.wifi.SupplicantState.COMPLETED) {
                result(key, "ok");
                return;
            }
            WifiConfiguration cfg = null;
            List<WifiConfiguration> all = wm.getConfiguredNetworks();
            if (all != null) for (WifiConfiguration w : all) if (ssid.equals(unq(w.SSID))) cfg = w;
            if (withPass && cfg != null && wrongPassword(cfg)) {
                Slog.i(TAG, "pusat kawalan: kata laluan salah, konfigurasi dibuang");
                try { wm.removeNetwork(cfg.networkId); } catch (Throwable ignored) { }
                result(key, "wrong");
                return;
            }
            if (round < 4) verify(ssid, key, withPass, round + 1);
            else result(key, "fail");
        }, 4000);
    }

    private static boolean wrongPassword(WifiConfiguration w) {
        try {
            Object st = w.getClass().getMethod("getNetworkSelectionStatus").invoke(w);
            int reason = (Integer) st.getClass().getMethod("getNetworkSelectionDisableReason").invoke(st);
            int wrong = st.getClass().getField("DISABLED_BY_WRONG_PASSWORD").getInt(null);
            return reason == wrong;
        } catch (Throwable t) {
            return false;
        }
    }

    private void result(String key, String r) {
        reply.accept(new Intent(ControlCentre.LIST_ACTION).putExtra("kind", "wifi").putExtra("nonce", wifiNonce)
                .putExtra("result", r).putExtra("rkey", key));
        if (live(wifiLive)) push(true);
    }

    // ------------------------------------------------------------------ Bluetooth

    private BluetoothAdapter adapter() {
        BluetoothManager m = c.getSystemService(BluetoothManager.class);
        return m == null ? null : m.getAdapter();
    }

    void btList(String nonce, boolean scan) {
        btNonce = nonce;
        boolean fresh = !live(btLive);
        btLive = SystemClock.uptimeMillis() + LIVE_MS;
        if (fresh) { found.clear(); rssi.clear(); }
        sendBt(nonce);
        if (scan) discover();
    }

    void btStop() {
        btLive = 0;
        wifiLive = 0;
        BluetoothAdapter a = adapter();
        try { if (a != null && a.isDiscovering()) a.cancelDiscovery(); } catch (Throwable ignored) { }
    }

    private void discover() {
        BluetoothAdapter a = adapter();
        try { if (a != null && a.isEnabled() && !a.isDiscovering()) a.startDiscovery(); }
        catch (Throwable t) { Slog.w(TAG, "pusat kawalan: penemuan bt", t); }
    }

    static String btKey(String addr) {
        return Integer.toHexString(("cusrom" + addr).hashCode());
    }

    private static boolean connected(BluetoothDevice d) {
        try { return (Boolean) d.getClass().getMethod("isConnected").invoke(d); }
        catch (Throwable t) { return false; }
    }

    private static int battery(BluetoothDevice d) {
        try { return (Integer) d.getClass().getMethod("getBatteryLevel").invoke(d); }
        catch (Throwable t) { return -1; }
    }

    private static String type(BluetoothDevice d) {
        try {
            BluetoothClass k = d.getBluetoothClass();
            if (k == null) return "other";
            switch (k.getMajorDeviceClass()) {
                case BluetoothClass.Device.Major.AUDIO_VIDEO: return "audio";
                case BluetoothClass.Device.Major.PHONE: return "phone";
                case BluetoothClass.Device.Major.COMPUTER: return "computer";
                case BluetoothClass.Device.Major.PERIPHERAL: return "input";
                case BluetoothClass.Device.Major.WEARABLE: return "watch";
                default: return "other";
            }
        } catch (Throwable t) {
            return "other";
        }
    }

    private static String name(BluetoothDevice d) {
        String n = null;
        try { n = d.getAlias(); } catch (Throwable ignored) { }
        if (n == null) try { n = d.getName(); } catch (Throwable ignored) { }
        return n;
    }

    private void sendBt(String nonce) {
        try {
            BluetoothAdapter a = adapter();
            Intent out = new Intent(ControlCentre.LIST_ACTION).putExtra("kind", "bt").putExtra("nonce", nonce);
            boolean on = a != null && a.isEnabled();
            out.putExtra("on", on);
            out.putExtra("scanning", on && a.isDiscovering());
            List<BluetoothDevice> mine = new ArrayList<>(), other = new ArrayList<>();
            Map<String, Boolean> conn = new HashMap<>();
            if (on) {
                if (a.getBondedDevices() != null) mine.addAll(a.getBondedDevices());
                for (BluetoothDevice d : mine) conn.put(d.getAddress(), connected(d));
                java.util.Set<String> bonded = new java.util.HashSet<>(conn.keySet());
                for (BluetoothDevice d : found.values())
                    if (!bonded.contains(d.getAddress()) && name(d) != null) other.add(d);
            }
            mine.sort((x, y) -> {
                boolean cx = conn.get(x.getAddress()), cy = conn.get(y.getAddress());
                if (cx != cy) return cx ? -1 : 1;
                String nx = name(x) == null ? "" : name(x), ny = name(y) == null ? "" : name(y);
                return nx.compareToIgnoreCase(ny);
            });
            other.sort((x, y) -> {
                Short rx = rssi.get(x.getAddress()), ry = rssi.get(y.getAddress());
                return (ry == null ? -200 : ry) - (rx == null ? -200 : rx);
            });
            List<BluetoothDevice> all = new ArrayList<>(mine.subList(0, Math.min(mine.size(), 12)));
            all.addAll(other.subList(0, Math.min(other.size(), 12)));
            int n = all.size();
            String[] nm = new String[n], ky = new String[n], tp = new String[n];
            boolean[] cn = new boolean[n], bd = new boolean[n], bonding = new boolean[n];
            int[] bat = new int[n];
            for (int k = 0; k < n; k++) {
                BluetoothDevice d = all.get(k);
                String nn = name(d);
                nm[k] = nn != null ? nn : d.getAddress();
                ky[k] = btKey(d.getAddress());
                Boolean cc = conn.get(d.getAddress());
                cn[k] = cc != null && cc;
                bd[k] = cc != null;
                bonding[k] = d.getBondState() == BluetoothDevice.BOND_BONDING;
                bat[k] = cn[k] ? battery(d) : -1;
                tp[k] = type(d);
            }
            out.putExtra("name", nm).putExtra("key", ky).putExtra("connected", cn).putExtra("bonded", bd)
                    .putExtra("bonding", bonding).putExtra("battery", bat).putExtra("type", tp);
            reply.accept(out);
        } catch (Throwable t) {
            Slog.w(TAG, "pusat kawalan: senarai bluetooth", t);
        }
    }

    private BluetoothDevice find(String key) {
        BluetoothAdapter a = adapter();
        if (a == null) return null;
        if (a.getBondedDevices() != null)
            for (BluetoothDevice b : a.getBondedDevices()) if (btKey(b.getAddress()).equals(key)) return b;
        for (BluetoothDevice b : found.values()) if (btKey(b.getAddress()).equals(key)) return b;
        return null;
    }

    /** bconn / bdisc / bpair. */
    void btTap(String act, String key) {
        BluetoothDevice d = find(key);
        if (d == null) { Slog.w(TAG, "pusat kawalan: peranti tidak dijumpai"); return; }
        try {
            if ("bpair".equals(act)) {
                BluetoothAdapter a = adapter();
                if (a != null && a.isDiscovering()) a.cancelDiscovery();
                Slog.i(TAG, "pusat kawalan: pasangkan -> " + d.createBond());
            } else {
                boolean con = "bconn".equals(act);
                Object r = d.getClass().getMethod(con ? "connect" : "disconnect").invoke(d);
                Slog.i(TAG, "pusat kawalan: bluetooth " + (con ? "sambung" : "putus") + " = " + r);
            }
        } catch (Throwable t) {
            Slog.w(TAG, "pusat kawalan: bluetooth " + act, t);
        }
        push(false);
    }
}
