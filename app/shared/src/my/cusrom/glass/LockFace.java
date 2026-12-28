package my.cusrom.glass;

import android.animation.TimeInterpolator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.format.DateFormat;
import android.view.View;
import android.view.animation.PathInterpolator;
import java.util.Calendar;
import java.util.Locale;

/**
 * Muka jam skrin kunci: angka kaca tinggi, tarikh di atasnya dan subjek gambar di HADAPAN angka. Dipakai oleh editor
 * dalam Assistant dan oleh SystemUI, jadi yang dilihat semasa memilih ialah yang dipaparkan.
 *
 * Angka dibina daripada garisan (bukan fon): tebalnya tetap walaupun tingginya berubah. Kaca = kertas dinding kabur
 * (dibuat sekali oleh Rust) pada kedudukan skrin yang sama; tiada kabur masa nyata.
 */
public final class LockFace extends View {
    private static final TimeInterpolator RISE = new PathInterpolator(0.16f, 1f, 0.3f, 1f);
    private static final long ENTER = 900, STEP = 70, ROLL = 520, RESIZE = 520, SHEEN = 1300;

    private final Paint glass = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint lift = new Paint(Paint.ANTI_ALIAS_FLAG), rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG), date = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG), pic = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Path line = new Path(), piece = new Path(), shape = new Path();
    private final Matrix subjectAt = new Matrix(), move = new Matrix();
    private Bitmap wall, subject;
    private String now = "", old = "", day = "";
    private boolean fixed, broken, bright;
    private long enterAt = -ENTER * 9, rollAt = -ROLL * 9, sizeAt = -RESIZE * 9;
    /** Pecahan tinggi skrin: atas angka, tinggi angka. */
    private float top = 0.165f, tall = 0.25f, fromTop = top, fromTall = tall, toTop = top, toTall = tall;
    private LinearGradient sweep;

    public LockFace(Context c) {
        super(c);
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setStrokeJoin(Paint.Join.ROUND);
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(dp(1.3f));
        lift.setColor(0x4DFFFFFF);
        date.setColor(0xF2FFFFFF);
        date.setTextAlign(Paint.Align.CENTER);
        date.setTypeface(Typeface.create(Typeface.DEFAULT, 500, false));
        date.setShadowLayer(dp(6), 0, dp(1), 0x59000000);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        tick();
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    // ---------------------------------------------------------------- kandungan
    public void wall(Bitmap b) {
        wall = b;
        bright = bright(b);
        glass.setShader(null);
        invalidate();
    }

    /** Latar cerah di belakang jam: kaca digelapkan sedikit supaya angka masih terbaca. */
    private boolean bright(Bitmap b) {
        if (b == null) return false;
        try {
            int w = b.getWidth(), y = (int) (b.getHeight() * toTop), h = Math.max(1, (int) (b.getHeight() * toTall));
            int[] px = new int[w * Math.min(h, b.getHeight() - y)];
            b.getPixels(px, 0, w, 0, y, w, px.length / w);
            long s = 0;
            for (int c : px) s += (c >> 16 & 255) * 54 + (c >> 8 & 255) * 183 + (c & 255) * 19;
            return s / px.length > 158 * 256;
        } catch (RuntimeException e) { return false; }   // bitmap perkakasan: kekal putih
    }

    /** `at`: piksel subjek -> piksel paparan; null = tiada subjek. */
    public void subject(Bitmap b, Matrix at) {
        subject = b;
        subjectAt.set(at);
        invalidate();
    }

    public void place(float top, float tall, boolean animate) {
        if (Math.abs(top - toTop) < 1e-4f && Math.abs(tall - toTall) < 1e-4f) return;
        long t = SystemClock.uptimeMillis();
        size(t);
        fromTop = this.top;
        fromTall = this.tall;
        toTop = top;
        toTall = tall;
        sizeAt = animate ? t : t - RESIZE;
        invalidate();
    }

    /** Baca masa semula; angka yang bertukar bergulung. */
    public void tick() {
        if (fixed) return;
        Calendar k = Calendar.getInstance();
        boolean h24 = DateFormat.is24HourFormat(getContext());
        int h = k.get(Calendar.HOUR_OF_DAY);
        if (!h24) h = (h + 11) % 12 + 1;
        Locale l = getResources().getConfiguration().getLocales().get(0);
        String s = String.format(Locale.ROOT, h24 ? "%02d%02d" : "%d%02d", h, k.get(Calendar.MINUTE));
        day = DateFormat.format(DateFormat.getBestDateTimePattern(l, "EEEdMMM"), k).toString();
        if (!s.equals(now)) {
            if (now.length() == s.length()) { old = now; rollAt = SystemClock.uptimeMillis(); }
            now = s;
        }
        invalidate();
    }

    /** Masa tetap untuk ujian tangkapan skrin. */
    public void fixed(String digits, String day) { fixed = true; now = digits; this.day = day; invalidate(); }

    /** Angka naik dari belakang subjek, diikuti satu kilasan cahaya. */
    public void enter() {
        enterAt = SystemClock.uptimeMillis();
        invalidate();
    }

    // ---------------------------------------------------------------- lukisan
    private boolean size(long t) {
        float p = Math.min(1f, (t - sizeAt) / (float) RESIZE), e = RISE.getInterpolation(Math.max(0, p));
        top = fromTop + (toTop - fromTop) * e;
        tall = fromTall + (toTall - fromTall) * e;
        return p < 1f;
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { glass.setShader(null); sweep = null; }

    /** Lukisan gagal: pemanggil patut kembali kepada jam asal. */
    public boolean broken() { return broken; }

    @Override protected void onDraw(Canvas c) {
        if (broken) return;
        int save = c.save();
        try {
            face(c);
        } catch (Throwable t) {
            android.util.Log.w("CusRomLock", "lukis", t);
            broken = true;
        }
        c.restoreToCount(save);
    }

    private void face(Canvas c) {
        int w = getWidth(), h = getHeight(), n = now.length();
        if (w == 0 || h == 0 || n == 0) return;
        long t = SystemClock.uptimeMillis();
        boolean busy = size(t) | t - enterAt < ENTER + STEP * n | t - rollAt < ROLL | t - enterAt < SHEEN;
        paints(w, h);
        // landskap: ukuran ikut sisi pendek supaya angka tidak melebar
        float u = Math.min(w, h), dw = u * 0.135f, pen = u * 0.05f, gap = u * 0.085f, mid = gap * 1.25f;
        float full = dw * n + gap * (n - 2) + mid, x = (w - full) / 2, y = top * h, dh = Math.max(tall * h, dw * 1.2f);
        this.pen.setStrokeWidth(pen);
        float in = RISE.getInterpolation(clamp((t - enterAt) / (float) ENTER));
        date.setTextSize(u * 0.046f);
        date.setAlpha((int) (0xF2 * in));
        c.drawText(day, w / 2f, y - pen / 2 - u * 0.04f, date);
        for (int i = 0; i < n; i++) {
            float p = RISE.getInterpolation(clamp((t - enterAt - STEP * i) / (float) ENTER));
            float roll = old.length() == n && old.charAt(i) != now.charAt(i) ? RISE.getInterpolation(clamp((t - rollAt) / (float) ROLL)) : 1f;
            // masuk: angka memanjang ke atas dari garis bawahnya
            float hh = dh * (0.35f + 0.65f * p), yy = y + dh - hh + (1 - p) * dh * 0.25f;
            if (roll < 1f) digit(c, old.charAt(i), x, yy - roll * dh * 0.3f, dw, hh, (1 - roll) * (1 - roll) * p);
            digit(c, now.charAt(i), x, yy + (1 - roll) * dh * 0.3f, dw, hh, roll * p);
            x += dw + (i == n - 3 ? mid : gap);
        }
        float s = (t - enterAt - 250) / (float) (SHEEN - 250);
        busy |= s < 1f;
        if (subject != null && !subject.isRecycled()) c.drawBitmap(subject, subjectAt, pic);
        if (busy) postInvalidateOnAnimation();
    }

    private static float clamp(float v) { return Math.max(0f, Math.min(1f, v)); }

    private void paints(int w, int h) {
        if (glass.getShader() == null && wall != null) {
            BitmapShader s = new BitmapShader(wall, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            float k = Math.max(w / (float) wall.getWidth(), h / (float) wall.getHeight());
            Matrix m = new Matrix();
            m.setScale(k, k);
            m.postTranslate((w - wall.getWidth() * k) / 2, (h - wall.getHeight() * k) / 2);
            s.setLocalMatrix(m);
            glass.setShader(s);
        }
        if (sweep == null) {
            sweep = new LinearGradient(0, 0, w * 0.35f, w * 0.12f, new int[] {0x00FFFFFF, 0x8CFFFFFF, 0x00FFFFFF},
                    null, Shader.TileMode.CLAMP);
            sheen.setShader(sweep);
        }
    }

    private void digit(Canvas c, char d, float x, float y, float w, float h, float a) {
        if (a <= 0.01f) return;
        build(d, x, y, w, h);
        int al = Math.round(255 * a);
        if (wall != null) { glass.setAlpha(al); c.drawPath(shape, glass); }
        lift.setColor(bright ? 0xFF1A1C22 : 0xFFFFFFFF);
        lift.setAlpha((bright ? 0x4D : wall != null ? 0x52 : 0x73) * al / 255);
        c.drawPath(shape, lift);
        float s = (SystemClock.uptimeMillis() - enterAt - 250) / (float) (SHEEN - 250);
        if (s > 0f && s < 1f) {
            move.setTranslate(-getWidth() * 0.4f + s * getWidth() * 1.5f, 0);
            sweep.setLocalMatrix(move);
            sheen.setAlpha(al);
            c.drawPath(shape, sheen);
        }
        rim.setShader(new LinearGradient(0, y, 0, y + h, new int[] {0xF2FFFFFF, 0x66FFFFFF, 0x66FFFFFF, 0xE6FFFFFF},
                new float[] {0f, 0.3f, 0.7f, 1f}, Shader.TileMode.CLAMP));
        rim.setAlpha(al);
        c.drawPath(shape, rim);
    }

    /** Garis tengah setiap angka dalam kotak w x h, ditebalkan jadi bentuk bersudut bulat. */
    private void build(char d, float x, float y, float w, float h) {
        shape.reset();
        float m = 0.5f, e = Math.min(0.3f, 0.55f * w / h);
        switch (d) {
            case '0': add(x, y, w, h, true, 0, 0, 1, 0, 1, 1, 0, 1); break;
            case '1': add(x, y, w, h, false, 0.12f, e, 0.66f, 0, 0.66f, 1); break;
            case '2': add(x, y, w, h, false, 0, e, 0, 0, 1, 0, 1, m, 0, m, 0, 1, 1, 1); break;
            case '3': add(x, y, w, h, false, 0, 0, 1, 0, 1, 1, 0, 1); add(x, y, w, h, false, 0.3f, m, 1, m); break;
            case '4': add(x, y, w, h, false, 0, 0, 0, 0.62f, 1, 0.62f); add(x, y, w, h, false, 1, 0, 1, 1); break;
            case '5': add(x, y, w, h, false, 1, 0, 0, 0, 0, m, 1, m, 1, 1, 0, 1); break;
            case '6': add(x, y, w, h, false, 1, 0, 0, 0, 0, 1, 1, 1, 1, m, 0, m); break;
            case '7': add(x, y, w, h, false, 0, 0, 1, 0, 0.4f, 1); break;
            case '8': add(x, y, w, h, true, 0, 0, 1, 0, 1, 1, 0, 1); add(x, y, w, h, false, 0, m, 1, m); break;
            default: add(x, y, w, h, false, 1, m, 0, m, 0, 0, 1, 0, 1, 1, 0, 1);
        }
    }

    private void add(float x, float y, float w, float h, boolean close, float... p) {
        int n = p.length / 2;
        float r = Math.min(w, h) * 0.46f;
        line.reset();
        for (int i = 0; i < n + (close ? 1 : 0); i++) {
            float px = x + p[2 * (i % n)] * w, py = y + p[2 * (i % n) + 1] * h;
            if (!close && (i == 0 || i == n - 1)) {
                if (i == 0) line.moveTo(px, py); else line.lineTo(px, py);
                continue;
            }
            int a = (i + n - 1) % n, b = (i + 1) % n;
            float ax = x + p[2 * a] * w, ay = y + p[2 * a + 1] * h, bx = x + p[2 * b] * w, by = y + p[2 * b + 1] * h;
            float la = (float) Math.hypot(ax - px, ay - py), lb = (float) Math.hypot(bx - px, by - py);
            float q = Math.min(r, Math.min(la, lb) / 2);
            float sx = px + (ax - px) / la * q, sy = py + (ay - py) / la * q, ex = px + (bx - px) / lb * q, ey = py + (by - py) / lb * q;
            if (i == 0) line.moveTo(ex, ey);
            else {
                line.lineTo(sx, sy);
                if (i < n || close) line.cubicTo(sx + (px - sx) * 0.55f, sy + (py - sy) * 0.55f, ex + (px - ex) * 0.55f, ey + (py - ey) * 0.55f, ex, ey);
            }
        }
        if (close) line.close();
        pen.getFillPath(line, piece);
        // gabung: tiada garisan dalaman di tempat garis bertemu
        shape.op(piece, Path.Op.UNION);
    }
}
