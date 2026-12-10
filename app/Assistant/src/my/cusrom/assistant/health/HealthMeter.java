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
 * Ukuran kesihatan bateri melalui kiraan coulomb, sesuai untuk cas pendek dan tidak tetap.
 *
 * Kernel MediaTek lancelot tidak memberi kapasiti sebenar: charge_counter = paras% x 5020 (palsu)
 * dan charge_full = Qmax daemon gauge (kekal 5020 jika belum belajar). Jadi semasa mengecas kita
 * jumlahkan sendiri arus bersih yang masuk ke bateri (CURRENT_NOW).
 *
 * Setiap cas menjadi satu segmen, sependek mana pun (minimum naik 2%):
 *  - kiraan bermula pada detik peratus PERTAMA berubah selepas palam, dan berakhir pada detik peratus
 *    terakhir; cas sebelum/selepas detik dibuang, jadi tiada ralat separuh peratus di hujung;
 *  - arah arus dikekalkan (arah semasa nyahcas dipelajari), jadi bila telefon dipalam tetapi bateri
 *    sebenarnya susut, cas itu ditolak, bukan ditambah;
 *  - segmen tamat bila cabut, status bukan "mengecas" (had cas / bypass), peratus jatuh, data terputus,
 *    atau keluar julat 10%..90% (elak fasa voltan malar dan 'tahan 100%' UI).
 *
 *     kapasiti = jumlah mAh semua segmen terkini / jumlah peratus naiknya x 100
 *
 * Nisbah jumlah memberi berat ikut panjang segmen. Tetingkap: segmen terbaru sehingga 300% naik.
 * Bacaan dipapar bila jumlah >= 60% naik; julat ralat = ralat piawai berwajaran antara segmen.
 * Pensampelan menumpang siaran BATTERY_CHANGED (tiada wakelock, tiada kos bateri).
 */
public final class HealthMeter extends BroadcastReceiver {
    static final String TAG = "CusRomHealth";
    public static final int DESIGN_MAH = 5020;           // POWER_SUPPLY_PROP_CHARGE_FULL_DESIGN kernel
    static final int MIN_LEVEL = 10, MAX_LEVEL = 90, MIN_SPAN = 2;
    /** Jumlah peratus naik minimum sebelum bacaan dipapar, dan saiz tetingkap terkini. */
    public static final int READY_SPAN = 60, WINDOW_SPAN = 300;
    private static final int MAX_SEGS = 150;
    static final long MAX_GAP_MS = 10 * 60_000L;          // lompang sampel -> sesi tak sah

    private static HealthMeter sInstance;
    private final Context ctx;
    private final BatteryManager bm;

    // segmen semasa: active = dipalam & mengecas dalam julat; anchored = detik peratus pertama dilihat
    private boolean active, anchored;
    private int startLevel, lastLevel, tickLevel;
    private double mah, pending;    // mah: antara detik startLevel..lastLevel; pending: sejak detik terakhir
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
        IntentFilter sf = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        sf.addAction(Intent.ACTION_SCREEN_ON);
        c.getApplicationContext().registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context x, Intent i) {
                try { sInstance.screen(Intent.ACTION_SCREEN_ON.equals(i.getAction())); } catch (Exception e) { Log.w(TAG, "skrin", e); }
            }
        }, sf, Context.RECEIVER_NOT_EXPORTED);
    }

    // ------------------------------------------------------------------ tidur & pembetulan gauge
    /*
     * Gauge MediaTek mengira peratus dengan kiraan coulomb terhadap Qmax; selepas rehat panjang ia
     * membaca voltan litar terbuka (OCV) dan MEMBETULKAN peratus — nampak seperti "jatuh 2% tiba-tiba".
     * Kita bezakan: jika peratus jatuh >= 2 dalam 3 minit selepas skrin hidup tetapi cas yang benar-benar
     * keluar (arus x masa) < 30% daripada jumlah itu, ia pembetulan gauge, bukan kehabisan sebenar.
     */
    private long offAt, onAt;
    private int offLevel = -1, onLevel = -1, curLevel = -1;
    private double usedSinceOn;      // mAh keluar sejak skrin hidup
    private long lastDisT;
    private double lastDisMa;

    private void screen(boolean on) {
        long now = SystemClock.elapsedRealtime();
        if (!on) {
            offAt = now; offLevel = curLevel; onAt = 0;
        } else {
            onAt = now; onLevel = curLevel; usedSinceOn = 0; lastDisT = now; lastDisMa = currentMa();
            if (offLevel >= 0 && offAt > 0 && curLevel >= 0) {
                long mins = (now - offAt) / 60000;
                if (mins >= 30) saveSleep(mins, offLevel, curLevel);
            }
        }
    }

    private void trackDischarge(int level, boolean plugged) {
        curLevel = level;
        if (plugged || onAt == 0) return;
        long now = SystemClock.elapsedRealtime();
        double ma = currentMa();
        if (now - lastDisT < MAX_GAP_MS) usedSinceOn += (lastDisMa + ma) / 2.0 * (now - lastDisT) / 3_600_000.0;
        lastDisT = now; lastDisMa = ma;
        if (now - onAt > 3 * 60_000L || onLevel < 0) return;
        int drop = onLevel - level;
        if (drop >= 2) {
            double expected = drop * DESIGN_MAH / 100.0;
            if (usedSinceOn < expected * 0.3) saveCorrection(onLevel, level, (now - onAt) / 1000, usedSinceOn);
            onLevel = -1;  // satu rekod setiap kali bangun
        }
    }

    private void saveSleep(long mins, int from, int to) {
        try {
            JSONArray a = new JSONArray(prefs(ctx).getString("sleep", "[]"));
            a.put(new JSONObject().put("t", System.currentTimeMillis()).put("min", mins).put("from", from).put("to", to));
            while (a.length() > 14) a.remove(0);
            prefs(ctx).edit().putString("sleep", a.toString()).apply();
        } catch (Exception e) { Log.w(TAG, "tidur", e); }
    }

    private void saveCorrection(int from, int to, long sec, double used) {
        try {
            JSONArray a = new JSONArray(prefs(ctx).getString("corr", "[]"));
            a.put(new JSONObject().put("t", System.currentTimeMillis()).put("from", from).put("to", to)
                    .put("sec", sec).put("used", Math.round(used)));
            while (a.length() > 10) a.remove(0);
            prefs(ctx).edit().putString("corr", a.toString()).apply();
            Log.i(TAG, "pembetulan gauge " + from + "% -> " + to + "% dalam " + sec + " s, keluar " + Math.round(used) + " mAh");
        } catch (Exception e) { Log.w(TAG, "corr", e); }
    }

    /** {masa, minit tidur, dari%, ke%} 14 tidur terakhir (>= 30 min). */
    public static List<long[]> sleeps(Context c) { return rows(c, "sleep", "t", "min", "from", "to"); }

    /** Padam sejarah "semasa tidur". */
    public static void clearSleeps(Context c) { prefs(c).edit().remove("sleep").apply(); }

    /** {masa, dari%, ke%, saat, mAh keluar} pembetulan gauge terakhir. */
    public static List<long[]> corrections(Context c) { return rows(c, "corr", "t", "from", "to", "sec", "used"); }

    static List<long[]> rows(Context c, String key, String... f) {
        List<long[]> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs(c).getString(key, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                long[] r = new long[f.length];
                for (int k = 0; k < f.length; k++) r[k] = o.optLong(f[k]);
                out.add(r);
            }
        } catch (Exception ignored) { }
        return out;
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
        int raw = rawUa();
        if (!plugged && raw != 0) learnSign(raw);
        double ma = inMa(raw);
        trackDischarge(level, plugged);

        if (!plugged || !charging || level < MIN_LEVEL || level > MAX_LEVEL) { finish(); return; }
        if (!active) {
            active = true; anchored = false; tickLevel = level; mah = 0; pending = 0; lastT = now; lastMa = ma;
            return;
        }
        long dt = now - lastT;
        if (dt > MAX_GAP_MS) { finish(); return; }              // data terputus -> tamatkan segmen
        pending += (lastMa + ma) / 2.0 * dt / 3_600_000.0;      // trapezoid mA x ms -> mAh (bertanda)
        lastT = now; lastMa = ma;
        if (level == tickLevel) return;
        if (level < tickLevel) {                                 // peratus jatuh semasa dipalam
            finish();
            return;
        }
        if (!anchored) {                                         // detik pertama: mula kira dari sini
            anchored = true; startLevel = level; mah = 0;
        } else {
            mah += pending;
        }
        pending = 0; tickLevel = level; lastLevel = level;
    }

    /** CURRENT_NOW mentah (uA), 0 jika tiada. */
    private int rawUa() {
        int ua = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
        return ua == Integer.MIN_VALUE ? 0 : ua;
    }

    /** Tanda arus semasa nyahcas (dicabut) dipelajari sekali; MTK lancelot: positif semasa nyahcas. */
    private void learnSign(int raw) {
        int sign = raw > 0 ? 1 : -1;
        if (prefs(ctx).getInt("dis_sign", 0) != sign && Math.abs(raw) > 50_000) {
            prefs(ctx).edit().putInt("dis_sign", sign).apply();
            Log.i(TAG, "tanda arus nyahcas: " + (sign > 0 ? "positif" : "negatif"));
        }
    }

    /** Arus bersih MASUK ke bateri dalam mA: positif = mengecas, negatif = bateri susut walaupun dipalam. */
    private double inMa(int raw) {
        int dis = prefs(ctx).getInt("dis_sign", 1);
        return -dis * raw / 1000.0;
    }

    /** Arus bersih ke bateri dalam mA (magnitud) untuk pengesan nyahcas. */
    private double currentMa() {
        return Math.abs(rawUa()) / 1000.0;
    }

    private void finish() {
        if (!active) return;
        active = false;
        if (!anchored) return;
        int span = lastLevel - startLevel;
        if (span < MIN_SPAN) return;
        int cap = (int) Math.round(mah * 100.0 / span);
        // segmen pendek lebih bising: had kewajaran lebih longgar, tetapi tolak yang mustahil
        if (cap < DESIGN_MAH * 0.4 || cap > DESIGN_MAH * 1.3) { Log.i(TAG, "abaikan segmen luar julat: " + startLevel + "->" + lastLevel + " " + cap); return; }
        try {
            JSONArray a = segsJson(ctx);
            a.put(new JSONObject().put("t", System.currentTimeMillis()).put("from", startLevel).put("to", lastLevel)
                    .put("in", Math.round(mah)));
            while (a.length() > MAX_SEGS) a.remove(0);
            prefs(ctx).edit().putString("segs", a.toString()).apply();
            Log.i(TAG, "segmen " + startLevel + "%->" + lastLevel + "%: " + Math.round(mah) + " mAh masuk -> " + cap + " mAh");
        } catch (Exception e) { Log.w(TAG, "simpan", e); }
    }

    // ------------------------------------------------------------------ untuk UI
    public static final class Session {
        public long t; public int from, to, in, cap;
    }

    /** Segmen lama (sebelum kaedah ini, "sessions") tidak dibawa: titik hujung dan arah arus tidak tepat. */
    static JSONArray segsJson(Context c) {
        SharedPreferences p = prefs(c);
        if (p.contains("sessions")) p.edit().remove("sessions").apply();
        try { return new JSONArray(p.getString("segs", "[]")); } catch (Exception e) { return new JSONArray(); }
    }

    /** Semua segmen tersimpan, lama ke baharu. */
    public static List<Session> sessions(Context c) {
        List<Session> out = new ArrayList<>();
        JSONArray a = segsJson(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            Session s = new Session();
            s.t = o.optLong("t"); s.from = o.optInt("from"); s.to = o.optInt("to"); s.in = o.optInt("in");
            int span = s.to - s.from;
            if (span <= 0) continue;
            s.cap = Math.round(s.in * 100f / span);
            out.add(s);
        }
        return out;
    }

    /** Anggaran semasa: kapasiti, ralat (mAh), jumlah peratus naik dalam tetingkap, bilangan segmen. */
    public static final class Estimate { public int mah = -1, errMah, span, count; }

    public static Estimate estimate(Context c) {
        Estimate e = new Estimate();
        List<Session> s = sessions(c);
        double in = 0, w = 0, w2 = 0;
        List<Session> used = new ArrayList<>();
        for (int i = s.size() - 1; i >= 0 && e.span < WINDOW_SPAN; i--) {
            Session x = s.get(i);
            int sp = x.to - x.from;
            in += x.in; e.span += sp; w2 += (double) sp * sp; used.add(x);
        }
        e.count = used.size();
        if (e.span <= 0) return e;
        double cap = in * 100.0 / e.span;
        e.mah = (int) Math.round(cap);
        // ralat piawai purata berwajaran: varians berwajaran x sum(w^2) / (sum w)^2
        w = e.span;
        double var = 0;
        for (Session x : used) var += (x.to - x.from) * Math.pow(x.cap - cap, 2);
        var /= w;
        e.errMah = (int) Math.round(Math.sqrt(var * w2) / w);
        return e;
    }

    /** Kapasiti terukur (mAh) bila data cukup, atau -1. */
    public static int measuredMah(Context c) {
        Estimate e = estimate(c);
        return e.span >= READY_SPAN ? e.mah : -1;
    }

    public static int healthPct(Context c) {
        int m = measuredMah(c);
        return m <= 0 ? -1 : Math.min(100, Math.round(m * 100f / DESIGN_MAH));
    }

    public static void reset(Context c) { prefs(c).edit().remove("sessions").remove("segs").apply(); }

    /** Segmen yang sedang berjalan selepas detik pertama: {dari%, kini%, mAh masuk} atau null. */
    public int[] live() { return active && anchored ? new int[]{startLevel, lastLevel, (int) Math.round(mah)} : null; }
}
