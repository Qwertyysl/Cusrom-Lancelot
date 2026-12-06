package my.cusrom.assistant.health;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.BatteryManager;
import android.os.SystemClock;
import android.util.Log;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Ukuran kesihatan bateri SEBENAR melalui kiraan coulomb.
 *
 * Kernel MediaTek lancelot tidak memberi kapasiti sebenar: charge_counter = paras% x 5020 (palsu)
 * dan charge_full = Qmax daemon gauge (kekal 5020 jika belum belajar). Jadi semasa mengecas kita
 * jumlahkan sendiri arus yang masuk ke bateri (CURRENT_NOW, bersih selepas penggunaan phone):
 *
 *     kapasiti (mAh) = jumlah cas masuk (mAh) / (peratus naik / 100)
 *
 * Hanya julat 15%..90% digunakan (elak fasa voltan malar & 'tahan 100%' UI) dan sesi mesti naik
 * sekurang-kurangnya 20%. Kesihatan = median 5 sesi terakhir / kapasiti reka bentuk.
 * Pensampelan menumpang siaran BATTERY_CHANGED (tiada wakelock, tiada kos bateri).
 */
public final class HealthMeter extends BroadcastReceiver {
    static final String TAG = "CusRomHealth";
    public static final int DESIGN_MAH = 5020;           // POWER_SUPPLY_PROP_CHARGE_FULL_DESIGN kernel
    static final int MIN_LEVEL = 15, MAX_LEVEL = 90, MIN_SPAN = 20;
    static final long MAX_GAP_MS = 10 * 60_000L;          // lompang sampel -> sesi tak sah

    private static HealthMeter sInstance;
    private final Context ctx;
    private final BatteryManager bm;

    // sesi semasa
    private boolean active;
    private int startLevel, lastLevel;
    private double mah;
    private long lastT;
    private double lastMa;

    private HealthMeter(Context c) {
        ctx = c.getApplicationContext();
        bm = ctx.getSystemService(BatteryManager.class);
    }

    public static synchronized void start(Context c) {
        if (sInstance != null) return;
        sInstance = new HealthMeter(c);
        c.getApplicationContext().registerReceiver(sInstance,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED), Context.RECEIVER_NOT_EXPORTED);
    }

    public static HealthMeter get() { return sInstance; }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("health", Context.MODE_PRIVATE); }

    @Override
    public void onReceive(Context c, Intent b) {
        try { step(b); } catch (Exception e) { Log.w(TAG, "step", e); }
    }

    private void step(Intent b) {
        int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / Math.max(1, b.getIntExtra(BatteryManager.EXTRA_SCALE, 100));
        boolean plugged = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
        boolean charging = b.getIntExtra(BatteryManager.EXTRA_STATUS, 0) == BatteryManager.BATTERY_STATUS_CHARGING;
        long now = SystemClock.elapsedRealtime();
        double ma = currentMa();

        if (!plugged || !charging || ma <= 0) { finish(); return; }
        if (!active) {
            if (level > MAX_LEVEL - MIN_SPAN) return;          // terlalu tinggi untuk sesi sah
            if (level < MIN_LEVEL) return;                      // tunggu masuk julat
            active = true; startLevel = level; lastLevel = level; mah = 0; lastT = now; lastMa = ma;
            return;
        }
        long dt = now - lastT;
        if (dt > MAX_GAP_MS) { active = false; return; }        // data terputus -> buang
        mah += (lastMa + ma) / 2.0 * dt / 3_600_000.0;          // trapezoid mA x ms -> mAh
        lastT = now; lastMa = ma; lastLevel = level;
        if (level >= MAX_LEVEL) finish();
    }

    /** Arus bersih ke bateri dalam mA (positif semasa cas). MTK: tanda negatif semasa cas. */
    private double currentMa() {
        int ua = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
        if (ua == Integer.MIN_VALUE || ua == 0) return 0;
        return Math.abs(ua) / 1000.0;
    }

    private void finish() {
        if (!active) return;
        active = false;
        int span = lastLevel - startLevel;
        if (span < MIN_SPAN) return;
        int cap = (int) Math.round(mah * 100.0 / span);
        if (cap < DESIGN_MAH * 0.4 || cap > DESIGN_MAH * 1.2) { Log.i(TAG, "abaikan sesi luar julat: " + cap); return; }
        try {
            JSONArray a = sessionsJson(ctx);
            JSONObject o = new JSONObject();
            o.put("t", System.currentTimeMillis()).put("from", startLevel).put("to", lastLevel)
                    .put("in", Math.round(mah)).put("cap", cap);
            a.put(o);
            while (a.length() > 10) a.remove(0);
            prefs(ctx).edit().putString("sessions", a.toString()).apply();
            Log.i(TAG, "sesi " + startLevel + "%->" + lastLevel + "%: " + Math.round(mah) + " mAh masuk -> " + cap + " mAh");
        } catch (Exception e) { Log.w(TAG, "simpan", e); }
    }

    // ------------------------------------------------------------------ untuk UI
    public static final class Session { public long t; public int from, to, in, cap; }

    static JSONArray sessionsJson(Context c) {
        try { return new JSONArray(prefs(c).getString("sessions", "[]")); } catch (Exception e) { return new JSONArray(); }
    }

    public static List<Session> sessions(Context c) {
        List<Session> out = new ArrayList<>();
        JSONArray a = sessionsJson(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            Session s = new Session();
            s.t = o.optLong("t"); s.from = o.optInt("from"); s.to = o.optInt("to");
            s.in = o.optInt("in"); s.cap = o.optInt("cap");
            out.add(s);
        }
        return out;
    }

    /** Median kapasiti 5 sesi terakhir (mAh), atau -1 jika tiada data. */
    public static int measuredMah(Context c) {
        List<Session> s = sessions(c);
        if (s.isEmpty()) return -1;
        List<Integer> caps = new ArrayList<>();
        for (int i = Math.max(0, s.size() - 5); i < s.size(); i++) caps.add(s.get(i).cap);
        Collections.sort(caps);
        int n = caps.size();
        return n % 2 == 1 ? caps.get(n / 2) : (caps.get(n / 2 - 1) + caps.get(n / 2)) / 2;
    }

    public static int healthPct(Context c) {
        int m = measuredMah(c);
        return m <= 0 ? -1 : Math.min(100, Math.round(m * 100f / DESIGN_MAH));
    }

    public static void reset(Context c) { prefs(c).edit().remove("sessions").apply(); }

    /** Sesi yang sedang berjalan: {dari%, kini%, mAh masuk} atau null. */
    public int[] live() { return active ? new int[]{startLevel, lastLevel, (int) Math.round(mah)} : null; }
}
