package my.cusrom.assistant.vol;

import android.accessibilityservice.AccessibilityService;
import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityManager;

/**
 * Panel butang volume dengan gaya boleh pilih. Servis sistem (VolumePanel) menghantar permintaan melalui
 * {@link #KEY_REQ}; kelas ini membuka tetingkap kecil dan menjawab. Tanpa jawapan, panel Android muncul.
 */
public final class Vol {
    static final String TAG = "CusRomVol";
    static final String KEY_READY = "cusrom_vol_ready", KEY_REQ = "cusrom_vol_req", KEY_ACK = "cusrom_vol_ack";
    /** 0 = panel Android; 1 iOS, 2 Pixel, 3 HyperOS, 4 Honor, 5 One UI, 6 Pulau. */
    public static final String STYLE = "cusrom_vol_style", SIDE = "cusrom_vol_side", SIZE = "cusrom_vol_size",
            COLOR = "cusrom_vol_color", PCT = "cusrom_vol_pct";
    private static final String KEY_PC = "override_desktop_mode_features";

    private static Vol self;
    private final AccessibilityService ctx;
    private final ContentResolver cr;
    private final WindowManager wm;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final ContentObserver req = new ContentObserver(h) {
        @Override public void onChange(boolean s) { onRequest(); }
    }, conf = new ContentObserver(h) {
        @Override public void onChange(boolean s) { sync(); }
    };
    private final AccessibilityManager.TouchExplorationStateChangeListener touch = on -> sync();
    private Papan papan;
    private WindowManager.LayoutParams lp;

    private Vol(AccessibilityService s) {
        ctx = s;
        cr = s.getContentResolver();
        wm = s.getSystemService(WindowManager.class);
    }

    public static void attach(AccessibilityService s) {
        detach();
        self = new Vol(s);
        self.start();
    }

    public static void detach() {
        if (self == null) return;
        Vol v = self;
        self = null;
        v.cr.unregisterContentObserver(v.req);
        v.cr.unregisterContentObserver(v.conf);
        try { v.ctx.getSystemService(AccessibilityManager.class).removeTouchExplorationStateChangeListener(v.touch); } catch (Throwable ignored) { }
        v.ready(false);
        v.remove();
    }

    /** Skrin mati: panel tidak kekal di atas skrin kunci. */
    public static void screen(boolean on) { if (self != null && !on) self.remove(); }

    public static int get(Context c, String key, int def) { return Settings.Global.getInt(c.getContentResolver(), key, def); }

    public static void set(Context c, String key, int v) {
        try { Settings.Global.putInt(c.getContentResolver(), key, v); } catch (Exception e) { Log.w(TAG, key, e); }
    }

    /** Pratonton dari halaman tetapan. */
    public static boolean preview() {
        if (self == null || get(self.ctx, STYLE, 0) == 0) return false;
        self.remove();
        return self.show(3);
    }

    private void start() {
        cr.registerContentObserver(Settings.Global.getUriFor(KEY_REQ), false, req);
        for (String k : new String[]{STYLE, KEY_PC}) cr.registerContentObserver(uri(k), false, conf);
        ctx.getSystemService(AccessibilityManager.class).addTouchExplorationStateChangeListener(touch);
        sync();
    }

    private static Uri uri(String k) { return Settings.Global.getUriFor(k); }

    /** TalkBack dan Mod PC kekal dengan panel Android. */
    private void sync() {
        boolean on = get(ctx, STYLE, 0) != 0 && get(ctx, KEY_PC, 0) != 1
                && !ctx.getSystemService(AccessibilityManager.class).isTouchExplorationEnabled();
        ready(on);
        if (!on) remove();
        Log.i(TAG, on ? "panel volume CusRom" : "panel volume Android");
    }

    private void ready(boolean on) { if (get(ctx, KEY_READY, -1) != (on ? 1 : 0)) set(ctx, KEY_READY, on ? 1 : 0); }

    private void onRequest() {
        String[] a = String.valueOf(Settings.Global.getString(cr, KEY_REQ)).split(":");
        if (a.length != 3 || get(ctx, STYLE, 0) == 0) return;
        try {
            if (show(Integer.parseInt(a[0]))) Settings.Global.putString(cr, KEY_ACK, a[2]);
        } catch (Throwable t) { Log.w(TAG, "tunjuk", t); }   // tiada jawapan: panel Android mengambil alih
    }

    private boolean show(int stream) {
        if (papan != null && papan.stale()) remove();   // skrin diputar atau tema bertukar
        if (papan != null) { papan.key(stream); return true; }
        Papan p = new Papan(ctx, this, stream);
        lp = new WindowManager.LayoutParams(1, 1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.setFitInsetsTypes(0);
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.windowAnimations = 0;
        lp.setTitle("CusRomVolume");
        area(p.window(false));
        try { wm.addView(p, lp); } catch (Exception e) { Log.w(TAG, "tetingkap", e); return false; }
        papan = p;
        p.key(stream);
        Log.i(TAG, "tunjuk gaya " + p.style + " strim " + stream);
        return true;
    }

    private void area(RectF r) {
        lp.x = Math.round(r.left);
        lp.y = Math.round(r.top);
        lp.width = Math.max(1, Math.round(r.width()));
        lp.height = Math.max(1, Math.round(r.height()));
    }

    /** Tetingkap hanya sebesar panel supaya sentuhan di tempat lain terus ke app atau game. */
    void resize(RectF r) {
        if (papan == null) return;
        area(r);
        try { wm.updateViewLayout(papan, lp); } catch (Exception e) { Log.w(TAG, "saiz", e); }
    }

    void remove() {
        if (papan == null) return;
        Papan p = papan;
        papan = null;
        p.stop();
        try { wm.removeViewImmediate(p); } catch (Exception ignored) { }
        Log.i(TAG, "tutup");
    }
}
