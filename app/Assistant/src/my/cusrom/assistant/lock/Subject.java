package my.cusrom.assistant.lock;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.util.Log;
import java.io.InputStream;
import my.cusrom.assistant.R;

/** Subjek gambar (app/rust/core/src/subject.rs): kesan sekali, kemudian topeng boleh dibetulkan dengan jari. */
public final class Subject {
    private static final boolean LIB;

    static {
        boolean ok = false;
        try { System.loadLibrary("cusassistant"); ok = true; } catch (Throwable t) { Log.w("CusRomLock", "pustaka", t); }
        LIB = ok;
    }

    private Subject() { }

    private static native boolean above(Bitmap photo, byte[] mask, Bitmap out);
    private static native boolean detect(byte[] model, Bitmap src, byte[] mask);

    /** Topeng lebar x tinggi; null jika tiada subjek yang jelas. Mengambil beberapa saat: jangan panggil pada thread UI. */
    public static byte[] find(Context c, Bitmap src) {
        if (!LIB) return null;
        try (InputStream in = c.getResources().openRawResource(R.raw.subjek)) {
            byte[] m = new byte[src.getWidth() * src.getHeight()];
            long t = System.nanoTime();
            boolean ok = detect(in.readAllBytes(), src, m);
            Log.i("CusRomLock", "subjek " + ok + " " + (System.nanoTime() - t) / 1_000_000 + " ms");
            return ok ? m : null;
        } catch (Exception e) {
            Log.w("CusRomLock", "subjek", e);
            return null;
        }
    }

    /** Gambar x topeng (topeng boleh lebih kecil daripada gambar). */
    public static Bitmap cut(Bitmap src, Bitmap mask, Bitmap reuse) {
        Bitmap out = reuse != null ? reuse : Bitmap.createBitmap(src.getWidth(), src.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Rect r = new Rect(0, 0, out.getWidth(), out.getHeight());
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        p.setBlendMode(BlendMode.SRC);
        c.drawBitmap(src, null, r, p);
        p.setBlendMode(BlendMode.DST_IN);
        c.drawBitmap(mask, null, r, p);
        return out;
    }

    /** Bahagian foto yang diliputi subjek: tengah x dan atas (0..1); null jika tiada. */
    public static float[] place(byte[] m, int w, int h) {
        if (m == null) return null;
        long n = 0, sx = 0;
        int top = -1;
        for (int y = 0; y < h; y++) {
            int row = 0;
            for (int x = 0, i = y * w; x < w; x++, i++) if (m[i] < 0) { row++; sx += x; }   // >= 128
            n += row;
            if (top < 0 && row > w / 50) top = y;
        }
        return n == 0 || top < 0 ? null : new float[] {sx / (float) n / w, top / (float) h};
    }

    /** Kepala dipotong oleh tepi atas foto: latar tidak boleh disambung di atasnya. */
    public static boolean cropped(byte[] m, int w, int h) {
        int n = 0;
        for (int x = 0, i = h / 100 * w; x < w; x++) if (m[i + x] < 0) n++;
        return n > w / 10;
    }

    /** Latar tambahan setinggi `pad` piksel untuk diletak di atas `small`; null jika tidak dapat dibuat. */
    public static Bitmap above(Bitmap small, byte[] m, int pad) {
        if (!LIB || m == null || pad < 1) return null;
        Bitmap out = Bitmap.createBitmap(small.getWidth(), pad, Bitmap.Config.ARGB_8888);
        return above(small, m, out) ? out : null;
    }
}
