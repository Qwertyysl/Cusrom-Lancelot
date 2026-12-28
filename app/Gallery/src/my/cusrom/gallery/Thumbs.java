package my.cusrom.gallery;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.util.Size;
import android.widget.ImageView;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Imej kecil grid: simpanan memori + 4 thread. Permintaan terbaharu dahulu, yang sudah keluar skrin dibatalkan. */
final class Thumbs {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final LinkedBlockingDeque<Runnable> Q = new LinkedBlockingDeque<>() {
        @Override public boolean offer(Runnable r) { return offerFirst(r); }
    };
    private static final ThreadPoolExecutor POOL = new ThreadPoolExecutor(4, 4, 5, TimeUnit.SECONDS, Q, r -> {
        Thread t = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY + 6);
            r.run();
        }, "gal-thumb");
        t.setDaemon(true);
        return t;
    });
    private static final LruCache<String, Bitmap> MEM = new LruCache<>((int) Math.min(Runtime.getRuntime().maxMemory() / 6, 64L << 20)) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getAllocationByteCount(); }
    };
    static final int SIDE = 320;

    private static final class Job implements Runnable {
        final Context c;
        final Media.Item it;
        final String key;
        final ImageView v;
        final CancellationSignal stop = new CancellationSignal();

        Job(Context c, Media.Item it, ImageView v) { this.c = c; this.it = it; this.v = v; key = it.key(); }

        @Override public void run() {
            if (stop.isCanceled()) return;
            Bitmap b;
            try {
                b = c.getContentResolver().loadThumbnail(it.uri, new Size(SIDE, SIDE), stop);
            } catch (Exception e) {
                b = null;
            }
            if (b == null) return;
            // salinan perkakasan: GPU melukis terus tanpa memuat naik semasa skrol
            Bitmap hw = b.copy(Bitmap.Config.HARDWARE, false);
            final Bitmap r = hw == null ? b : hw;
            MEM.put(key, r);
            MAIN.post(() -> {
                if (v.getTag() != this) return;
                v.setTag(null);
                v.setImageBitmap(r);
                v.setAlpha(0f);
                v.animate().alpha(1f).setDuration(120);
            });
        }
    }

    static { POOL.allowCoreThreadTimeOut(true); }

    private Thumbs() { }

    static Bitmap get(Media.Item it) { return MEM.get(it.key()); }

    static void into(ImageView v, Media.Item it) {
        clear(v);
        v.animate().cancel();
        v.setAlpha(1f);
        Bitmap b = MEM.get(it.key());
        v.setImageBitmap(b);
        if (b != null) return;
        Job j = new Job(v.getContext().getApplicationContext(), it, v);
        v.setTag(j);
        POOL.execute(j);
    }

    static void clear(ImageView v) {
        if (v.getTag() instanceof Job j) {
            j.stop.cancel();
            POOL.remove(j);
            v.setTag(null);
        }
    }

    static void trim() { MEM.trimToSize(MEM.maxSize() / 4); }
}
