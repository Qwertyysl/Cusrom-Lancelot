package my.cusrom.assistant.opt;

import android.app.ActivityManager;
import android.app.usage.StorageStats;
import android.app.usage.StorageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.BatteryManager;
import android.os.Debug;
import android.os.Environment;
import android.os.Process;
import android.os.StatFs;
import android.os.storage.StorageManager;
import android.provider.Settings;
import android.util.Log;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import my.cusrom.assistant.helper.Features;

/**
 * CusRom Optimize: skor kesihatan, cache semua app, app latar, RAM setiap app.
 * Semua kerja berat (cache, RAM) mesti dipanggil dari thread latar.
 */
public final class Optimizer {
    static final String TAG = "CusRomOpt";
    private static final String KEEP = "opt_keep";
    private Optimizer() { }

    // ---------------------------------------------------------------- ukuran

    public static final class Snapshot {
        public long ramTotal, ramAvail, storTotal, storFree, cache = -1;
        public int battLevel, battHealth, tempC;
        public int bgApps;
        public int score() {
            float ram = ramTotal == 0 ? 0.5f : Math.min(1f, (ramAvail / (float) ramTotal) / 0.45f);
            float st = storTotal == 0 ? 0.5f : Math.min(1f, (storFree / (float) storTotal) / 0.30f);
            float ca = cache < 0 ? 0.7f : 1f - Math.max(0f, Math.min(1f, (cache - 200e6f) / 1.8e9f));
            float bh = battHealth <= 0 ? 0.85f : Math.min(1f, battHealth / 100f);
            float tp = 1f - Math.max(0f, Math.min(1f, (tempC - 35) / 10f));
            return Math.round(100 * (0.30f * ram + 0.25f * st + 0.15f * ca + 0.20f * bh + 0.10f * tp));
        }
    }

    /** Ukuran pantas (tanpa cache): sesuai untuk thread UI. */
    public static Snapshot quick(Context c) {
        Snapshot s = new Snapshot();
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        c.getSystemService(ActivityManager.class).getMemoryInfo(mi);
        s.ramTotal = mi.totalMem;
        s.ramAvail = mi.availMem;
        StatFs fs = new StatFs(Environment.getDataDirectory().getPath());
        s.storTotal = fs.getTotalBytes();
        s.storFree = fs.getAvailableBytes();
        Intent bi = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        s.battLevel = bi == null ? 0 : bi.getIntExtra(BatteryManager.EXTRA_LEVEL, 0);
        s.tempC = bi == null ? 30 : bi.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300) / 10;
        try { s.battHealth = my.cusrom.assistant.health.HealthMeter.healthPct(c); } catch (Exception ignored) { }
        return s;
    }

    /** Jumlah cache semua app (StorageStatsManager; perlu PACKAGE_USAGE_STATS). Thread latar. */
    private static long sCache = -1, sCacheAt;

    public static long cacheBytes(Context c) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (sCache >= 0 && now - sCacheAt < 60_000) return sCache;   // laman utama: tak imbas setiap kali dibuka
        long v = scanCache(c);
        sCache = v; sCacheAt = now;
        return v;
    }

    private static long scanCache(Context c) {
        StorageStatsManager sm = c.getSystemService(StorageStatsManager.class);
        long total = 0;
        for (ApplicationInfo ai : c.getPackageManager().getInstalledApplications(0)) {
            try {
                StorageStats st = sm.queryStatsForPackage(StorageManager.UUID_DEFAULT, ai.packageName, Process.myUserHandle());
                total += st.getCacheBytes();
            } catch (Exception ignored) { }
        }
        return total;
    }

    // ---------------------------------------------------------------- tindakan

    /**
     * Kosongkan cache semua app (PackageManager.freeStorageAndNotify, CLEAR_APP_CACHE).
     * Sasaran ruang bebas = maksimum -> installd buang cache setiap app. Pulangkan bait dibebaskan.
     */
    public static long clearCache(Context c) {
        long before = new StatFs(Environment.getDataDirectory().getPath()).getAvailableBytes();
        try {
            PackageManager pm = c.getPackageManager();
            Class<?> obs = Class.forName("android.content.pm.IPackageDataObserver");
            pm.getClass().getMethod("freeStorageAndNotify", String.class, long.class, obs)
                    .invoke(pm, null, Long.MAX_VALUE, null);
            Thread.sleep(2500);   // panggilan tak segerak (pengendali PMS); tiada pemerhati
        } catch (Throwable t) {
            Log.w(TAG, "clearCache", t);
        }
        sCache = -1;
        long after = new StatFs(Environment.getDataDirectory().getPath()).getAvailableBytes();
        return Math.max(0, after - before);
    }

    /** Pakej yang tidak boleh ditutup: pelancar, papan kekunci, kertas dinding, diri sendiri, dikecualikan. */
    static Set<String> protectedPkgs(Context c) {
        Set<String> p = new HashSet<>(keep(c));
        p.add(c.getPackageName());
        p.add("android");
        p.add("com.android.systemui");
        p.add("com.android.phone");
        PackageManager pm = c.getPackageManager();
        ResolveInfo home = pm.resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0);
        if (home != null && home.activityInfo != null) p.add(home.activityInfo.packageName);
        String ime = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        if (ime != null && ime.contains("/")) p.add(ime.substring(0, ime.indexOf('/')));
        try {
            android.app.WallpaperInfo wi = android.app.WallpaperManager.getInstance(c).getWallpaperInfo();
            if (wi != null) p.add(wi.getPackageName());
        } catch (Exception ignored) { }
        return p;
    }

    /** App latar yang tidak diperlukan: proses cache (tiada UI, tiada servis aktif), tidak dilindungi. */
    public static List<String> backgroundApps(Context c) {
        Set<String> prot = protectedPkgs(c);
        Set<String> out = new HashSet<>();
        List<ActivityManager.RunningAppProcessInfo> ps = c.getSystemService(ActivityManager.class).getRunningAppProcesses();
        if (ps != null) for (ActivityManager.RunningAppProcessInfo p : ps) {
            if (p.importance < ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED || p.pkgList == null) continue;
            if (p.uid < Process.FIRST_APPLICATION_UID) continue;
            for (String pkg : p.pkgList) if (!prot.contains(pkg)) out.add(pkg);
        }
        return new ArrayList<>(out);
    }

    /**
     * Tutup app latar dengan killBackgroundProcesses SAHAJA: tidak seperti force-stop, penggera &
     * pemberitahuan tolak (WhatsApp dsb.) kekal berfungsi. Pulangkan RAM dibebaskan (bait).
     */
    public static long killBackground(Context c) {
        ActivityManager am = c.getSystemService(ActivityManager.class);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        long before = mi.availMem;
        for (String pkg : backgroundApps(c)) {
            try { am.killBackgroundProcesses(pkg); } catch (Exception e) { Log.w(TAG, "kill " + pkg, e); }
        }
        try { Thread.sleep(800); } catch (InterruptedException ignored) { }
        am.getMemoryInfo(mi);
        return Math.max(0, mi.availMem - before);
    }

    /** Butang Tamatkan (satu app): force-stop, seperti Settings › App › Henti paksa. */
    public static boolean forceStop(Context c, String pkg) {
        try {
            ActivityManager am = c.getSystemService(ActivityManager.class);
            am.getClass().getMethod("forceStopPackage", String.class).invoke(am, pkg);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "forceStop " + pkg, t);
            return false;
        }
    }

    // ---------------------------------------------------------------- RAM setiap app

    public static final class AppMem {
        public String pkg;
        public CharSequence label;
        public android.graphics.drawable.Drawable icon;
        public long pssKb;
        public int importance;
        public boolean isProtected;
    }

    /** PSS setiap pakej (REAL_GET_TASKS benarkan baca proses app lain). Thread latar. */
    public static List<AppMem> topApps(Context c, int max) {
        ActivityManager am = c.getSystemService(ActivityManager.class);
        List<ActivityManager.RunningAppProcessInfo> ps = am.getRunningAppProcesses();
        List<AppMem> out = new ArrayList<>();
        if (ps == null) return out;
        int[] pids = new int[ps.size()];
        for (int i = 0; i < pids.length; i++) pids[i] = ps.get(i).pid;
        Debug.MemoryInfo[] mem = am.getProcessMemoryInfo(pids);
        Set<String> prot = protectedPkgs(c);
        PackageManager pm = c.getPackageManager();
        Map<String, AppMem> by = new HashMap<>();
        for (int i = 0; i < pids.length; i++) {
            ActivityManager.RunningAppProcessInfo p = ps.get(i);
            if (p.uid < Process.FIRST_APPLICATION_UID || p.pkgList == null || p.pkgList.length == 0) continue;
            String pkg = p.pkgList[0];
            AppMem a = by.get(pkg);
            if (a == null) {
                a = new AppMem();
                a.pkg = pkg;
                a.importance = p.importance;
                a.isProtected = prot.contains(pkg);
                try {
                    ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                    a.label = pm.getApplicationLabel(ai);
                    a.icon = pm.getApplicationIcon(ai);
                } catch (Exception e) { a.label = pkg; }
                by.put(pkg, a);
            }
            a.importance = Math.min(a.importance, p.importance);
            if (mem != null && i < mem.length && mem[i] != null) a.pssKb += mem[i].getTotalPss();
        }
        out.addAll(by.values());
        Collections.sort(out, (x, y) -> Long.compare(y.pssKb, x.pssKb));
        return out.size() > max ? new ArrayList<>(out.subList(0, max)) : out;
    }

    // ---------------------------------------------------------------- pengecualian

    public static Set<String> keep(Context c) { return Features.set(c, KEEP); }

    public static void toggleKeep(Context c, String pkg) {
        Set<String> s = new HashSet<>(keep(c));
        if (!s.remove(pkg)) s.add(pkg);
        Features.prefs(c).edit().putStringSet(KEEP, s).apply();
    }

    public static String size(long bytes) {
        if (bytes >= 1L << 30) return String.format(java.util.Locale.US, "%.1f GB", bytes / (double) (1L << 30));
        if (bytes >= 1L << 20) return Math.round(bytes / (double) (1L << 20)) + " MB";
        return Math.max(0, bytes / 1024) + " KB";
    }
}
