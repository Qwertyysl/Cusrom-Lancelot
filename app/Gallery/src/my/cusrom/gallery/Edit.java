package my.cusrom.gallery;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import java.util.ArrayList;
import java.util.List;

/** Keadaan suntingan (disalin untuk undur) dan geometri yang sama untuk pratonton dan simpanan. */
final class Edit {
    static final int VIGNETTE = 13, LOOK = 11, AMOUNT = 12;

    static final class Stroke {
        /** Titik pada koordinat gambar asal 0..1. */
        final List<float[]> pts = new ArrayList<>();
        int color;
        /** Tebal berbanding lebar gambar asal. */
        float width;
    }

    final float[] v = new float[14];
    /** Potongan dalam bingkai selepas putaran 90, 0..1. */
    final RectF crop = new RectF(0, 0, 1, 1);
    int quarter;
    boolean flip;
    /** Darjah. */
    float tilt;
    List<Stroke> strokes = new ArrayList<>();

    Edit() { v[AMOUNT] = 1; }

    Edit copy() {
        Edit e = new Edit();
        System.arraycopy(v, 0, e.v, 0, v.length);
        e.crop.set(crop);
        e.quarter = quarter;
        e.flip = flip;
        e.tilt = tilt;
        e.strokes = new ArrayList<>(strokes);
        return e;
    }

    boolean same(Edit o) {
        return java.util.Arrays.equals(v, o.v) && crop.equals(o.crop) && quarter == o.quarter && flip == o.flip && tilt == o.tilt && strokes.equals(o.strokes);
    }

    boolean touched() { return !same(new Edit()); }

    boolean color() {
        for (int i = 0; i < LOOK; i++) if (v[i] != 0) return true;
        return v[LOOK] != 0 && v[AMOUNT] != 0;
    }

    /** Nilai untuk Rust: vignet dilukis di sini kerana ia mengikut potongan. */
    float[] engine() { float[] e = v.clone(); e[VIGNETTE] = 0; return e; }

    int fw(int w, int h) { return quarter % 2 == 0 ? w : h; }
    int fh(int w, int h) { return quarter % 2 == 0 ? h : w; }

    /** Zum yang menutup sudut kosong bila gambar dicondongkan. */
    private float cover(float w, float h) {
        double a = Math.toRadians(Math.abs(tilt)), s = Math.sin(a), c = Math.cos(a);
        return (float) Math.max(c + s * h / w, c + s * w / h);
    }

    /** Piksel gambar asal (w x h) -> bingkai (fw x fh) sebelum dipotong. */
    Matrix frame(int w, int h) {
        float fw = fw(w, h), fh = fh(w, h);
        Matrix m = new Matrix();
        m.postTranslate(-w / 2f, -h / 2f);
        m.postRotate(90 * quarter);
        if (flip) m.postScale(-1, 1);
        if (tilt != 0) {
            float z = cover(fw, fh);
            m.postRotate(tilt);
            m.postScale(z, z);
        }
        m.postTranslate(fw / 2, fh / 2);
        return m;
    }

    private static final Paint IMG = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);

    /** Lukis gambar dan goresan; kanvas sudah berada pada koordinat bingkai. */
    void draw(Canvas c, Bitmap b, int w, int h, Stroke live) {
        Matrix m = frame(w, h);
        c.save();
        c.concat(m);
        c.save();
        c.scale((float) w / b.getWidth(), (float) h / b.getHeight());
        c.drawBitmap(b, 0, 0, IMG);
        c.restore();
        for (Stroke s : strokes) stroke(c, s, w, h);
        if (live != null) stroke(c, live, w, h);
        c.restore();
    }

    private static void stroke(Canvas c, Stroke s, int w, int h) {
        if (s.pts.isEmpty()) return;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(s.color);
        p.setStrokeWidth(s.width * w);
        Path q = new Path();
        float[] a = s.pts.get(0);
        q.moveTo(a[0] * w, a[1] * h);
        if (s.pts.size() == 1) q.lineTo(a[0] * w + 0.1f, a[1] * h);
        for (int i = 1; i < s.pts.size(); i++) {
            float[] b = s.pts.get(i);
            q.quadTo(a[0] * w, a[1] * h, (a[0] + b[0]) / 2 * w, (a[1] + b[1]) / 2 * h);
            a = b;
        }
        c.drawPath(q, p);
    }

    /** Vignet pada kawasan yang kekal selepas dipotong. */
    void vignette(Canvas c, RectF r) {
        float k = v[VIGNETTE];
        if (k == 0) return;
        int col = k > 0 ? 0 : 0xFFFFFF, a = Math.round(Math.abs(k) * 190);
        Paint p = new Paint(Paint.DITHER_FLAG);
        RadialGradient g = new RadialGradient(0, 0, 1, new int[] {col, col, a / 3 << 24 | col, a << 24 | col}, new float[] {0, 0.45f, 0.75f, 1}, Shader.TileMode.CLAMP);
        Matrix m = new Matrix();
        m.setScale(r.width() * 0.71f, r.height() * 0.71f);
        m.postTranslate(r.centerX(), r.centerY());
        g.setLocalMatrix(m);
        p.setShader(g);
        c.drawRect(r, p);
    }

    /** Hasil saiz penuh; `src` diubah. */
    Bitmap render(Bitmap src) {
        if (color() && !(Rs.OK && Rs.edit(src, engine()))) throw new IllegalStateException("enjin");
        int w = src.getWidth(), h = src.getHeight();
        if (crop.equals(new RectF(0, 0, 1, 1)) && quarter == 0 && !flip && tilt == 0) {
            Canvas c = new Canvas(src);
            for (Stroke s : strokes) stroke(c, s, w, h);
            vignette(c, new RectF(0, 0, w, h));
            return src;
        }
        float fw = fw(w, h), fh = fh(w, h);
        int ow = Math.max(1, Math.round(crop.width() * fw)), oh = Math.max(1, Math.round(crop.height() * fh));
        Bitmap out = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.save();
        c.translate(-crop.left * fw, -crop.top * fh);
        draw(c, src, w, h, null);
        c.restore();
        vignette(c, new RectF(0, 0, ow, oh));
        src.recycle();
        return out;
    }
}
