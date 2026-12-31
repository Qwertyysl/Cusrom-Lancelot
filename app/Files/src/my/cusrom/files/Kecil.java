package my.cusrom.files;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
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

    private static String kunci64(String k) {
        long h = 0xcbf29ce484222325L;   // FNV-1a
        for (int i = 0; i < k.length(); i++) h = (h ^ k.charAt(i)) * 0x100000001b3L;
        return Long.toHexString(h);
    }

    private static int tulisan;

    /** Kekal antara bukaan: fail asal (foto 13 MP, video) tidak dinyahkod semula. Paling banyak ~3000 imej. */
    private static void tulis(File f, Bitmap b) throws java.io.IOException {
        File d = f.getParentFile();
        d.mkdirs();
        File t = new File(d, f.getName() + "." + Thread.currentThread().getId());
        Bitmap s = b.getConfig() == Bitmap.Config.HARDWARE ? b.copy(Bitmap.Config.ARGB_8888, false) : b;
        try (java.io.FileOutputStream o = new java.io.FileOutputStream(t)) { s.compress(Bitmap.CompressFormat.WEBP_LOSSY, 85, o); }
        if (!t.renameTo(f)) t.delete();
        synchronized (Kecil.class) { if (tulisan++ % 200 != 0) return; }
        File[] l = d.listFiles();
        if (l == null || l.length <= 3000) return;
        java.util.Map<File, Long> m = new java.util.HashMap<>();
        for (File x : l) m.put(x, x.lastModified());
        java.util.Arrays.sort(l, (x, y) -> Long.compare(m.get(x), m.get(y)));
        for (int i = 0; i < l.length - 2500; i++) l[i].delete();
    }

    /** jadi dipanggil di thread utama hanya jika v masih memaparkan f. */
    static void minta(ImageView v, F f, Runnable jadi) {
        String k = kunci(f);
        CancellationSignal stop = new CancellationSignal();
        Context c = v.getContext().getApplicationContext();
        v.setTag(k);
        POOL.execute(() -> {
            if (!k.equals(v.getTag())) return;
            File simpan = new File(new File(c.getCacheDir(), "kecil"), kunci64(k));
            Bitmap b = BitmapFactory.decodeFile(simpan.getPath());
            if (b != null) simpan.setLastModified(System.currentTimeMillis());
            else try {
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
                if (b != null) tulis(simpan, b);
            } catch (Throwable ignored) { }
            if (b == null) return;
            MEM.put(k, b);
            MAIN.post(() -> { if (k.equals(v.getTag())) jadi.run(); });
        });
    }
}
