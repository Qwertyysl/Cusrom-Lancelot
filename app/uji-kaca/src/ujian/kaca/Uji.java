package ujian.kaca;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.PixelCopy;
import java.io.File;
import java.io.FileOutputStream;

/** Kertas dinding kabur palsu (hijau) dan bacaan piksel daripada tetingkap yang benar-benar dipapar. */
final class Uji {
    static final Handler main = new Handler(Looper.getMainLooper());

    static boolean dark(Context c) {
        return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    /** Simpanan GlassKit: tanpa ini kaca tidak pernah dilukis, kerana Assistant menolak app ujian. */
    static void seed(Context c, int tint, boolean dark) {
        Bitmap b = Bitmap.createBitmap(96, 213, Bitmap.Config.ARGB_8888);
        b.eraseColor(0xFF10A040);
        File f = new File(c.getCacheDir(), "kaca-" + Integer.toHexString(tint) + (dark ? "g" : "c") + ".png");
        try (FileOutputStream o = new FileOutputStream(f)) { b.compress(Bitmap.CompressFormat.PNG, 100, o); }
        catch (java.io.IOException e) { throw new RuntimeException(e); }
    }

    /** Hijau = kaca dilukis; selain itu = warna rata asal. */
    static void check(Activity a, String what, float x, float y, boolean want, Runnable next) {
        android.view.View d = a.getWindow().getDecorView();
        Bitmap b = Bitmap.createBitmap(d.getWidth(), d.getHeight(), Bitmap.Config.ARGB_8888);
        PixelCopy.request(a.getWindow(), b, r -> {
            int p = b.getPixel((int) (b.getWidth() * x), (int) (b.getHeight() * y));
            boolean green = Color.green(p) > Color.red(p) + 30 && Color.green(p) > Color.blue(p) + 20;
            Log.i("UjiKaca", (r == PixelCopy.SUCCESS && green == want ? "LULUS " : "GAGAL ") + what
                    + " kaca=" + green + " piksel=" + Integer.toHexString(p) + " salin=" + r);
            next.run();
        }, main);
    }
}
