package com.android.server.cusrom;

import android.content.Context;
import android.net.metrics.INetdEventListener;
import android.os.Handler;
import android.os.IBinder;
import android.os.Parcel;
import android.provider.Settings;
import android.util.Slog;
import android.util.SparseIntArray;
import java.util.Calendar;
import java.util.Iterator;
import java.util.Map;
import java.util.TreeMap;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Statistik Private DNS: kira carian DNS sistem & yang disekat (jawapan 0.0.0.0 / ::, cara
 * AdGuard dan seumpamanya menyekat iklan/penjejak). Didaftar terus dengan DnsResolver
 * (registerEventListener menerima banyak pendengar: tiada slot yang dirampas).
 * Hanya kiraan disimpan (ikut hari & uid); nama domain tidak pernah disimpan.
 * Disiar ke Settings.Global cusrom_dns_stats (JSON) untuk halaman DNS Assistant.
 */
final class DnsStats extends INetdEventListener.Stub {
    private static final String TAG = "CusRomDns";
    static final String KEY = "cusrom_dns_stats";
    private static final int KEEP_DAYS = 30, TOP_UIDS = 15;
    private static final long FLUSH_MS = 10 * 60_000;
    /** Ditulis oleh halaman DNS Assistant bila dibuka: simpan segera supaya angka terkini. */
    static final String KEY_FLUSH = "cusrom_dns_flush";

    private final Context c;
    private final Handler h;
    /** hari (yyyymmdd) -> [jumlah, disekat] dan uid -> disekat */
    private final TreeMap<Integer, long[]> days = new TreeMap<>();
    private final TreeMap<Integer, SparseIntArray> byUid = new TreeMap<>();
    private long since, allBlocked;
    private boolean dirty, posted;

    DnsStats(Context c, Handler h) { this.c = c; this.h = h; }

    void start() {
        load();
        c.getContentResolver().registerContentObserver(Settings.Global.getUriFor(KEY_FLUSH), false,
                new android.database.ContentObserver(h) {
                    @Override public void onChange(boolean self) { flush(); }
                });
        try {
            Object sm = Class.forName("android.os.ServiceManager").getMethod("getService", String.class)
                    .invoke(null, "dnsresolver");
            IBinder b = (IBinder) sm;
            if (b == null) { Slog.w(TAG, "dnsresolver tiada"); return; }
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            try {
                d.writeInterfaceToken("android.net.IDnsResolver");
                d.writeStrongBinder(this);
                // IDnsResolver: isAlive() = 1, registerEventListener() = 2
                b.transact(IBinder.FIRST_CALL_TRANSACTION + 1, d, r, 0);
                r.readException();
                Slog.i(TAG, "pendengar DNS didaftar");
            } finally { d.recycle(); r.recycle(); }
        } catch (Throwable t) { Slog.w(TAG, "daftar pendengar DNS", t); }
    }

    private static int today() {
        Calendar k = Calendar.getInstance();
        return k.get(Calendar.YEAR) * 10000 + (k.get(Calendar.MONTH) + 1) * 100 + k.get(Calendar.DAY_OF_MONTH);
    }

    private static boolean blocked(String[] ips, int count) {
        if (ips == null || ips.length == 0 || count <= 0) return false;
        for (String ip : ips) if (!"0.0.0.0".equals(ip) && !"::".equals(ip)) return false;
        return true;
    }

    @Override
    public void onDnsEvent(int netId, int eventType, int returnCode, int latencyMs, String hostname,
            String[] ips, int count, int uid) {
        boolean blk = blocked(ips, count);
        synchronized (this) {
            int day = today();
            long[] v = days.get(day);
            if (v == null) { v = new long[3]; days.put(day, v); trim(); }
            v[0]++;
            if (returnCode != 0) v[2]++;
            if (blk) {
                v[1]++;
                allBlocked++;
                SparseIntArray u = byUid.get(day);
                if (u == null) { u = new SparseIntArray(); byUid.put(day, u); }
                u.put(uid, u.get(uid) + 1);
            }
            dirty = true;
            if (!posted) { posted = true; h.postDelayed(this::flush, FLUSH_MS); }
        }
    }

    private void trim() {
        while (days.size() > KEEP_DAYS) days.remove(days.firstKey());
        while (byUid.size() > KEEP_DAYS) byUid.remove(byUid.firstKey());
    }

    private void flush() {
        String s;
        synchronized (this) {
            posted = false;
            if (!dirty) return;
            dirty = false;
            s = toJson();
            long[] t = days.get(today());
            if (t != null) Slog.i(TAG, "hari ini: carian " + t[0] + ", disekat " + t[1] + ", gagal/tiada jawapan " + t[2]);
        }
        try { Settings.Global.putString(c.getContentResolver(), KEY, s); }
        catch (Throwable t) { Slog.w(TAG, "simpan", t); }
    }

    /** {"since":ms,"all":n,"d":{"20261208":[jumlah,disekat,gagal,{"uid":n,...}]}} (uid teratas sahaja) */
    private String toJson() {
        try {
            JSONObject o = new JSONObject(), d = new JSONObject();
            o.put("since", since);
            o.put("all", allBlocked);
            for (Map.Entry<Integer, long[]> e : days.entrySet()) {
                JSONArray a = new JSONArray();
                a.put(e.getValue()[0]);
                a.put(e.getValue()[1]);
                a.put(e.getValue()[2]);
                JSONObject u = new JSONObject();
                SparseIntArray s = byUid.get(e.getKey());
                if (s != null) {
                    // simpan TOP_UIDS teratas hari itu
                    int n = s.size();
                    boolean[] used = new boolean[n];
                    for (int k = 0; k < Math.min(TOP_UIDS, n); k++) {
                        int best = -1;
                        for (int i = 0; i < n; i++) if (!used[i] && (best < 0 || s.valueAt(i) > s.valueAt(best))) best = i;
                        used[best] = true;
                        u.put(String.valueOf(s.keyAt(best)), s.valueAt(best));
                    }
                }
                a.put(u);   // indeks 3
                d.put(String.valueOf(e.getKey()), a);
            }
            o.put("d", d);
            return o.toString();
        } catch (Exception e) { return null; }
    }

    private void load() {
        since = System.currentTimeMillis();
        try {
            String s = Settings.Global.getString(c.getContentResolver(), KEY);
            if (s == null) return;
            JSONObject o = new JSONObject(s);
            since = o.optLong("since", since);
            allBlocked = o.optLong("all", 0);
            JSONObject d = o.optJSONObject("d");
            if (d == null) return;
            for (Iterator<String> it = d.keys(); it.hasNext(); ) {
                String k = it.next();
                JSONArray a = d.getJSONArray(k);
                int day = Integer.parseInt(k);
                days.put(day, new long[]{a.optLong(0), a.optLong(1), a.optLong(2)});
                JSONObject u = a.optJSONObject(3);
                if (u != null) {
                    SparseIntArray su = new SparseIntArray();
                    for (Iterator<String> j = u.keys(); j.hasNext(); ) {
                        String uk = j.next();
                        su.put(Integer.parseInt(uk), u.optInt(uk));
                    }
                    byUid.put(day, su);
                }
            }
            trim();
        } catch (Throwable t) { Slog.w(TAG, "muat", t); }
    }

    // ---- peristiwa lain tidak digunakan
    @Override public void onPrivateDnsValidationEvent(int n, String ip, String host, boolean ok) { }
    @Override public void onConnectEvent(int n, int e, int l, String ip, int p, int uid) { }
    @Override public void onWakeupEvent(String p, int u, int e, int i, byte[] hw, String s, String d, int sp, int dp, long t) { }
    @Override public void onTcpSocketStatsEvent(int[] a, int[] b, int[] c2, int[] d, int[] e) { }
    @Override public void onNat64PrefixEvent(int n, boolean a, String p, int l) { }
    // versi/hash sebenar dari kelas framework (medan tersembunyi: refleksi)
    @Override public int getInterfaceVersion() {
        try { return INetdEventListener.class.getField("VERSION").getInt(null); } catch (Throwable t) { return -1; }
    }
    @Override public String getInterfaceHash() {
        try { return (String) INetdEventListener.class.getField("HASH").get(null); } catch (Throwable t) { return "notfrozen"; }
    }
}
