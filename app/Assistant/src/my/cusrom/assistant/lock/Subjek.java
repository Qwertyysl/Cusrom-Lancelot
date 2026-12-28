package my.cusrom.assistant.lock;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.util.Log;
import java.io.InputStream;

/** Subjek gambar (app/rust/core/src/subject.rs): kesan sekali, kemudian topeng boleh dibetulkan dengan jari. */
public final class Subjek {
    private static final boolean LIB;

    static {
        boolean ok = false;
        try { System.loadLibrary("cusassistant"); ok = true; } catch (Throwable t) { Log.w("CusRomKunci", "pustaka", t); }
        LIB = ok;
    }

    private Subjek() { }

    private static native boolean above(Bitmap photo, byte[] mask, Bitmap out);
    private static native int detect(byte[] model, Bitmap src, byte[] mask, int giliran);
    private static native void kini(int giliran);
    private static native boolean kabur(Bitmap b, int r);

    /** Kaburkan bitmap ARGB_8888 kecil di tempat; false = biarkan tanpa kabur. */
    static boolean kaburkan(Bitmap b, int r) {
        try { return LIB && kabur(b, r); } catch (Throwable t) { Log.w("CusRomKunci", "kabur", t); return false; }
    }

    private static final java.util.concurrent.atomic.AtomicInteger GILIRAN = new java.util.concurrent.atomic.AtomicInteger();

    /** Nombor giliran baharu; pengesanan dengan giliran lebih lama berhenti di antara lapisan. */
    public static int giliran() {
        int g = GILIRAN.incrementAndGet();
        if (LIB) kini(g);
        return g;
    }

    /** Hentikan pengesanan `g` jika tiada giliran lebih baharu (skrin ditutup). */
    public static void batal(int g) {
        if (GILIRAN.compareAndSet(g, g + 1) && LIB) kini(g + 1);
    }

    /**
     * Topeng lebar x tinggi; null jika tiada subjek yang jelas. Mengambil beberapa saat: jangan panggil pada thread UI.
     * Hasil gambar terakhir disimpan, jadi membuka semula kertas dinding yang sama tidak mengira semula.
     */
    public static synchronized byte[] find(Context c, Bitmap src, int giliran) {
        if (!LIB) return null;
        int w = src.getWidth(), h = src.getHeight();
        java.nio.ByteBuffer px = java.nio.ByteBuffer.allocate(src.getByteCount());
        src.copyPixelsToBuffer(px);
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(px.array());
        long kunci = crc.getValue() << 32 | java.util.Arrays.hashCode(px.array()) & 0xFFFFFFFFL;
        long versi = versi(c);
        java.io.File f = new java.io.File(c.getCacheDir(), "subjek");
        try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(f))) {
            if (in.readLong() == versi && in.readLong() == kunci && in.readInt() == w && in.readInt() == h) {
                boolean ada = in.readBoolean();
                byte[] m = new byte[ada ? w * h : 0];
                in.readFully(m);
                Log.i("CusRomKunci", "subjek " + ada + " daripada simpanan");
                return ada ? m : null;
            }
        } catch (java.io.IOException e) { /* tiada simpanan atau tidak lengkap: kira semula */ }
        byte[] m = new byte[w * h];
        int ada;
        try (InputStream in = c.getAssets().open("subjek.bin")) {
            long t = System.nanoTime();
            ada = detect(in.readAllBytes(), src, m, giliran);
            Log.i("CusRomKunci", "subjek " + ada + " " + (System.nanoTime() - t) / 1_000_000 + " ms");
        } catch (Exception e) {
            Log.w("CusRomKunci", "subjek", e);
            return null;
        }
        if (ada < 0) return null;
        try (java.io.DataOutputStream out = new java.io.DataOutputStream(new java.io.FileOutputStream(f))) {
            out.writeLong(versi);
            out.writeLong(kunci);
            out.writeInt(w);
            out.writeInt(h);
            out.writeBoolean(ada > 0);
            if (ada > 0) out.write(m);
        } catch (java.io.IOException e) { Log.w("CusRomKunci", "simpanan subjek", e); }
        return ada > 0 ? m : null;
    }

    /** Berubah apabila app atau ROM dikemas kini: hasil pengesan lama tidak diguna semula. */
    private static long versi(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).lastUpdateTime ^ (long) android.os.Build.VERSION.INCREMENTAL.hashCode() << 32; }
        catch (android.content.pm.PackageManager.NameNotFoundException e) { return 0; }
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
