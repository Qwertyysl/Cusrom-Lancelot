package my.cusrom.assistant.torch;

import android.content.Context;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import my.cusrom.assistant.helper.Features;

/**
 * Lampu suluh dengan kecerahan boleh laras. Dua laluan:
 *  - kernel CusRom (ro.cusrom.torch_pwm=1): 5 tahap melalui PWM pada pin EN; tahap ditulis ke
 *    Settings.Global dan servis sistem CusRom menggunakannya hanya semasa lampu suluh hidup;
 *  - HAL kamera dengan lebih satu tahap (turnOnTorchWithStrengthLevel).
 * Jika kedua-duanya tiada: hidup/mati sahaja.
 */
public final class Torch {
    static final String TAG = "CusRomTorch";
    private static Torch sInst;
    private final Context c;
    private final CameraManager cm;
    private String id;
    private int max = 1, def = 1;
    /** Kecerahan melalui kernel CusRom (bukan HAL). */
    private boolean kernel;
    static final String KEY_LEVEL = "cusrom_torch_level";
    private static final int KERNEL_LEVELS = 5;
    private volatile boolean on;
    private volatile int level;
    private final java.util.List<Runnable> listeners = new java.util.concurrent.CopyOnWriteArrayList<>();

    public static synchronized Torch get(Context ctx) {
        if (sInst == null) sInst = new Torch(ctx.getApplicationContext());
        return sInst;
    }

    private Torch(Context ctx) {
        c = ctx;
        cm = c.getSystemService(CameraManager.class);
        try {
            for (String cid : cm.getCameraIdList()) {
                CameraCharacteristics ch = cm.getCameraCharacteristics(cid);
                if (!Boolean.TRUE.equals(ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE))) continue;
                Integer lens = ch.get(CameraCharacteristics.LENS_FACING);
                if (id != null && (lens == null || lens != CameraCharacteristics.LENS_FACING_BACK)) continue;
                id = cid;
                Integer m = ch.get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL);
                Integer d = ch.get(CameraCharacteristics.FLASH_INFO_STRENGTH_DEFAULT_LEVEL);
                max = m == null ? 1 : Math.max(1, m);
                def = d == null ? max : Math.max(1, d);
            }
            if (id != null && max <= 1 && "1".equals(my.cusrom.assistant.about.ContributorsActivity.prop("ro.cusrom.torch_pwm"))) {
                kernel = true;
                max = KERNEL_LEVELS;
                def = KERNEL_LEVELS;
            }
            Log.i(TAG, "kamera " + id + ", tahap maks " + max + ", lalai " + def + (kernel ? " (kernel PWM)" : ""));
            level = Features.prefs(c).getInt("torch_level", def);
            cm.registerTorchCallback(new CameraManager.TorchCallback() {
                @Override public void onTorchModeChanged(String cid, boolean enabled) {
                    if (!cid.equals(id)) return;
                    on = enabled;
                    fire();
                }
                @Override public void onTorchStrengthLevelChanged(String cid, int lvl) {
                    if (!cid.equals(id)) return;
                    if (lvl > 0) level = lvl;
                    fire();
                }
            }, new Handler(Looper.getMainLooper()));
        } catch (Exception e) { Log.w(TAG, "init", e); }
    }

    /**
     * Kernel CusRom boleh laras kecerahan, tetapi jubin lampu suluh sistem tidak: gantikan jubin
     * "flashlight" dalam Tetapan Pantas dengan jubin CusRom (sekali sahaja; pengguna boleh ubah semula).
     */
    public static void ensureQsTile(Context ctx) {
        android.content.SharedPreferences p = Features.prefs(ctx);
        if (p.getBoolean("torch_qs_swapped", false)) return;
        Torch t = get(ctx);
        if (!t.kernel) return;
        try {
            android.content.ContentResolver cr = ctx.getContentResolver();
            String cur = android.provider.Settings.Secure.getString(cr, "sysui_qs_tiles");
            String ours = "custom(" + new android.content.ComponentName(ctx, TorchTile.class).flattenToShortString() + ")";
            if (cur == null || cur.isEmpty()) {
                // belum pernah diubah: senarai lalai SystemUI
                try {
                    android.content.Context sui = ctx.createPackageContext("com.android.systemui", 0);
                    int id = sui.getResources().getIdentifier("quick_settings_tiles_default", "string", "com.android.systemui");
                    if (id != 0) cur = sui.getString(id);
                } catch (Exception e) { Log.w(TAG, "jubin QS lalai", e); }
            }
            if (cur == null || cur.isEmpty()) { Log.i(TAG, "jubin QS: senarai lalai tidak dapat dibaca, tidak diubah"); }
            else if (cur.contains(ours)) { Log.i(TAG, "jubin QS: jubin CusRom sudah ada"); }
            else {
                java.util.List<String> out = new java.util.ArrayList<>();
                boolean done = false;
                for (String s : cur.split(",")) {
                    if (!done && s.trim().equals("flashlight")) { out.add(ours); done = true; }
                    else out.add(s);
                }
                if (!done) out.add(Math.min(out.size(), 6), ours);   // tiada jubin sistem: letak di halaman pertama
                android.provider.Settings.Secure.putString(cr, "sysui_qs_tiles", String.join(",", out));
                Log.i(TAG, "jubin QS: " + (done ? "lampu suluh sistem diganti" : "ditambah") + " dengan jubin CusRom (boleh laras)");
            }
            p.edit().putBoolean("torch_qs_swapped", true).apply();
        } catch (Exception e) { Log.w(TAG, "jubin QS", e); }
    }

    private void fire() { for (Runnable l : listeners) l.run(); }

    public void addListener(Runnable r) { if (!listeners.contains(r)) listeners.add(r); }
    public void removeListener(Runnable r) { listeners.remove(r); }
    public boolean available() { return id != null; }
    public boolean adjustable() { return max > 1; }
    public int max() { return max; }
    public boolean isOn() { return on; }
    public int level() { return Math.max(1, Math.min(max, level)); }

    public void toggle() { set(!on, level()); }

    /** Hidup pada tahap tertentu (1..max) atau mati. */
    public void set(boolean enable, int lvl) {
        if (id == null) return;
        try {
            if (!enable) { cm.setTorchMode(id, false); return; }
            lvl = Math.max(1, Math.min(max, lvl));
            level = lvl;
            Features.prefs(c).edit().putInt("torch_level", lvl).apply();
            if (kernel) {
                // tahap dahulu: servis sistem menggunakannya sebaik lampu suluh hidup (atau serta-merta jika sudah hidup)
                android.provider.Settings.Global.putInt(c.getContentResolver(), KEY_LEVEL, lvl);
                if (!on) cm.setTorchMode(id, true);
                fire();
            } else if (max > 1) cm.turnOnTorchWithStrengthLevel(id, lvl);
            else cm.setTorchMode(id, true);
        } catch (Exception e) { Log.w(TAG, "set " + enable + " " + lvl, e); }
    }
}
