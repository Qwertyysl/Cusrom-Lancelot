package android.graphics;
/** Ujian hos: bitmap ARGB dalam memori. */
public final class Bitmap {
    public enum Config { ARGB_8888 }
    public enum CompressFormat { JPEG }
    public final int[] px;
    private final int w, h;
    private Bitmap(int w, int h) { this.w = w; this.h = h; px = new int[w * h]; }
    public static Bitmap createBitmap(int w, int h, Config c) { return new Bitmap(w, h); }
    public static Bitmap createBitmap(Bitmap b, int x, int y, int w, int h, Matrix m, boolean f) { throw new UnsupportedOperationException(); }
    /** Sampel terdekat: hanya perlu sama untuk kedua-dua enjin. */
    public static Bitmap createScaledBitmap(Bitmap b, int w, int h, boolean f) {
        Bitmap o = new Bitmap(w, h);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) o.px[y * w + x] = b.px[y * b.h / h * b.w + x * b.w / w];
        return o;
    }
    public int getWidth() { return w; }
    public int getHeight() { return h; }
    public void getPixels(int[] p, int off, int stride, int x, int y, int cw, int ch) {
        for (int i = 0; i < ch; i++) System.arraycopy(px, (y + i) * w + x, p, off + i * stride, cw);
    }
    public void setPixels(int[] p, int off, int stride, int x, int y, int cw, int ch) {
        for (int i = 0; i < ch; i++) System.arraycopy(p, off + i * stride, px, (y + i) * w + x, cw);
    }
    public void recycle() { }
    public boolean compress(CompressFormat f, int q, java.io.OutputStream o) { throw new UnsupportedOperationException(); }
}
