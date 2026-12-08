package com.android.server.cusrom;

import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.os.Handler;
import android.provider.Settings;
import android.util.Slog;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Resolusi render per game (Game Mode intervention Android, "downscaleFactor"): GPU Mali-G52 MC2
 * melukis lebih sedikit piksel -> fps lebih stabil. Assistant tulis senarai pilihan pengguna;
 * servis ini (dalam system_server, jadi lulus semakan MANAGE_GAME_MODE) memanggil
 * GameManagerService.setGameModeConfigOverride — kaedah sama seperti "cmd game set --downscale".
 *
 * Masuk  (Settings.Global cusrom_game_scale):  "pkg=0.8,pkg2=0.7"   (hanya nilai dalam SCALES)
 * Keluar (Settings.Global cusrom_game_scale_state): "pkg=0.8,pkg2=-1"  (nilai berkesan dibaca semula;
 *        -1 = Android tidak menerimanya: bukan kategori game, atau game urus mod sendiri)
 * Override disimpan oleh GameManagerService merentas boot; yang dibuang dari senarai di-reset jelas.
 * Berkesan pada pelancaran game seterusnya.
 */
final class GameScaler {
    static final String TAG = "CusRomGame";
    static final String KEY = "cusrom_game_scale";
    static final String KEY_STATE = "cusrom_game_scale_state";
    /** Senarai yang pernah dikenakan (untuk reset bila dibuang). */
    static final String KEY_APPLIED = "cusrom_game_scale_applied";
    static final String[] SCALES = {"0.9", "0.8", "0.7"};
    static final int MODE_PERFORMANCE = 2;

    private final Context ctx;
    private final Handler handler;

    GameScaler(Context c, Handler h) {
        ctx = c;
        handler = h;
    }

    void start() {
        try {
            ctx.getContentResolver().registerContentObserver(Settings.Global.getUriFor(KEY), false,
                    new ContentObserver(handler) {
                        @Override public void onChange(boolean self) { apply(); }
                    });
        } catch (Throwable t) {
            Slog.e(TAG, "mula", t);
        }
    }

    /** Dipanggil bila tetapan berubah dan sekali selepas boot selesai (tetapan pengguna dimuat). */
    void apply() {
        try {
            ContentResolver cr = ctx.getContentResolver();
            Map<String, String> want = parse(Settings.Global.getString(cr, KEY), true);
            Map<String, String> before = parse(Settings.Global.getString(cr, KEY_APPLIED), false);
            Object gms = service();
            int user = currentUser();
            StringBuilder state = new StringBuilder(), applied = new StringBuilder();
            for (String pkg : before.keySet()) {
                if (want.containsKey(pkg)) continue;
                try {
                    call(gms, "resetGameModeConfigOverride", new Class[]{String.class, int.class, int.class},
                            pkg, user, -1);
                    call(gms, "setGameMode", new Class[]{String.class, int.class, int.class}, pkg, 1, user);
                    Slog.i(TAG, "reset " + pkg);
                } catch (Throwable t) {
                    Slog.w(TAG, "reset " + pkg, t);
                }
            }
            for (Map.Entry<String, String> e : want.entrySet()) {
                String pkg = e.getKey();
                float got = -1;
                try {
                    call(gms, "setGameModeConfigOverride",
                            new Class[]{String.class, int.class, int.class, String.class, String.class},
                            pkg, user, MODE_PERFORMANCE, null, e.getValue());
                    int mode = (Integer) call(gms, "getGameMode", new Class[]{String.class, int.class}, pkg, user);
                    if (mode == MODE_PERFORMANCE) {
                        got = (Float) call(gms, "getResolutionScalingFactor",
                                new Class[]{String.class, int.class, int.class}, pkg, MODE_PERFORMANCE, user);
                    }
                } catch (Throwable t) {
                    Slog.w(TAG, "set " + pkg, t);
                }
                if (got <= 0) {
                    // Ditolak (bukan kategori game / game urus mod sendiri): jangan tinggalkan override
                    // atau mod Performance tersangkut
                    try {
                        call(gms, "resetGameModeConfigOverride", new Class[]{String.class, int.class, int.class},
                                pkg, user, -1);
                        call(gms, "setGameMode", new Class[]{String.class, int.class, int.class}, pkg, 1, user);
                    } catch (Throwable t) {
                        Slog.w(TAG, "undo " + pkg, t);
                    }
                }
                append(state, pkg, got <= 0 ? "-1" : Float.toString(got));
                append(applied, pkg, e.getValue());
            }
            Settings.Global.putString(cr, KEY_APPLIED, applied.toString());
            Settings.Global.putString(cr, KEY_STATE, state.toString());
        } catch (Throwable t) {
            Slog.e(TAG, "apply", t);
        }
    }

    private Map<String, String> parse(String v, boolean validate) {
        Map<String, String> m = new LinkedHashMap<>();
        if (v == null || v.isEmpty()) return m;
        for (String part : v.split(",")) {
            int i = part.indexOf('=');
            if (i <= 0) continue;
            String pkg = part.substring(0, i).trim(), s = part.substring(i + 1).trim();
            if (!pkg.matches("[A-Za-z0-9_.]{1,200}")) continue;
            if (validate) {
                boolean ok = false;
                for (String a : SCALES) ok |= a.equals(s);
                if (!ok) continue;
                try { ctx.getPackageManager().getApplicationInfo(pkg, 0); }
                catch (Throwable t) { continue; }   // pakej tiada
            }
            m.put(pkg, s);
            if (m.size() >= 64) break;
        }
        return m;
    }

    private static void append(StringBuilder b, String k, String v) {
        if (b.length() > 0) b.append(',');
        b.append(k).append('=').append(v);
    }

    private static Object service() throws Exception {
        Object b = Class.forName("android.os.ServiceManager").getMethod("getService", String.class)
                .invoke(null, Context.GAME_SERVICE);
        if (b == null) throw new IllegalStateException("servis game tiada");
        return b;   // objek tempatan GameManagerService (proses yang sama)
    }

    private static Object call(Object o, String name, Class<?>[] sig, Object... args) throws Exception {
        Method m = o.getClass().getMethod(name, sig);
        m.setAccessible(true);   // kelas rangka kerja mungkin bukan public
        return m.invoke(o, args);
    }

    private static int currentUser() {
        try {
            return (Integer) Class.forName("android.app.ActivityManager").getMethod("getCurrentUser").invoke(null);
        } catch (Throwable t) {
            return 0;
        }
    }
}
