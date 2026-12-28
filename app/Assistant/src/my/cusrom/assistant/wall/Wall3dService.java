package my.cusrom.assistant.wall;

import android.app.WallpaperColors;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.PowerManager;
import android.service.wallpaper.WallpaperService;
import android.util.Log;
import android.view.Choreographer;
import android.view.Display;
import android.view.SurfaceHolder;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Kertas dinding 3D. Bingkai dilukis hanya bila condong berubah: telefon yang diam, skrin mati atau app di hadapan
 * bermaksud tiada penderia dan tiada kerja GPU.
 */
public final class Wall3dService extends WallpaperService {
    @Override public Engine onCreateEngine() { return new Eng(); }

    private final class Eng extends Engine implements SharedPreferences.OnSharedPreferenceChangeListener, Choreographer.FrameCallback {
        private HandlerThread th;
        private Handler h;
        // semua medan di bawah hanya disentuh oleh thread `th`
        private final Scene scene = new Scene();
        private Tilt tilt;
        private float x, y, dx = 9, dy = 9;
        private long intro, prev;
        private boolean loaded, queued, seen;
        private int strength, blur, frames;

        @Override public void onCreate(SurfaceHolder s) {
            super.onCreate(s);
            setOffsetNotificationsEnabled(false);
            th = new HandlerThread("dinding-3d", android.os.Process.THREAD_PRIORITY_DISPLAY);
            th.start();
            h = new Handler(th.getLooper());
            h.post(() -> tilt = new Tilt(Wall3dService.this, h, this::frame));
            Wall3d.prefs(Wall3dService.this).registerOnSharedPreferenceChangeListener(this);
        }

        @Override public void onSharedPreferenceChanged(SharedPreferences p, String k) {
            if (!"at".equals(k)) return;
            h.post(() -> { load(); redraw(); });
            notifyColorsChanged();
        }

        private void load() {
            SharedPreferences p = Wall3d.prefs(Wall3dService.this);
            strength = p.getInt("strength", 60);
            blur = p.getInt("blur", 0);
            Wall3d.Layers l = Wall3d.load(Wall3dService.this);
            scene.load(l);
            loaded = true;
            Log.i(Wall3d.TAG, "enjin: gambar " + (l != null) + (l != null && l.front != null ? " + subjek" : ""));
            if (l != null) l.recycle();
        }

        /** onSurfaceChanged mesti selesai melukis sebelum kembali, jika tidak sistem menunjukkan bingkai hitam. */
        @Override public void onSurfaceChanged(SurfaceHolder s, int f, int w, int he) {
            super.onSurfaceChanged(s, f, w, he);
            boolean ok = wait(() -> {
                if (!scene.open(s)) return;
                scene.size(w, he);
                Display d = getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
                if (d != null) tilt.turn = d.getRotation();
                if (!loaded) load();
                redraw();
            }, 3000);
            if (!ok) Log.w(Wall3d.TAG, "lukisan pertama lambat");
        }

        @Override public void onSurfaceDestroyed(SurfaceHolder s) {
            wait(() -> { stop(); scene.closeSurface(); }, 2000);
            super.onSurfaceDestroyed(s);
        }

        @Override public void onVisibilityChanged(boolean v) {
            h.post(() -> {
                seen = v;
                if (!v) { stop(); return; }
                if (!getSystemService(PowerManager.class).isPowerSaveMode()) tilt.start();
                intro = System.nanoTime();
                frame();
            });
        }

        /** Jalankan pada thread GL dan tunggu; false jika melebihi `ms`. */
        private boolean wait(Runnable r, long ms) {
            CountDownLatch k = new CountDownLatch(1);
            h.post(() -> { try { r.run(); } finally { k.countDown(); } });
            try { return k.await(ms, TimeUnit.MILLISECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
        }

        private void stop() {
            tilt.stop();
            Choreographer.getInstance().removeFrameCallback(this);
            queued = false;
            if (frames > 0) Log.d(Wall3d.TAG, "bingkai " + frames);
            frames = 0;
            intro = 0;
        }

        private void frame() {
            if (queued || !seen || !scene.ready()) return;
            queued = true;
            Choreographer.getInstance().postFrameCallback(this);
        }

        @Override public void doFrame(long now) {
            queued = false;
            if (!seen) return;
            float dt = Math.min(0.05f, (now - prev) / 1e9f), k = 1 - (float) Math.exp(-dt / 0.07f);
            prev = now;
            x += (tilt.x - x) * k;
            y += (tilt.y - y) * k;
            float in = intro == 0 ? 0 : Math.max(0, 1 - (System.nanoTime() - intro) / 0.7e9f);
            if (in == 0) intro = 0;
            boolean far = Math.abs(tilt.x - x) + Math.abs(tilt.y - y) > 0.008f;
            // kurang daripada suku piksel tidak kelihatan
            if (in > 0 || Math.abs(x - dx) + Math.abs(y - dy) > 0.004f) paint(in * in * in);
            if (in > 0 || far) frame();
        }

        private void redraw() { if (scene.ready()) paint(0); }

        /** `in` 1 -> 0: subjek naik ke tempatnya bila skrin utama muncul. */
        private void paint(float in) {
            dx = x;
            dy = y;
            frames++;
            scene.draw(scene.cover(), x, Math.max(-1, Math.min(1, y - in * 0.6f)), 1 + 0.05f * in, strength, blur);
        }

        @Override public WallpaperColors onComputeColors() {
            Bitmap b = Wall3d.still(Wall3dService.this);
            return b == null ? null : WallpaperColors.fromBitmap(b);
        }

        @Override public void onDestroy() {
            Wall3d.prefs(Wall3dService.this).unregisterOnSharedPreferenceChangeListener(this);
            h.post(() -> { stop(); scene.close(); });
            th.quitSafely();
            super.onDestroy();
        }
    }
}
