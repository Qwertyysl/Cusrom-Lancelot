package my.cusrom.launcher;

import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;
import android.widget.EditText;
import android.widget.FrameLayout;
import java.util.HashMap;
import java.util.Map;

/** Satu-satunya View skrin utama: melukis arahan daripada enjin Rust dan menghantar sentuhan kepadanya. */
final class Papan extends FrameLayout {
    private static final int L = 10;
    private static final int[] GLIF = {R.drawable.ic_search, R.drawable.ic_search, R.drawable.ic_battery, R.drawable.ic_prev, R.drawable.ic_play, R.drawable.ic_pause, R.drawable.ic_next,
            R.drawable.ic_info, R.drawable.ic_trash, R.drawable.ic_edit, R.drawable.ic_music, R.drawable.ic_alarm, R.drawable.ic_info, R.drawable.ic_remove, R.drawable.ic_wallpaper};

    private final Utama u;
    final float d;
    private float skala = 1;
    private float[] k = new float[4096];
    private final int[] warna = new int[17];
    int latarIkon, isiIkon;
    private final Drawable[] glif = new Drawable[GLIF.length];
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), pi = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG), ps = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final TextPaint pt = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Path potong = new Path();
    private final Typeface biasa = Typeface.create("sans-serif", Typeface.NORMAL), sedang = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private Typeface nipis;
    private Bitmap seni;
    private final Matrix ms = new Matrix();
    final EditText medan;
    private boolean hidup;

    /** Teks yang sudah diukur dan dipendekkan; dibuang bila teksnya bertukar. */
    private static final class Ukuran { String asal, siap; float lebar; }
    private final Map<Long, Ukuran> ukuran = new HashMap<>();

    Papan(Utama u) {
        super(u);
        this.u = u;
        d = getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
        try { nipis = new Typeface.Builder(u.getAssets(), "Outfit-VF.ttf").setFontVariationSettings("'wght' 400").build(); } catch (RuntimeException e) { nipis = null; }
        if (nipis == null) nipis = Typeface.create("sans-serif-light", Typeface.NORMAL);
        for (int i = 0; i < GLIF.length; i++) glif[i] = u.getDrawable(GLIF[i]).mutate();
        medan = new EditText(u);
        medan.setBackground(null);
        medan.setPadding(0, 0, 0, 0);
        medan.setSingleLine(true);
        medan.setTextSize(15.5f);
        medan.setHint(R.string.t_cari);
        medan.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_GO | android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        medan.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        medan.setVisibility(INVISIBLE);
        addView(medan, new LayoutParams(1, 1));
        tema();
    }

    /** Warna sistem semasa; urutannya sama dengan mod `w` dalam enjin.rs. */
    void tema() {
        Configuration c = getResources().getConfiguration();
        boolean g = (c.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        skala = Math.max(0.85f, Math.min(1.2f, c.fontScale));
        int[] s = g
                ? new int[]{0, android.R.color.system_neutral1_800, android.R.color.system_neutral1_50, android.R.color.system_neutral1_800, android.R.color.system_neutral1_900, android.R.color.system_neutral1_50,
                    android.R.color.system_neutral2_300, android.R.color.system_accent1_200, android.R.color.system_accent1_800, android.R.color.system_accent1_200, android.R.color.system_accent1_800,
                    android.R.color.system_neutral1_700, android.R.color.system_neutral1_50, 0, android.R.color.system_neutral2_700, 0, 0}
                : new int[]{0, android.R.color.system_neutral1_10, android.R.color.system_neutral1_900, android.R.color.system_neutral1_10, android.R.color.system_neutral1_50, android.R.color.system_neutral1_900,
                    android.R.color.system_neutral2_600, android.R.color.system_accent1_600, android.R.color.system_accent1_0, android.R.color.system_accent1_600, android.R.color.system_accent1_0,
                    android.R.color.system_neutral1_100, android.R.color.system_neutral1_900, 0, android.R.color.system_neutral2_100, 0, 0};
        for (int i = 0; i < s.length; i++) if (s[i] != 0) warna[i] = u.getColor(s[i]);
        warna[0] = warna[15] = 0xFFFFFFFF;
        warna[13] = 0xFF000000;
        warna[16] = 0xFFC0392B;
        latarIkon = u.getColor(g ? android.R.color.system_accent2_800 : android.R.color.system_accent2_100);
        isiIkon = u.getColor(g ? android.R.color.system_accent1_100 : android.R.color.system_accent1_700);
        medan.setTextColor(warna[5]);
        medan.setHintTextColor(warna[6]);
        ukuran.clear();
        invalidate();
    }

    void seni(Bitmap b) {
        seni = b;
        ps.setShader(b == null ? null : new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        invalidate();
    }

    // ---------------------------------------------------------------- saiz
    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { super.onSizeChanged(w, h, ow, oh); saiz(getRootWindowInsets()); }
    @Override public WindowInsets onApplyWindowInsets(WindowInsets i) { saiz(i); return WindowInsets.CONSUMED; }
    void saiz(WindowInsets i) {
        if (i == null || getWidth() == 0) return;
        Insets s = i.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        boolean tenang = !android.animation.ValueAnimator.areAnimatorsEnabled();
        Rs.saiz(getWidth() / d, getHeight() / d, s.left / d, s.top / d, s.right / d, Math.max(s.bottom / d, 12), i.getInsets(WindowInsets.Type.ime()).bottom / d, tenang);
        invalidate();
    }

    // ---------------------------------------------------------------- sentuhan
    @Override public boolean onTouchEvent(MotionEvent e) {
        int a;   // nombor enjin: 0 turun, 1 gerak, 2 angkat, 3 batal (bukan nombor Android)
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: a = 0; break;
            case MotionEvent.ACTION_MOVE: a = 1; break;
            case MotionEvent.ACTION_UP: a = 2; break;
            case MotionEvent.ACTION_CANCEL: case MotionEvent.ACTION_POINTER_DOWN: a = 3; break;   // jari kedua membatalkan
            default: return true;
        }
        Rs.sentuh(a, e.getX() / d, e.getY() / d, e.getEventTime() / 1000.0);
        u.acara();
        invalidate();
        return true;
    }

    // ---------------------------------------------------------------- lukis
    @Override protected void onDraw(Canvas c) {
        double t = getDrawingTime() / 1000.0;
        int n = Rs.bingkai(t, k);
        hidup = n < 0;
        if (hidup) n = -n - 1;
        if (n > k.length) { k = new float[n * 2]; n = Rs.bingkai(t, k); hidup |= n < 0; if (n < 0) n = -n - 1; }
        boolean cari = false;
        int asas = c.getSaveCount();
        for (int i = 0; i + L <= n; i += L) {
            int o = (int) k[i], id = (int) k[i + 1];
            float x = k[i + 2] * d, y = k[i + 3] * d, w = k[i + 4] * d, h = k[i + 5] * d, j = k[i + 6] * d;
            int alfa = Math.round(255 * Math.max(0, Math.min(1, k[i + 7]))), wr = warna[(int) k[i + 8]];
            switch (o) {
                case 0:
                    if (alfa == 0) break;
                    p.setColor(wr); p.setAlpha(alfa);
                    r.set(x, y, x + w, y + h);
                    if (j > 0) c.drawRoundRect(r, j, j, p); else c.drawRect(r, p);
                    break;
                case 1: {
                    if (alfa == 0) break;
                    Bitmap b = u.ikon(id);
                    if (b == null) break;
                    pi.setAlpha(alfa);
                    r.set(x, y, x + w, y + h);
                    c.drawBitmap(b, null, r, pi);
                    break;
                }
                case 2: if (alfa > 0) teks(c, id, x, y, w, j, wr, alfa, (int) k[i + 9]); break;
                case 3: {
                    if (alfa == 0) break;
                    Drawable g = glif[id];
                    g.setTint(wr); g.setAlpha(alfa);
                    g.setBounds(Math.round(x), Math.round(y), Math.round(x + w), Math.round(y + h));
                    g.draw(c);
                    break;
                }
                case 4:
                    c.save();
                    if (j > 0) { potong.rewind(); potong.addRoundRect(x, y, x + w, y + h, j, j, Path.Direction.CW); c.clipPath(potong); }
                    else c.clipRect(x, y, x + w, y + h);
                    break;
                case 5: if (c.getSaveCount() > asas) c.restore(); break;
                case 6: c.save(); c.translate(0, h); c.scale(k[i + 4], k[i + 4], x, y); break;
                case 7: {
                    cari = true;
                    LayoutParams lp = (LayoutParams) medan.getLayoutParams();
                    int a = Math.round(w), b = Math.round(h);
                    if (lp.width != a || lp.height != b) { lp.width = a; lp.height = b; post(medan::requestLayout); }
                    medan.setTranslationX(x); medan.setTranslationY(y);
                    break;
                }
                case 8:
                    if (alfa == 0) break;
                    r.set(x, y, x + w, y + h);
                    if (seni != null && k[i + 9] > 0) {
                        float z = Math.max(w / seni.getWidth(), h / seni.getHeight());
                        ms.setScale(z, z);
                        ms.postTranslate(x + (w - seni.getWidth() * z) / 2, y + (h - seni.getHeight() * z) / 2);
                        ps.getShader().setLocalMatrix(ms);
                        ps.setAlpha(alfa);
                        c.drawRoundRect(r, j, j, ps);
                    } else {
                        p.setColor(wr); p.setAlpha(alfa);
                        c.drawRoundRect(r, j, j, p);
                        Drawable g = glif[10];
                        g.setTint(warna[10]); g.setAlpha(alfa);
                        int m = Math.round(w * 0.27f);
                        g.setBounds(Math.round(x) + m, Math.round(y) + m, Math.round(x + w) - m, Math.round(y + h) - m);
                        g.draw(c);
                    }
                    break;
                default:
            }
        }
        c.restoreToCount(asas);
        if (cari != (medan.getVisibility() == VISIBLE)) { boolean v = cari; post(() -> medan.setVisibility(v ? VISIBLE : INVISIBLE)); }
        if (hidup) postInvalidateOnAnimation();
        else post(u::diam);
        u.acaraNanti();
    }

    private void teks(Canvas c, int id, float x, float y, float w, float saiz, int warna, int alfa, int gaya) {
        String s = u.teks(id);
        if (s == null || s.isEmpty()) return;
        saiz *= skala;
        boolean besar = saiz > 30 * d * skala;
        pt.setTextSize(saiz);
        pt.setTypeface((gaya & 8) != 0 ? nipis : (gaya & 4) != 0 ? sedang : biasa);
        pt.setColor(warna); pt.setAlpha(alfa);
        if ((gaya & 16) != 0) pt.setShadowLayer(besar ? 10 * d : 4 * d, 0, d, alfa / 3 << 24); else pt.clearShadowLayer();
        long kunci = ((long) id << 32) ^ ((long) Float.floatToIntBits(saiz) << 8) ^ (gaya & 15) ^ ((long) Math.round(w) << 4);
        Ukuran m = ukuran.get(kunci);
        if (m == null || !m.asal.equals(s)) {
            if (ukuran.size() > 600) ukuran.clear();
            m = new Ukuran();
            m.asal = s;
            m.siap = pt.measureText(s) <= w || besar ? s : TextUtils.ellipsize(s, pt, w, TextUtils.TruncateAt.END).toString();
            m.lebar = pt.measureText(m.siap);
            ukuran.put(kunci, m);
        }
        int a = gaya & 3;
        c.drawText(m.siap, a == 1 ? x - m.lebar / 2 : a == 2 ? x - m.lebar : x, y - (pt.ascent() + pt.descent()) / 2, pt);
    }

    // ---------------------------------------------------------------- pembaca skrin
    private float[] kawasan = {};
    private final AccessibilityNodeProvider nod = new AccessibilityNodeProvider() {
        @Override public AccessibilityNodeInfo createAccessibilityNodeInfo(int id) {
            int[] o = new int[2];
            getLocationOnScreen(o);
            if (id == HOST_VIEW_ID) {
                AccessibilityNodeInfo i = AccessibilityNodeInfo.obtain(Papan.this);
                onInitializeAccessibilityNodeInfo(i);
                kawasan = Rs.kawasan();
                for (int n = 0; n < kawasan.length / 5; n++) i.addChild(Papan.this, n);
                if (medan.getVisibility() == VISIBLE) i.addChild(medan);
                return i;
            }
            if (id < 0 || id * 5 + 4 >= kawasan.length) return null;
            int a = id * 5;
            AccessibilityNodeInfo i = AccessibilityNodeInfo.obtain(Papan.this, id);
            i.setPackageName(u.getPackageName());
            i.setClassName(android.widget.Button.class.getName());
            i.setParent(Papan.this);
            i.setContentDescription(u.teks((int) kawasan[a + 4]));
            Rect b = new Rect(Math.round(kawasan[a] * d), Math.round(kawasan[a + 1] * d), Math.round((kawasan[a] + kawasan[a + 2]) * d), Math.round((kawasan[a + 1] + kawasan[a + 3]) * d));
            i.setBoundsInParent(b);
            b.offset(o[0], o[1]);
            i.setBoundsInScreen(b);
            i.setEnabled(true);
            i.setClickable(true);
            i.setVisibleToUser(true);
            i.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
            i.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS);
            return i;
        }
        @Override public boolean performAction(int id, int aksi, Bundle x) {
            if (id == HOST_VIEW_ID) return Papan.super.performAccessibilityAction(aksi, x);
            if (id * 5 + 4 >= kawasan.length) return false;
            if (aksi == AccessibilityNodeInfo.ACTION_CLICK) {
                float cx = kawasan[id * 5] + kawasan[id * 5 + 2] / 2, cy = kawasan[id * 5 + 1] + kawasan[id * 5 + 3] / 2;
                double t = android.os.SystemClock.uptimeMillis() / 1000.0;
                Rs.sentuh(0, cx, cy, t);
                Rs.sentuh(2, cx, cy, t);
                u.acara();
                invalidate();
                return true;
            }
            if (aksi == AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS) {
                AccessibilityEvent e = new AccessibilityEvent(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED);
                e.setSource(Papan.this, id);
                e.setPackageName(u.getPackageName());
                getParent().requestSendAccessibilityEvent(Papan.this, e);
                return true;
            }
            return false;
        }
    };
    @Override public AccessibilityNodeProvider getAccessibilityNodeProvider() { return nod; }
}
