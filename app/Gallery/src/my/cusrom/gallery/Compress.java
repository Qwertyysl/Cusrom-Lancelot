package my.cusrom.gallery;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.text.format.Formatter;
import android.util.Log;
import java.io.ByteArrayOutputStream;

/** Mampatkan foto kepada salinan yang lebih kecil; video dibuka dalam editor dengan resolusi yang dicadangkan. */
final class Compress {
    /** Nama, piksel paling panjang (0 = kekal), kualiti JPEG. */
    private static final int[][] STEPS = {{R.string.c_high, 0, 82}, {R.string.c_mid, 2560, 78}, {R.string.c_low, 1600, 74}, {R.string.c_tiny, 1080, 70}};

    private Compress() { }

    static void ask(Activity a, U u, Media.Item it) {
        if (it.video) {
            a.startActivity(new Intent(a, VideoActivity.class).setDataAndType(it.uri, it.mime).putExtra("small", true).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            return;
        }
        new Thread(() -> {
            try {
                int[] full = new int[2];
                Bitmap s = Store.decode(a, it.uri, 1_000_000, full);
                double px = (double) full[0] * full[1], cap = Math.min(1, (double) Store.MAX / px);
                double[] kb = new double[STEPS.length], k = new double[STEPS.length];
                for (int i = 0; i < STEPS.length; i++) {
                    ByteArrayOutputStream o = new ByteArrayOutputStream();
                    s.compress(Bitmap.CompressFormat.JPEG, STEPS[i][2], o);
                    double side = STEPS[i][1] == 0 ? 1 : Math.min(1, (double) STEPS[i][1] / Math.max(full[0], full[1]));
                    k[i] = Math.min(side * side, cap) * px;
                    // sampel yang dikecilkan lebih padat butiran daripada gambar penuh
                    kb[i] = o.size() * k[i] / ((double) s.getWidth() * s.getHeight()) * (k[i] > 2e6 ? 0.75 : 1);
                }
                a.runOnUiThread(() -> {
                    if (a.isDestroyed()) return;
                    U.Sheet sh = u.sheet(a.getString(R.string.compress_from, Formatter.formatShortFileSize(a, it.size)));
                    for (int i = 0; i < STEPS.length; i++) {
                        if (i > 0 && k[i] >= k[i - 1] * 0.98) continue;
                        final int at = i;
                        double r = Math.sqrt(k[i] / px);
                        sh.row(R.drawable.ic_compress, a.getString(STEPS[i][0]), Math.round(full[0] * r) + " × " + Math.round(full[1] * r) + "  ·  ~"
                                + Formatter.formatShortFileSize(a, (long) kb[i]), () -> run(a, u, it, (long) k[at], STEPS[at][2]));
                    }
                    sh.show();
                });
            } catch (Throwable e) {
                Log.w(Media.TAG, "mampat", e);
                a.runOnUiThread(() -> u.toast(R.string.cannot_open));
            }
        }, "gal-compress").start();
    }

    private static void run(Activity a, U u, Media.Item it, long px, int q) {
        u.toast(R.string.saving);
        new Thread(() -> {
            Uri r = null;
            try { r = Store.image(a, Store.decode(a, it.uri, px), Store.base(it.name) + "_small", false, q, it); }
            catch (Throwable e) { Log.w(Media.TAG, "mampat", e); }
            final Uri o = r;
            final long n = o == null ? 0 : Store.size(a, o);
            a.runOnUiThread(() -> {
                if (o == null) { u.toast(R.string.not_saved); return; }
                android.widget.Toast.makeText(a, a.getString(R.string.compressed, Formatter.formatShortFileSize(a, it.size), Formatter.formatShortFileSize(a, n)), android.widget.Toast.LENGTH_LONG).show();
            });
        }, "gal-compress").start();
    }
}
