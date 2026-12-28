package com.android.server.cusrom;

import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Slog;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/**
 * Panel butang volume CusRom. Pengawal volume SystemUI dibalut (bukan diganti): semua panggilan, termasuk
 * amaran volume selamat, tetap sampai kepadanya; hanya "tunjuk panel" dialihkan kepada Assistant. Bila
 * Assistant tidak sedia atau tidak menjawab, pengawal asal dipulangkan sepenuhnya dan panel Android muncul.
 *
 * Proxy digunakan (bukan IVolumeController.Stub) supaya kaedah baharu dalam versi LineageOS akan datang
 * diteruskan sahaja, tanpa AbstractMethodError dalam system_server.
 */
final class VolumePanel implements InvocationHandler {
    static final String KEY_READY = "cusrom_vol_ready", KEY_REQ = "cusrom_vol_req", KEY_ACK = "cusrom_vol_ack";
    private static final int SHOW_UI = 1;

    private final Context c;
    private final Handler h;
    private final ContentResolver cr;
    private final IBinder me = new Binder();
    private Class<?> type;
    private Object audio, ours;
    private volatile Object inner;
    private volatile boolean ready;
    private long nonce, waiting;
    private int stream, flags, tries;
    private final Runnable sync = this::sync, gone = () -> visible(false), check = this::check;

    VolumePanel(Context c, Handler h) {
        this.c = c;
        this.h = h;
        cr = c.getContentResolver();
    }

    void start() throws Exception {
        type = Class.forName("android.media.IVolumeController");
        ours = Proxy.newProxyInstance(VolumePanel.class.getClassLoader(), new Class<?>[]{type}, this);
        cr.registerContentObserver(Settings.Global.getUriFor(KEY_READY), false, new ContentObserver(h) {
            @Override public void onChange(boolean self) { read(); }
        });
        read();
    }

    private void read() {
        ready = Settings.Global.getInt(cr, KEY_READY, 0) == 1;
        tries = 0;
        again(0);
    }

    private void again(long ms) {
        h.removeCallbacks(sync);
        h.postDelayed(sync, ms);
    }

    private Object current() throws Exception {
        if (audio == null) audio = Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "audio");
        Field f = audio.getClass().getDeclaredField("mVolumeController");
        f.setAccessible(true);
        Object box = f.get(audio);
        Method m = box.getClass().getDeclaredMethod("getController");
        m.setAccessible(true);
        return m.invoke(box);
    }

    private void use(Object controller) throws Exception {
        audio.getClass().getMethod("setVolumeController", type).invoke(audio, controller);
    }

    /** Pastikan pengawal semasa ialah yang sepatutnya (SystemUI mendaftar semula selepas dimulakan semula). */
    private void sync() {
        try {
            Object now = current();
            if (ready && now != ours) {
                if (now == null) {   // SystemUI belum mendaftar
                    if (tries++ < 40) again(3000);
                    return;
                }
                inner = now;
                use(ours);
                Slog.i(CusRomGestureService.TAG, "panel volume CusRom aktif");
            } else if (!ready && now == ours && inner != null) {
                use(inner);
                Slog.i(CusRomGestureService.TAG, "panel volume Android dipulihkan");
            }
        } catch (Throwable t) {
            Slog.w(CusRomGestureService.TAG, "panel volume", t);
        }
    }

    /** Dipanggil terus pada thread AudioService: jangan panggil balik AudioService di sini. */
    @Override public Object invoke(Object proxy, Method m, Object[] a) {
        String n = m.getName();
        if ("asBinder".equals(n)) return me;
        if (m.getDeclaringClass() == Object.class) {
            if ("equals".equals(n)) return a[0] == proxy;
            return "hashCode".equals(n) ? (Object) System.identityHashCode(proxy) : "CusRomVolumePanel";
        }
        if ("volumeChanged".equals(n) && a != null && a.length == 2 && ready && ((Integer) a[1] & SHOW_UI) != 0 && awake()) {
            final int s = (Integer) a[0], f = (Integer) a[1];
            h.post(() -> relay(s, f));
            a = new Object[]{s, f & ~SHOW_UI};
        }
        forward(m, a);
        // setVolumeController() menutup pengawal lama sebelum memasang yang baharu
        if ("dismiss".equals(n)) h.post(() -> { tries = 0; again(400); });
        return null;
    }

    private void forward(Method m, Object[] a) {
        Object to = inner;
        if (to == null) return;
        try { m.invoke(to, a); }
        catch (Throwable t) { Slog.w(CusRomGestureService.TAG, "panel volume: SystemUI tiada (" + m.getName() + ")"); }
    }

    private boolean awake() {
        try { return c.getSystemService(PowerManager.class).isInteractive(); } catch (Throwable t) { return false; }
    }

    /** AudioService menelan tekanan pertama selagi panel dianggap tidak kelihatan. */
    private void visible(boolean on) {
        try { audio.getClass().getMethod("notifyVolumeControllerVisible", type, boolean.class).invoke(audio, ours, on); }
        catch (Throwable t) { Slog.w(CusRomGestureService.TAG, "panel volume: kelihatan", t); }
    }

    private void relay(int s, int f) {
        visible(true);
        h.removeCallbacks(gone);
        h.postDelayed(gone, 3000);
        stream = s;
        flags = f;
        nonce = Math.max(nonce + 1, SystemClock.uptimeMillis());
        try { Settings.Global.putString(cr, KEY_REQ, s + ":" + f + ":" + nonce); } catch (Throwable t) { Slog.w(CusRomGestureService.TAG, "panel volume: minta", t); }
        if (waiting == 0) {
            waiting = nonce;
            h.postDelayed(check, 1000);
        }
    }

    private void check() {
        long ack = 0;
        try { ack = Long.parseLong(Settings.Global.getString(cr, KEY_ACK)); } catch (Throwable ignored) { }
        long want = waiting;
        waiting = 0;
        // nonce selepas but semula bermula kecil semula: ack lama yang lebih besar daripada nonce semasa tidak dikira
        if (ack >= want && ack <= nonce) return;
        Slog.w(CusRomGestureService.TAG, "panel volume: Assistant tidak menjawab");
        ready = false;
        try { Settings.Global.putInt(cr, KEY_READY, 0); } catch (Throwable ignored) { }
        sync();
        try { forward(type.getMethod("volumeChanged", int.class, int.class), new Object[]{stream, flags}); } catch (Throwable ignored) { }
    }
}
