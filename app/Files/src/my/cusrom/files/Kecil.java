package my.cusrom.files;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.media.ThumbnailUtils;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.util.Size;
import android.widget.ImageView;
import java.io.File;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Imej kecil baris: gambar, video dan ikon APK. Permintaan terbaharu dahulu. */
final class Kecil {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final LinkedBlockingDeque<Runnable> Q = new LinkedBlockingDeque<>() {
        @Override public boolean offer(Runnable r) { return offerFirst(r); }
    };
    static final ThreadPoolExecutor POOL = new ThreadPoolExecutor(3, 3, 5, TimeUnit.SECONDS, Q, r -> {
        Thread t = new Thread(r, "fail-kecil");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });
    private static final LruCache<String, Bitmap> MEM = new LruCache<>(12 << 20) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getAllocationByteCount(); }
    };

    static { POOL.allowCoreThreadTimeOut(true); }

    private Kecil() { }

    static boolean boleh(F f) { return f.type == F.IMG || f.type == F.VID || f.type == F.APK; }

    static String kunci(F f) { return f.path + "|" + f.time; }

    static Bitmap ada(F f) { return MEM.get(kunci(f)); }

    /** jadi dipanggil di thread utama hanya jika v masih memaparkan f. */
    static void minta(ImageView v, F f, Runnable jadi) {
        String k = kunci(f);
        CancellationSignal stop = new CancellationSignal();
        Context c = v.getContext().getApplicationContext();
        v.setTag(k);
        POOL.execute(() -> {
            if (!k.equals(v.getTag())) return;
            Bitmap b = null;
            try {
                Size z = new Size(144, 144);
                if (f.type == F.IMG) b = ThumbnailUtils.createImageThumbnail(new File(f.path), z, stop);
                else if (f.type == F.VID) b = ThumbnailUtils.createVideoThumbnail(new File(f.path), z, stop);
                else {
                    PackageManager pm = c.getPackageManager();
                    PackageInfo p = pm.getPackageArchiveInfo(f.path, 0);
                    if (p != null && p.applicationInfo != null) {
                        p.applicationInfo.sourceDir = p.applicationInfo.publicSourceDir = f.path;
                        Drawable d = p.applicationInfo.loadIcon(pm);
                        b = Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888);
                        d.setBounds(0, 0, 144, 144);
                        d.draw(new Canvas(b));
                    }
                }
            } catch (Throwable ignored) { }
            if (b == null) return;
            MEM.put(k, b);
            MAIN.post(() -> { if (k.equals(v.getTag())) jadi.run(); });
        });
    }
}
