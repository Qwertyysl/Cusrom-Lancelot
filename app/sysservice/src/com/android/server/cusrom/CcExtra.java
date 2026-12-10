package com.android.server.cusrom;

import android.app.AppOpsManager;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Process;
import android.telephony.ServiceState;
import android.telephony.SignalStrength;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.util.Slog;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;

/**
 * Status tambahan kepala Pusat Kawalan (dalam system_server, jadi Assistant tidak perlu kebenaran
 * telefon / AppOps): setiap SIM aktif, hotspot, dan app yang sedang guna kamera, mikrofon atau
 * lokasi (penapis sama seperti penunjuk privasi SystemUI). Semua ralat ditangkap: tiada apa-apa
 * di sini boleh menjatuhkan system_server.
 */
final class CcExtra {
    private static final String TAG = CusRomGestureService.TAG;
    /** AppOpsManager.OP_FLAGS_ALL (SELF | TRUSTED/UNTRUSTED PROXY | TRUSTED/UNTRUSTED PROXIED). */
    private static final int OP_FLAGS_ALL = 0x1F;
    /** SystemUI: op lokasi yang "dicatat" dikira aktif 10 s selepas akses terakhir. */
    private static final long LOC_NOTED_MS = 10_000;
    private static final String[] OPS_CAM = {AppOpsManager.OPSTR_CAMERA, "android:phone_call_camera"};
    private static final String[] OPS_MIC = {AppOpsManager.OPSTR_RECORD_AUDIO, "android:phone_call_microphone"};
    private static final String[] OPS_LOC = {AppOpsManager.OPSTR_FINE_LOCATION, AppOpsManager.OPSTR_COARSE_LOCATION,
            AppOpsManager.OPSTR_MONITOR_HIGH_POWER_LOCATION};

    private CcExtra() { }

    /** SIM aktif: nama operator, jenis rangkaian, tahap isyarat (0-4), ada servis; SIM data dahulu. */
    static void sims(Context c, Intent out) {
        try {
            SubscriptionManager sm = c.getSystemService(SubscriptionManager.class);
            TelephonyManager tm = c.getSystemService(TelephonyManager.class);
            List<SubscriptionInfo> l = sm == null ? null : sm.getActiveSubscriptionInfoList();
            if (l == null || tm == null) return;
            int data = SubscriptionManager.getActiveDataSubscriptionId();
            List<SubscriptionInfo> ord = new ArrayList<>();
            for (SubscriptionInfo s : l) if (s.getSubscriptionId() == data) ord.add(s);
            for (SubscriptionInfo s : l) if (s.getSubscriptionId() != data) ord.add(s);
            int n = Math.min(2, ord.size());
            String[] name = new String[n], net = new String[n];
            int[] lvl = new int[n];
            boolean[] svc = new boolean[n];
            for (int i = 0; i < n; i++) {
                SubscriptionInfo s = ord.get(i);
                TelephonyManager t = tm.createForSubscriptionId(s.getSubscriptionId());
                String op = t.getNetworkOperatorName();
                if (op == null || op.isEmpty()) op = s.getCarrierName() == null ? "" : s.getCarrierName().toString();
                name[i] = op;
                ServiceState ss = t.getServiceState();
                svc[i] = ss != null && ss.getState() == ServiceState.STATE_IN_SERVICE;
                net[i] = !svc[i] ? "" : CcNet.gen(s.getSubscriptionId() == data ? t.getDataNetworkType() : t.getVoiceNetworkType());
                SignalStrength st = t.getSignalStrength();
                lvl[i] = st == null || !svc[i] ? 0 : st.getLevel();
            }
            out.putExtra("simName", name).putExtra("simNet", net).putExtra("simLvl", lvl).putExtra("simSvc", svc)
                    .putExtra("simData", !ord.isEmpty() && ord.get(0).getSubscriptionId() == data);
        } catch (Throwable t) { Slog.w(TAG, "pusat kawalan: status sim", t); }
    }

    static boolean hotspotOn(Context c) {
        try {
            WifiManager wm = c.getSystemService(WifiManager.class);
            return (Boolean) wm.getClass().getMethod("isWifiApEnabled").invoke(wm);
        } catch (Throwable t) { return false; }
    }

    /** Hidup/mati hotspot Wi-Fi melalui TetheringManager (TETHERING_WIFI = 0). */
    static void setHotspot(Context c, boolean on) {
        try {
            Object tm = c.getSystemService("tethering");
            if (tm == null) { Slog.w(TAG, "pusat kawalan: hotspot, tiada TetheringManager"); return; }
            if (!on) {
                tm.getClass().getMethod("stopTethering", int.class).invoke(tm, 0);
                return;
            }
            Class<?> cb = Class.forName("android.net.TetheringManager$StartTetheringCallback");
            Object proxy = Proxy.newProxyInstance(cb.getClassLoader(), new Class<?>[]{cb}, (p, m, a) -> {
                try {
                    if ("onTetheringFailed".equals(m.getName())) {
                        Slog.w(TAG, "pusat kawalan: hotspot gagal, kod " + (a != null && a.length > 0 ? a[0] : "?"));
                    } else if ("onTetheringStarted".equals(m.getName())) {
                        Slog.i(TAG, "pusat kawalan: hotspot hidup");
                    }
                } catch (Throwable ignored) { }
                if ("hashCode".equals(m.getName())) return System.identityHashCode(p);
                if ("equals".equals(m.getName())) return a != null && a.length > 0 && p == a[0];
                if ("toString".equals(m.getName())) return "CcHotspot";
                return null;
            });
            // panggilan balik dari benang binder: sebarang ralat ditelan, bukan menjatuhkan system_server
            Executor ex = r -> { try { r.run(); } catch (Throwable t) { Slog.w(TAG, "pusat kawalan: hotspot", t); } };
            tm.getClass().getMethod("startTethering", int.class, Executor.class, cb).invoke(tm, 0, ex, proxy);
        } catch (Throwable t) { Slog.w(TAG, "pusat kawalan: hotspot", t); }
    }

    /**
     * App pengguna yang sedang guna kamera (c), mikrofon (m) atau lokasi (l): "pkg|cml". Seperti
     * SystemUI: kamera/mikrofon aktif, lokasi aktif atau dicatat dalam 10 s, dan hanya pakej yang
     * PermissionManager benarkan untuk penunjuk (app sistem tersembunyi).
     */
    static void privacy(Context c, Intent out) {
        try {
            AppOpsManager ao = c.getSystemService(AppOpsManager.class);
            String[] all = new String[OPS_CAM.length + OPS_MIC.length + OPS_LOC.length];
            System.arraycopy(OPS_CAM, 0, all, 0, OPS_CAM.length);
            System.arraycopy(OPS_MIC, 0, all, OPS_CAM.length, OPS_MIC.length);
            System.arraycopy(OPS_LOC, 0, all, OPS_CAM.length + OPS_MIC.length, OPS_LOC.length);
            List<?> pk = (List<?>) ao.getClass().getMethod("getPackagesForOps", String[].class).invoke(ao, (Object) all);
            if (pk == null) return;
            long now = System.currentTimeMillis();
            Map<String, StringBuilder> use = new LinkedHashMap<>();
            Method show = null;
            try {
                show = Class.forName("android.permission.PermissionManager")
                        .getMethod("shouldShowPackageForIndicatorCached", Context.class, String.class);
            } catch (Throwable ignored) { }
            for (Object p : pk) {
                String pkg = (String) p.getClass().getMethod("getPackageName").invoke(p);
                int uid = (Integer) p.getClass().getMethod("getUid").invoke(p);
                if (pkg == null || uid < Process.FIRST_APPLICATION_UID) continue;
                List<?> ops = (List<?>) p.getClass().getMethod("getOps").invoke(p);
                for (Object o : ops) {
                    String op = (String) o.getClass().getMethod("getOpStr").invoke(o);
                    boolean run = (Boolean) o.getClass().getMethod("isRunning").invoke(o);
                    char k = has(OPS_CAM, op) ? 'c' : has(OPS_MIC, op) ? 'm' : 'l';
                    if (!run && k == 'l' && !AppOpsManager.OPSTR_MONITOR_HIGH_POWER_LOCATION.equals(op)) {
                        long at = (Long) o.getClass().getMethod("getLastAccessTime", int.class).invoke(o, OP_FLAGS_ALL);
                        run = at > 0 && now - at < LOC_NOTED_MS;
                    }
                    if (!run) continue;
                    // lokasi: app pengguna sahaja (perkhidmatan lokasi sistem / Play Services sentiasa aktif)
                    if (k == 'l' && sysApp(c, pkg)) continue;
                    if (show != null && !(Boolean) show.invoke(null, c, pkg)) continue;
                    StringBuilder b = use.get(pkg);
                    if (b == null) use.put(pkg, b = new StringBuilder());
                    if (b.indexOf(String.valueOf(k)) < 0) b.append(k);
                }
            }
            if (use.isEmpty()) return;
            String[] r = new String[use.size()];
            int i = 0;
            for (Map.Entry<String, StringBuilder> e : use.entrySet()) r[i++] = e.getKey() + "|" + e.getValue();
            out.putExtra("priv", r);
        } catch (Throwable t) { Slog.w(TAG, "pusat kawalan: status privasi", t); }
    }

    private static boolean sysApp(Context c, String pkg) {
        try {
            int f = c.getPackageManager().getApplicationInfo(pkg, 0).flags;
            return (f & (android.content.pm.ApplicationInfo.FLAG_SYSTEM
                    | android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
        } catch (Throwable t) { return true; }
    }

    private static boolean has(String[] a, String s) {
        for (String x : a) if (x.equals(s)) return true;
        return false;
    }
}
