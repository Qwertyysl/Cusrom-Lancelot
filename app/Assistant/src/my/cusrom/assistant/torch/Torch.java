package my.cusrom.assistant.torch;

import android.content.Context;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import my.cusrom.assistant.helper.Features;

/**
 * Lampu suluh dengan kecerahan boleh laras (Android 13+: turnOnTorchWithStrengthLevel).
 * Hanya berfungsi jika HAL kamera melaporkan lebih daripada satu tahap; jika tidak, hidup/mati sahaja.
 */
public final class Torch {
    static final String TAG = "CusRomTorch";
    private static Torch sInst;
    private final Context c;
    private final CameraManager cm;
    private String id;
    private int max = 1, def = 1;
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
            Log.i(TAG, "kamera " + id + ", tahap maks " + max + ", lalai " + def);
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
            if (max > 1) cm.turnOnTorchWithStrengthLevel(id, lvl);
            else cm.setTorchMode(id, true);
        } catch (Exception e) { Log.w(TAG, "set " + enable + " " + lvl, e); }
    }
}
