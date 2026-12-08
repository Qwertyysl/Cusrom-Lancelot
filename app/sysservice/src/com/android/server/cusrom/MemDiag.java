package com.android.server.cusrom;

import android.content.Context;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.SystemProperties;
import android.provider.DeviceConfig;
import android.provider.Settings;
import android.util.Slog;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;

/**
 * Status memori CusRom dalam logcat (tag CusRomMem): zRAM, PSI, app freezer & mampatan app cache,
 * nilai lmkd. Dilog selepas boot dan setiap 30 minit:  adb logcat -s CusRomMem
 * Juga mengawal suis mampatan app cache (cusrom_compaction) dan menerbitkan sama ada ia disokong
 * (cusrom_compaction_ok) untuk Assistant.
 */
final class MemDiag {
    static final String TAG = "CusRomMem";
    /** Kunci build lama (laporan dalam Settings); dikosongkan setiap boot. */
    static final String KEY_QUERY = "cusrom_mem_query";
    static final String KEY_OUT = "cusrom_mem_diag";
    /** "1" bila suis mampatan boleh ditawarkan (kernel + laluan Android sesuai). */
    static final String KEY_COMPACT_OK = "cusrom_compaction_ok";
    private static final long PERIOD_MS = 30 * 60 * 1000L;
    /** "1" = benarkan mampatan app cache (perlu kernel dengan process_madvise). Lalai mati. */
    static final String KEY_COMPACT = "cusrom_compaction";

    private final Context ctx;
    private final Handler handler;

    MemDiag(Context c, Handler h) {
        ctx = c;
        handler = h;
    }

    void start() {
        try {
            ctx.getContentResolver().registerContentObserver(Settings.Global.getUriFor(KEY_COMPACT), false,
                    new ContentObserver(handler) {
                        @Override public void onChange(boolean self) { applyCompaction(true); }
                    });
            Settings.Global.putString(ctx.getContentResolver(), KEY_COMPACT_OK, compactionSupported() ? "1" : "0");
            applyCompaction(false);
            handler.postDelayed(this::periodic, 2 * 60 * 1000L);
        } catch (Throwable t) {
            Slog.e(TAG, "mula", t);
        }
    }

    private void periodic() {
        report();
        handler.postDelayed(this::periodic, PERIOD_MS);
    }

    /**
     * Mampatan app cache (CachedAppOptimizer) hanya dihidupkan bila pengguna memilihnya dan kernel
     * menyokong process_madvise. Lalai: mati, kerana mampatan penuh boleh menyebabkan thrashing.
     */
    private void applyCompaction(boolean reportAfter) {
        boolean want = compactionSupported()
                && "1".equals(Settings.Global.getString(ctx.getContentResolver(), KEY_COMPACT));
        // Pengaman: system_server pernah mula semula dalam boot ini ketika pilihan hidup
        // (mungkin sebab mampatan) -> matikan pilihan supaya ia tidak berulang.
        if (want && !reportAfter && SystemProperties.getInt("sys.system_server.start_count", 1) > 1) {
            want = false;
            try {
                Settings.Global.putString(ctx.getContentResolver(), KEY_COMPACT, "0");
            } catch (Throwable t) {
                Slog.w(TAG, "compaction reset", t);
            }
            Slog.w(TAG, "system_server restarted: cached app compression turned off");
        }
        try {
            DeviceConfig.setProperty(DeviceConfig.NAMESPACE_ACTIVITY_MANAGER, "use_compaction",
                    want ? "true" : "false", false);
        } catch (Throwable t) {
            Slog.w(TAG, "compaction", t);
        }
        // CachedAppOptimizer membaca perubahan secara async; lapor nilai sebenar sedikit kemudian.
        if (reportAfter) handler.postDelayed(this::report, 800);
    }

    /**
     * Kernel ada process_madvise, dan Android tidak memakai laluan memcg (laluan itu membaling
     * IllegalArgumentException untuk mampatan FULL dan menjatuhkan system_server).
     */
    static boolean compactionSupported() {
        return "1".equals(SystemProperties.get("ro.cusrom.kernel_compaction", "0"))
                && "0".equals(memcgFlag());
    }

    /** Flag aconfig com.android.server.am.use_memcg_for_compaction: "1", "0" atau "?" (tidak diketahui). */
    static String memcgFlag() {
        try {
            // Muat dari class loader ActivityManagerService (services.jar), bukan loader kita.
            Object am = Class.forName("android.os.ServiceManager").getMethod("getService", String.class)
                    .invoke(null, Context.ACTIVITY_SERVICE);
            Method m = Class.forName("com.android.server.am.Flags", true, am.getClass().getClassLoader())
                    .getMethod("useMemcgForCompaction");
            m.setAccessible(true);
            return Boolean.TRUE.equals(m.invoke(null)) ? "1" : "0";
        } catch (Throwable t) {
            return "?";
        }
    }

    void report() {
        StringBuilder b = new StringBuilder();
        try {
            String mi = read("/proc/meminfo");
            put(b, "mem_total_kb", field(mi, "MemTotal:"));
            put(b, "mem_avail_kb", field(mi, "MemAvailable:"));
            put(b, "swap_total_kb", field(mi, "SwapTotal:"));
            put(b, "swap_free_kb", field(mi, "SwapFree:"));
            for (String k : new String[]{"Cached", "Shmem", "Slab", "PageTables", "Mlocked", "AnonPages"}) {
                put(b, k.toLowerCase(java.util.Locale.ROOT) + "_kb", field(mi, k + ":"));
            }
            String gpu = read("/proc/mtk_mali/gpu_memory").trim();
            if (!gpu.isEmpty()) put(b, "gpu", gpu.split("\n")[0].trim().replaceAll("\\s+", " "));
            // mm_stat: orig_data_size compr_data_size mem_used_total mem_limit mem_used_max ...
            String[] mm = read("/sys/block/zram0/mm_stat").trim().split("\\s+");
            if (mm.length >= 3) {
                put(b, "zram_orig", mm[0]);
                put(b, "zram_compr", mm[1]);
                put(b, "zram_used", mm[2]);
            }
            put(b, "zram_disksize", read("/sys/block/zram0/disksize").trim());
            String alg = read("/sys/block/zram0/comp_algorithm").trim();
            int a = alg.indexOf('['), z = alg.indexOf(']');
            put(b, "zram_alg", a >= 0 && z > a ? alg.substring(a + 1, z) : alg);
            String psi = read("/proc/pressure/memory");
            put(b, "psi_some", psiAvg(psi, "some"));
            put(b, "psi_full", psiAvg(psi, "full"));
            put(b, "swappiness", read("/proc/sys/vm/swappiness").trim());
            Object cao = optimizer();
            put(b, "freezer", bool(cao, "useFreezer"));
            put(b, "compaction", bool(cao, "useCompaction"));
            put(b, "compaction_pref", "1".equals(Settings.Global.getString(ctx.getContentResolver(), KEY_COMPACT)) ? "1" : "0");
            put(b, "freeze_path", new File("/sys/fs/cgroup/uid_0/cgroup.freeze").exists() ? "1" : "0");
            put(b, "kernel_compact", SystemProperties.get("ro.cusrom.kernel_compaction", "0"));
            put(b, "memcg_compact", memcgFlag());
            put(b, "compact_ok", compactionSupported() ? "1" : "0");
            for (String k : new String[]{"swap_free_low_percentage", "thrashing_limit", "psi_partial_stall_ms",
                    "psi_complete_stall_ms", "low_ram"}) {
                put(b, "lmk_" + k, SystemProperties.get("ro.lmk." + k, ""));
            }
            put(b, "top_pss_kb", topProcesses(12));
        } catch (Throwable t) {
            put(b, "error", String.valueOf(t.getMessage()));
            Slog.w(TAG, "diag", t);
        }
        Slog.i(TAG, b.toString());
    }

    /** CachedAppOptimizer milik ActivityManagerService (objek tempatan dalam system_server). */
    private static Object optimizer() {
        try {
            Object am = Class.forName("android.os.ServiceManager").getMethod("getService", String.class)
                    .invoke(null, Context.ACTIVITY_SERVICE);
            Class<?> c = am.getClass();
            while (c != null) {
                try {
                    Field f = c.getDeclaredField("mCachedAppOptimizer");
                    f.setAccessible(true);
                    return f.get(am);
                } catch (NoSuchFieldException e) {
                    c = c.getSuperclass();
                }
            }
        } catch (Throwable t) {
            Slog.w(TAG, "optimizer", t);
        }
        return null;
    }

    private static String bool(Object o, String m) {
        if (o == null) return "?";
        try {
            Method mm = o.getClass().getMethod(m);
            mm.setAccessible(true);
            return Boolean.TRUE.equals(mm.invoke(o)) ? "1" : "0";
        } catch (Throwable t) {
            return "?";
        }
    }

    /** Proses app teratas ikut PSS: "nama:kB,nama:kB,..." (system_server boleh baca semua). */
    private String topProcesses(int n) {
        try {
            android.app.ActivityManager am = ctx.getSystemService(android.app.ActivityManager.class);
            java.util.List<android.app.ActivityManager.RunningAppProcessInfo> ps = am.getRunningAppProcesses();
            if (ps == null || ps.isEmpty()) return "";
            int[] pids = new int[ps.size()];
            for (int i = 0; i < pids.length; i++) pids[i] = ps.get(i).pid;
            android.os.Debug.MemoryInfo[] mem = am.getProcessMemoryInfo(pids);
            Integer[] idx = new Integer[pids.length];
            for (int i = 0; i < idx.length; i++) idx[i] = i;
            java.util.Arrays.sort(idx, (x, y) -> Integer.compare(mem[y].getTotalPss(), mem[x].getTotalPss()));
            StringBuilder o = new StringBuilder();
            for (int i = 0; i < Math.min(n, idx.length); i++) {
                if (o.length() > 0) o.append(',');
                o.append(ps.get(idx[i]).processName).append(':').append(mem[idx[i]].getTotalPss());
            }
            return o.toString();
        } catch (Throwable t) {
            return "?";
        }
    }

    private static String read(String p) {
        try { return new String(Files.readAllBytes(new File(p).toPath())); }
        catch (Throwable t) { return ""; }
    }

    private static String field(String text, String name) {
        for (String l : text.split("\n")) {
            if (l.startsWith(name)) return l.substring(name.length()).replace("kB", "").trim();
        }
        return "";
    }

    /** "some avg10=0.00 avg60=0.00 avg300=0.00 total=0" -> "avg10/avg60". */
    private static String psiAvg(String text, String kind) {
        for (String l : text.split("\n")) {
            if (!l.startsWith(kind)) continue;
            String a10 = "", a60 = "";
            for (String t : l.split("\\s+")) {
                if (t.startsWith("avg10=")) a10 = t.substring(6);
                if (t.startsWith("avg60=")) a60 = t.substring(6);
            }
            return a10 + "/" + a60;
        }
        return "";
    }

    private static void put(StringBuilder b, String k, String v) {
        if (b.length() > 0) b.append(';');
        b.append(k).append('=').append(v == null ? "" : v.replace(';', ',').replace('=', ':'));
    }
}
