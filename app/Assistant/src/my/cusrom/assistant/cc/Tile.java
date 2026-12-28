package my.cusrom.assistant.cc;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import my.cusrom.assistant.R;

/** Satu jubin Pusat Kawalan. Kandungan dibina semula bila saiz (w x h sel) berubah. */
abstract class Tile extends FrameLayout {
    final String id;
    final int minArea;
    int w, h, r, c;
    final Cc cc;

    Tile(Cc cc, String id, int w, int h, int minArea) {
        super(cc.ctx);
        this.cc = cc;
        this.id = id;
        this.w = w;
        this.h = h;
        this.minArea = minArea;
        setClipChildren(false);   // badan jubin membesar sedikit bila ditekan (gaya iOS)
    }

    /** Saiz dibenarkan? (luas minimum, contoh sambungan/media perlu 4 sel). */
    boolean fits(int nw, int nh) { return nw * nh >= minArea; }

    void setSize(int nw, int nh) {
        w = nw;
        h = nh;
        build();
    }

    abstract void build();
    abstract void refresh();
    abstract String label();

    float radius() {
        int cell = getParent() instanceof CcGrid ? ((CcGrid) getParent()).cell : Cc.dp(getContext(), 76);
        return h == 1 || w == 1 ? cell / 2f : Cc.dp(getContext(), 30);   // bulatan, kapsul, gelangsar: hujung bulat penuh
    }

    GradientDrawable paint(View v, int color, float rad) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(rad);
        v.setBackground(v.isClickable() ? new RippleDrawable(ColorStateList.valueOf(Cc.RIPPLE), g, null) : g);
        return g;
    }

    // ------------------------------------------------------------------ animasi
    // Gelangsar (volum, kecerahan) tidak memakai mana-mana animasi di bawah.
    static final android.view.animation.Interpolator EASE =
            new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f);
    static final android.view.animation.Interpolator SPRING =
            new android.view.animation.OvershootInterpolator(2.6f);

    /** Titik sentuhan terakhir dalam jubin (gaya Kapsul: warna merebak dari sini). */
    float touchX = -1, touchY = -1;

    @Override public boolean hasOverlappingRendering() { return false; }   // pudar semasa buka tanpa lapisan tambahan

    /** Badan jubin membesar (to > 1) atau mengecil sedikit semasa disentuh dan melantun bila dilepaskan. */
    void pressable(View v, float to) {
        v.setOnTouchListener((x, e) -> {
            if (cc.panelEditing()) return false;
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    touchX = e.getX();
                    touchY = e.getY();
                    x.animate().scaleX(to).scaleY(to).setDuration(120).setInterpolator(EASE).start();
                    break;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    x.animate().scaleX(1f).scaleY(1f).setDuration(340).setInterpolator(SPRING).start();
                    break;
                default:
            }
            return false;   // klik / tekan lama tetap diurus oleh paparan itu sendiri
        });
    }

    private static android.animation.ObjectAnimator keys(View v, String prop, long ms, float... vals) {
        android.animation.ObjectAnimator a = android.animation.ObjectAnimator.ofFloat(v, prop, vals);
        a.setDuration(ms);
        a.setInterpolator(EASE);
        a.start();
        return a;
    }

    /** Animasi ikon bila jubin ditekan; gaya ikut fungsi jubin. on = keadaan selepas tekan. */
    static void kick(String id, View ic, boolean on) {
        ic.animate().cancel();
        ic.setScaleX(1f);
        ic.setScaleY(1f);
        ic.setRotation(0f);
        ic.setTranslationX(0f);
        ic.setTranslationY(0f);
        ic.setAlpha(1f);
        float d = ic.getResources().getDisplayMetrics().density;
        switch (id) {
            case "rot":     // pusing suku bulatan ke arah putaran
                ic.setRotation(on ? -90f : 90f);
                ic.animate().rotation(0f).setDuration(460).setInterpolator(SPRING).start();
                break;
            case "dark":    // separuh pusingan, gelap/terang bertukar
                ic.setRotation(-180f);
                ic.animate().rotation(0f).setDuration(520).setInterpolator(EASE).start();
                break;
            case "air":     // kapal terbang meluncur masuk dari kiri bawah
                ic.setTranslationX(-14 * d);
                ic.setTranslationY(8 * d);
                ic.setAlpha(0f);
                ic.animate().translationX(0f).translationY(0f).alpha(1f).setDuration(420).setInterpolator(EASE).start();
                break;
            case "game":    // gegar kiri-kanan
                keys(ic, "translationX", 420, 0, -5 * d, 5 * d, -3.5f * d, 3.5f * d, -1.5f * d, 0);
                break;
            case "focus":   // loceng berayun
                ic.setPivotY(ic.getHeight() * 0.15f);
                keys(ic, "rotation", 560, 0, -20, 16, -10, 6, 0);
                break;
            case "saver":   // bateri melantun naik
                keys(ic, "translationY", 460, 0, -6 * d, 0, -2 * d, 0);
                break;
            case "rec": case "shot":   // denyut
                keys(ic, "scaleX", 360, 1f, 1.28f, 0.92f, 1f);
                keys(ic, "scaleY", 360, 1f, 1.28f, 0.92f, 1f);
                break;
            case "torch":   // cahaya menyala dari kecil
                ic.setScaleX(0.55f);
                ic.setScaleY(0.55f);
                ic.setAlpha(0.4f);
                ic.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(380).setInterpolator(SPRING).start();
                break;
            case "wifi": case "data":   // isyarat naik dari bawah
                ic.setTranslationY(7 * d);
                ic.setAlpha(0.3f);
                ic.animate().translationY(0f).alpha(1f).setDuration(380).setInterpolator(SPRING).start();
                break;
            default:        // timbul (Bluetooth, DNS, kalkulator, ...)
                ic.setScaleX(0.7f);
                ic.setScaleY(0.7f);
                ic.animate().scaleX(1f).scaleY(1f).setDuration(380).setInterpolator(SPRING).start();
        }
    }

    static final android.view.animation.Interpolator POP =
            new android.view.animation.OvershootInterpolator(1.3f);

    @Override protected void onSizeChanged(int nw, int nh, int ow, int oh) {
        super.onSizeChanged(nw, nh, ow, oh);
        post(this::refresh);
    }

    int dp(float v) { return Cc.dp(getContext(), v); }

    static TextView text(Context c, CharSequence s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        if (bold) t.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 600, false));
        return t;
    }

    /** Tajuk boleh dua baris; sari kata disorok bila tajuk berbalut atau kosong (kapsul kekal kemas). */
    static void wrapTitle(TextView title, TextView sub) {
        if (title.getText().toString().trim().indexOf(' ') < 0) {
            // satu perkataan (Bluetooth, Flashlight): jangan patah di tengah kata, kecilkan saiz
            title.setSingleLine(true);
            title.setEllipsize(null);
            title.setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        } else {
            title.setSingleLine(false);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
        }
        sub.setSingleLine(false);   // sari kata (contoh nama hos DNS) boleh 2 baris bila tajuk sebaris
        sub.setMaxLines(2);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        title.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int want = title.getLineCount() > 1 || sub.getText().length() == 0 ? View.GONE : View.VISIBLE;
            if (sub.getVisibility() != want) sub.post(() -> sub.setVisibility(want));
        });
    }

    static ImageView icon(Context c, int res, int color, int size) {
        ImageView iv = new ImageView(c);
        iv.setImageResource(res);
        iv.setImageTintList(ColorStateList.valueOf(color));
        iv.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        return iv;
    }

    // ------------------------------------------------------------------ suis biasa
    /** Keadaan & tindakan satu suis (Wi-Fi, lampu suluh, ...). */
    interface Spec {
        boolean on();
        void click();
        default void longClick() { }
        default String sub(boolean on) { return null; }
        /** Peralihan: 1 = sedang hidupkan, -1 = sedang matikan, 0 = stabil. */
        default int busy() { return 0; }
        /** Bilangan titik tahap (lampu suluh), 0 = tiada. */
        default int dots() { return 0; }
        default int dotsOn() { return 0; }
        /** Boleh digunakan sekarang (cth. data mudah alih: ada SIM & bukan mod pesawat). Tidak = kelabu, tekan diabaikan. */
        default boolean usable() { return true; }
    }

    static boolean usable(Spec s) {
        try { return s.usable(); } catch (Throwable t) { return true; }
    }

    /**
     * Suis: 1 lajur = bulatan ikon sahaja, 2+ lajur = kapsul (ikon + tajuk + keadaan).
     * Hidup = isi warna utama tema sistem, mati = permukaan tema.
     */
    /** Gelang berputar nipis di keliling ikon semasa suis dalam peralihan. */
    static final class Ring extends View {
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF r = new android.graphics.RectF();
        private boolean spin;

        Ring(Context c) {
            super(c);
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            p.setStrokeWidth(c.getResources().getDisplayMetrics().density * 2.2f);
        }

        void set(boolean on, int color) {
            p.setColor(color);
            if (spin != on) { spin = on; setVisibility(on ? VISIBLE : GONE); }
            invalidate();
        }

        @Override protected void onDraw(android.graphics.Canvas c) {
            if (!spin) return;
            float s = p.getStrokeWidth();
            r.set(s, s, getWidth() - s, getHeight() - s);
            float a = (android.os.SystemClock.uptimeMillis() % 1000L) * 0.36f;
            c.drawArc(r, a, 270, false, p);
            postInvalidateOnAnimation();
        }
    }

    static final class Toggle extends Tile {
        final int iconRes, labelRes;
        final Spec spec;
        private View body;
        private ImageView ic;
        private TextView t1, t2;
        private LinearLayout dotRow;
        private Ring ring;
        private int shownFg;
        private boolean shown, lit;
        private Isi fill;

        Toggle(Cc cc, String id, int w, int h, int iconRes, int labelRes, Spec spec) {
            super(cc, id, w, h, 1);
            this.iconRes = iconRes;
            this.labelRes = labelRes;
            this.spec = spec;
            build();
        }

        @Override String label() { return getContext().getString(labelRes); }

        /** Pixel: jubin hidup bersegi bucu bulat (gelang pilihan dalam mod suai ikut bentuknya). */
        @Override float radius() {
            float r = super.radius();
            return Gaya.cur == Gaya.PIXEL && lit ? Math.min(r, dp(22)) : r;
        }

        @Override void build() {
            removeAllViews();
            Context c = getContext();
            LinearLayout box = new LinearLayout(c);
            boolean wide = w >= 2;
            box.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
            ic = icon(c, iconRes, Cc.FG, dp(26));
            // ikon dalam bingkai dengan gelang berputar (peralihan hidup/mati)
            FrameLayout icBox = new FrameLayout(c);
            ring = new Ring(c);
            icBox.addView(ring, new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER));
            icBox.addView(ic, new FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER));
            icBox.setClipChildren(false);
            box.setClipChildren(false);   // animasi ikon boleh melepasi bingkai seketika
            if (wide) {
                box.setGravity(Gravity.CENTER_VERTICAL);
                box.setPadding(dp(11), 0, dp(14), 0);
                box.addView(icBox, new LinearLayout.LayoutParams(dp(40), dp(40)));
                LinearLayout col = new LinearLayout(c);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setGravity(Gravity.CENTER_VERTICAL);
                t1 = text(c, label(), 14, Cc.FG, true);
                t2 = text(c, "", 12, Cc.DIM, false);
                wrapTitle(t1, t2);
                col.addView(t1);
                col.addView(t2);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
                lp.leftMargin = dp(5);
                box.addView(col, lp);
            } else {
                box.setGravity(Gravity.CENTER);
                box.addView(icBox, new LinearLayout.LayoutParams(dp(40), dp(40)));
                t1 = null;
                t2 = null;
            }
            dotRow = new LinearLayout(c);
            dotRow.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-2, -2);
            dl.topMargin = dp(5);
            if (!wide) box.addView(dotRow, dl);
            body = box;
            shown = false;
            fill = new Isi();
            box.setBackground(new RippleDrawable(ColorStateList.valueOf(Cc.RIPPLE), fill, null));
            box.setClickable(true);
            pressable(box, 1.07f);
            box.setOnClickListener(v -> {
                if (cc.panelEditing()) return;
                if (!usable(spec)) { refresh(); return; }   // sama seperti jubin sistem: tidak tersedia
                boolean was;
                try { was = spec.on(); } catch (Throwable t) { was = false; }
                kick(id, ic, !was);
                fill.origin(touchX, touchY);
                if (Gaya.cur == Gaya.KAPSUL) fill.light(touchX, touchY);
                cc.tapped(this, 1f);
                cc.safe(spec::click);
                if (Cc.toasts(id)) {
                    boolean now = !was;
                    if ("torch".equals(id)) { try { now = spec.on(); } catch (Throwable t) { now = !was; } }
                    cc.toast(label(), now);
                }
                cc.refreshSoon();
            });
            box.setOnLongClickListener(v -> {
                if (cc.panelEditing()) return false;
                cc.anchor = this;
                cc.safe(spec::longClick);
                return true;
            });
            box.setContentDescription(label());
            addView(box, new FrameLayout.LayoutParams(-1, -1));
            refresh();
        }

        @Override void refresh() {
            if (body == null) return;
            boolean ok = usable(spec);
            boolean on;
            try { on = ok && spec.on(); } catch (Throwable t) { on = false; }
            int busy = 0;
            if (ok) try { busy = spec.busy(); } catch (Throwable ignored) { }
            body.setAlpha(ok ? 1f : 0.4f);
            int fg = on ? Gaya.onFg(id) : Cc.FG;
            float rad = super.radius(), side = Math.min(getWidth(), getHeight()) / 2f;
            if (side > 0) rad = Math.min(rad, side);
            fill.colors(Cc.OFF, Gaya.on(id), rad, Math.min(rad, dp(22)));
            lit = on;
            final int from = shownFg, to = fg;
            final boolean to1 = on;
            android.animation.ArgbEvaluator ev = new android.animation.ArgbEvaluator();
            boolean turn = shown && isShown();
            fill.set(on, turn, p -> ic.setImageTintList(ColorStateList.valueOf((int) ev.evaluate(to1 ? p : 1f - p, from, to))));
            if (!turn) ic.setImageTintList(ColorStateList.valueOf(fg));
            shown = true;
            shownFg = fg;
            ring.set(busy != 0, fg);
            if (t1 != null) {
                t1.setTextColor(fg);
                String s;
                if (busy != 0) s = getContext().getString(busy > 0 ? R.string.cc_turning_on : R.string.cc_turning_off);
                else try { s = spec.sub(on); } catch (Throwable t) { s = null; }
                t2.setText(s != null ? s : getContext().getString(on ? R.string.state_on : R.string.state_off));
                t2.setTextColor(on ? (fg & 0x00FFFFFF) | 0xCC000000 : Cc.DIM);
                if (t2.length() == 0) t2.setVisibility(View.GONE);
                else if (t1.getLineCount() <= 1) t2.setVisibility(View.VISIBLE);
            }
            int n = 0;
            try { n = spec.dots(); } catch (Throwable ignored) { }
            dotRow.removeAllViews();
            dotRow.setVisibility(n > 0 && on ? View.VISIBLE : View.GONE);
            int lit = 0;
            try { lit = spec.dotsOn(); } catch (Throwable ignored) { }
            for (int i = 0; i < n; i++) {
                View d = new View(getContext());
                GradientDrawable g = new GradientDrawable();
                g.setShape(GradientDrawable.OVAL);
                g.setColor(i < lit ? fg : (fg & 0x00FFFFFF) | 0x55000000);
                d.setBackground(g);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(5), dp(5));
                p.leftMargin = p.rightMargin = dp(2);
                dotRow.addView(d, p);
            }
            body.setStateDescription(getContext().getString(!ok ? R.string.cc_unavailable : on ? R.string.state_on : R.string.state_off));
        }
    }

    // ------------------------------------------------------------------ kumpulan sambungan
    static final class Group extends Tile {
        final int[] icons, labels;
        final Spec[] specs;
        private final View[] btn = new View[4];
        private final ImageView[] ics = new ImageView[4];
        private final Isi[] fills = new Isi[4];
        private boolean first = true;
        private View body;
        private int shown;

        /** Susunan sama seperti Cc.connTile: kapal terbang, data, Wi-Fi, Bluetooth. */
        private static final String[] GROUP_IDS = {"air", "data", "wifi", "bt"};

        Group(Cc cc, int w, int h, int[] icons, int[] labels, Spec[] specs) {
            super(cc, "conn", w, h, 4);
            this.icons = icons;
            this.labels = labels;
            this.specs = specs;
            build();
        }

        @Override String label() { return getContext().getString(R.string.cc_t_conn); }

        @Override void build() {
            removeAllViews();
            Context c = getContext();
            android.widget.GridLayout g = new android.widget.GridLayout(c);
            boolean row = w >= 4 && h == 1;
            g.setColumnCount(row ? 4 : 2);
            g.setUseDefaultMargins(false);
            g.setClipChildren(false);   // butang membesar bila ditekan
            int size = shown > 0 ? shown : dp(56);
            for (int i = 0; i < 4; i++) {
                FrameLayout b = new FrameLayout(c);
                ImageView iv = new ImageView(c);
                iv.setImageResource(icons[i]);
                b.addView(iv, new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
                fills[i] = new Isi();
                b.setBackground(new RippleDrawable(ColorStateList.valueOf(Cc.RIPPLE), fills[i], null));
                b.setClickable(true);
                b.setContentDescription(c.getString(labels[i]));
                final int k = i;
                pressable(b, 1.12f);
                b.setOnClickListener(v -> {
                    if (cc.panelEditing()) return;
                    if (!usable(specs[k])) { refresh(); return; }
                    boolean was;
                    try { was = specs[k].on(); } catch (Throwable t) { was = false; }
                    kick(GROUP_IDS[k], iv, !was);
                    fills[k].origin(touchX, touchY);
                    if (Gaya.cur == Gaya.KAPSUL) fills[k].light(touchX, touchY);
                    cc.tapped(this, 0.4f);
                    cc.safe(specs[k]::click);
                    cc.toast(c.getString(labels[k]), !was);
                    cc.refreshSoon();
                });
                b.setOnLongClickListener(v -> {
                    if (cc.panelEditing()) return false;
                    cc.anchor = this;
                    cc.safe(specs[k]::longClick);
                    return true;
                });
                android.widget.GridLayout.LayoutParams lp = new android.widget.GridLayout.LayoutParams(
                        android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED, 1f),
                        android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED, 1f));
                lp.width = size;
                lp.height = size;
                lp.setGravity(Gravity.CENTER);
                g.addView(b, lp);
                btn[i] = b;
                ics[i] = iv;
            }
            FrameLayout box = new FrameLayout(c);
            box.setClipChildren(false);
            box.addView(g, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
            int p = dp(6);
            box.setPadding(p, p, p, p);
            body = box;
            addView(box, new FrameLayout.LayoutParams(-1, -1));
            first = true;
            refresh();
            first = false;
        }

        /** Butang bulat sebesar yang muat dalam jubin (sel lebih rendah bila jubin bertambah). */
        @Override protected void onMeasure(int ws, int hs) {
            boolean row = w >= 4 && h == 1;
            int cw = (MeasureSpec.getSize(ws) - dp(12)) / (row ? 4 : 2), ch = (MeasureSpec.getSize(hs) - dp(12)) / (row ? 1 : 2);
            int d = Math.max(dp(32), Math.min(dp(60), Math.min(cw, ch) - dp(row ? 0 : 4)));
            if (d != shown) {
                shown = d;
                for (View b : btn) {
                    if (b == null) continue;
                    b.getLayoutParams().width = b.getLayoutParams().height = d;
                    b.requestLayout();
                }
            }
            super.onMeasure(ws, hs);
        }

        @Override void refresh() {
            if (body == null) return;
            paint(body, Cc.OFF, radius());
            for (int i = 0; i < 4; i++) {
                boolean ok = usable(specs[i]);
                boolean on;
                try { on = ok && specs[i].on(); } catch (Throwable t) { on = false; }
                btn[i].setAlpha(ok ? 1f : 0.4f);
                float rad = shown / 2f;
                int fg = on ? Gaya.onFg(GROUP_IDS[i]) : Cc.FG;
                fills[i].colors((Cc.FG & 0x00FFFFFF) | 0x1F000000, Gaya.on(GROUP_IDS[i]), rad, rad * 0.62f);
                ImageView iv = ics[i];
                fills[i].set(on, !first && isShown(), p -> { if (p >= 0.35f) iv.setImageTintList(ColorStateList.valueOf(fg)); });
                iv.setImageTintList(ColorStateList.valueOf(fg));
                btn[i].setStateDescription(getContext().getString(!ok ? R.string.cc_unavailable : on ? R.string.state_on : R.string.state_off));
            }
        }
    }

    // ------------------------------------------------------------------ gelangsar
    interface Level {
        float get();
        void set(float v, boolean done);
        int icon(float v);
    }

    static final class Slider extends Tile {
        final int labelRes;
        final Level level;
        private CcSlider s;

        Slider(Cc cc, String id, int w, int h, int labelRes, Level level) {
            super(cc, id, w, h, 2);
            this.labelRes = labelRes;
            this.level = level;
            build();
        }

        @Override String label() { return getContext().getString(labelRes); }

        @Override void build() {
            removeAllViews();
            s = new CcSlider(getContext());
            s.spin = "bright".equals(id);
            s.setContentDescription(label());
            s.setListener((v, done) -> {
                if (cc.panelEditing()) return;
                cc.safe(() -> level.set(v, done));
                s.setIcon(getContext().getDrawable(level.icon(v)).mutate());
            });
            // tekan lama tanpa gerak: gelangsar besar di tengah skrin dengan pilihan tambahan
            s.setLongPress(() -> { if (!cc.panelEditing()) cc.expandSlider(this); });
            addView(s, new FrameLayout.LayoutParams(-1, -1));
            refresh();
        }

        @Override void refresh() {
            if (s == null) return;
            float v;
            try { v = level.get(); } catch (Throwable t) { v = 0; }
            s.setValue(v);
            s.setIcon(getContext().getDrawable(level.icon(v)).mutate());
        }

        @Override public boolean onInterceptTouchEvent(android.view.MotionEvent e) { return cc.panelEditing(); }
    }

    // ------------------------------------------------------------------ media
    /** Keadaan media semasa (satu tinjauan sesi bagi setiap segar semula). */
    static final class Snap {
        CharSequence title = "", artist = "", app = "";
        String pkg;
        Bitmap art;
        android.graphics.drawable.Drawable appIcon;
        boolean playing, live, canSeek;
        long pos, dur;
    }

    interface Media {
        /** Sesi aktif, atau lagu terakhir (live=false) yang boleh disambung, atau null. */
        Snap snap();
        void prev();
        void toggle();
        void next();
        void seek(long ms);
        void open();
        /** Bilangan pemain yang aktif; lebih 1 = kad boleh dileret ke pemain lain. */
        int count();
        void select(int dir);
    }

    /** Pemain media gaya Android: seni album sebagai latar, nama app, bar kedudukan, kawalan. */
    static final class Player extends Tile {
        final Media m;
        private View body, scrim;
        private ImageView bg, art, play, appIc, prev, next;
        private TextView t1, t2, app, tPos, tDur;
        private android.widget.SeekBar bar;
        private LinearLayout head, seekRow, box, ctl;
        private boolean dragging;
        /** Baris yang ada isinya (nama app, bar kedudukan) dan susunan terakhir yang dipasang. */
        private boolean hasInfo, hasSeek;
        private long fitted;
        private Bitmap shown;
        private Boolean lastPlaying;
        private Ombak wave;
        private float swX, swY;
        private boolean swipe;

        Player(Cc cc, int w, int h, Media m) {
            super(cc, "media", w, h, 4);
            this.m = m;
            build();
        }

        @Override String label() { return getContext().getString(R.string.cc_t_media); }

        @Override void build() {
            removeAllViews();
            shown = null;
            wave = null;
            Context c = getContext();
            boolean tall = h >= 2;
            FrameLayout card = new FrameLayout(c);
            card.setClipToOutline(true);
            bg = new ImageView(c);
            bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
            card.addView(bg, new FrameLayout.LayoutParams(-1, -1));
            scrim = new View(c);
            scrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x8C000000, 0x66000000, 0xD9000000}));
            card.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

            box = new LinearLayout(c);
            box.setOrientation(tall ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
            box.setGravity(tall ? Gravity.NO_GRAVITY : Gravity.CENTER_VERTICAL);
            int p = dp(14);
            box.setPadding(p, dp(tall ? 12 : 8), p, dp(tall ? 8 : 8));
            card.addView(box, new FrameLayout.LayoutParams(-1, -1));

            art = new ImageView(c);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            art.setClipToOutline(true);
            GradientDrawable ab = new GradientDrawable();
            ab.setColor((Cc.FG & 0x00FFFFFF) | 0x1A000000);
            ab.setCornerRadius(dp(10));
            art.setBackground(ab);

            if (tall) {
                // kepala: ikon + nama app
                head = new LinearLayout(c);
                head.setGravity(Gravity.CENTER_VERTICAL);
                appIc = new ImageView(c);
                head.addView(appIc, new LinearLayout.LayoutParams(dp(16), dp(16)));
                app = text(c, "", 12, Cc.FG, false);
                LinearLayout.LayoutParams apl = new LinearLayout.LayoutParams(0, -2, 1);
                apl.leftMargin = dp(6);
                head.addView(app, apl);
                box.addView(head);
                View gap = new View(c);
                box.addView(gap, new LinearLayout.LayoutParams(-1, 0, 1));
                t1 = text(c, "", 15, Cc.FG, true);
                t2 = text(c, "", 12, Cc.DIM, false);
                box.addView(t1);
                box.addView(t2);
                // bar kedudukan dengan masa
                seekRow = new LinearLayout(c);
                seekRow.setGravity(Gravity.CENTER_VERTICAL);
                tPos = text(c, "", 10, Cc.DIM, false);
                tDur = text(c, "", 10, Cc.DIM, false);
                bar = new android.widget.SeekBar(c);
                bar.setPadding(dp(8), 0, dp(8), 0);
                bar.setMax(1000);
                if (Gaya.cur == Gaya.PIXEL) {
                    wave = new Ombak(getResources().getDisplayMetrics().density);
                    bar.setProgressDrawable(wave);
                    GradientDrawable th = new GradientDrawable();
                    th.setColor(0xFFFFFFFF);
                    th.setCornerRadius(dp(2));
                    th.setSize(dp(4), dp(20));
                    bar.setThumb(th);
                    bar.setThumbOffset(dp(2));
                    bar.setSplitTrack(false);
                }
                bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
                    long dur;
                    @Override public void onProgressChanged(android.widget.SeekBar s, int v, boolean user) {
                        if (user) tPos.setText(fmt(dur * v / 1000));
                    }
                    @Override public void onStartTrackingTouch(android.widget.SeekBar s) {
                        dragging = true;
                        Snap n = m.snap();
                        dur = n == null ? 0 : n.dur;
                    }
                    @Override public void onStopTrackingTouch(android.widget.SeekBar s) {
                        dragging = false;
                        if (dur > 0 && !cc.panelEditing()) cc.safe(() -> m.seek(dur * s.getProgress() / 1000));
                        cc.refreshSoon();
                    }
                });
                seekRow.addView(tPos);
                seekRow.addView(bar, new LinearLayout.LayoutParams(0, dp(28), 1));
                seekRow.addView(tDur);
                if (w < 3) { tPos.setVisibility(View.GONE); tDur.setVisibility(View.GONE); bar.setPadding(0, 0, 0, 0); }
                box.addView(seekRow, new LinearLayout.LayoutParams(-1, -2));
            } else {
                box.addView(art, new LinearLayout.LayoutParams(dp(40), dp(40)));
                LinearLayout txt = new LinearLayout(c);
                txt.setOrientation(LinearLayout.VERTICAL);
                t1 = text(c, "", 14, Cc.FG, true);
                t2 = text(c, "", 12, Cc.DIM, false);
                txt.addView(t1);
                txt.addView(t2);
                LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, -2, 1);
                tl.leftMargin = dp(12);
                box.addView(txt, tl);
            }

            ctl = new LinearLayout(c);
            ctl.setGravity(Gravity.CENTER);
            prev = ctlBtn(R.drawable.ic_m_prev, R.string.cc_prev, m::prev);
            play = ctlBtn(R.drawable.ic_m_play, R.string.cc_play, m::toggle);
            next = ctlBtn(R.drawable.ic_m_next, R.string.cc_next, m::next);
            if (tall) {
                int bs = dp(40);   // saiz sebenar ditetapkan oleh fit()
                for (View v : new View[]{prev, play, next}) ctl.addView(v, new LinearLayout.LayoutParams(bs, bs));
                box.addView(ctl, new LinearLayout.LayoutParams(-1, -2));
            } else {
                if (w >= 3) ctl.addView(prev, new LinearLayout.LayoutParams(dp(40), dp(40)));
                ctl.addView(play, new LinearLayout.LayoutParams(dp(40), dp(40)));
                ctl.addView(next, new LinearLayout.LayoutParams(dp(40), dp(40)));
                box.addView(ctl, new LinearLayout.LayoutParams(-2, -2));
            }
            card.setClickable(true);
            card.setOnClickListener(v -> { if (!cc.panelEditing()) cc.safe(m::open); });
            body = card;
            addView(card, new FrameLayout.LayoutParams(-1, -1));
            fitted = 0;
            refresh();
        }

        @Override protected void onMeasure(int ws, int hs) {
            fit(MeasureSpec.getSize(ws), MeasureSpec.getSize(hs));
            super.onMeasure(ws, hs);
        }

        private static int tall(View v) {
            v.measure(MeasureSpec.makeMeasureSpec(1 << 14, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            return v.getMeasuredHeight();
        }

        private static void size(View v, int w, int h, int side) {
            LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) v.getLayoutParams();
            if (p.width == w && p.height == h && p.leftMargin == side) return;
            p.width = w;
            p.height = h;
            p.leftMargin = p.rightMargin = side;
            v.setLayoutParams(p);
        }

        /**
         * Susun kandungan ikut saiz sebenar jubin. Butang kawalan sentiasa penuh; bila ruang kurang, yang
         * digugurkan dahulu ialah nama app, kemudian bar kedudukan, akhirnya nama artis. Ruang lebih
         * membesarkan butang. Tinggi teks diukur, jadi saiz fon sistem yang besar turut dikira.
         */
        private void fit(int pw, int ph) {
            if (box == null || ctl == null || pw <= 0 || ph <= 0) return;
            float fs = getResources().getConfiguration().fontScale;
            long key = ((((long) pw << 14) | ph) << 14 | (hasInfo ? 1 : 0) | (hasSeek ? 2 : 0) | (long) (fs * 100) << 2) + 1;
            if (key == fitted) return;
            fitted = key;
            boolean wide = w >= 3;
            if (h < 2) {
                // satu baris: seni album dan butang mengikut tinggi jubin
                int b = Math.max(dp(36), Math.min(dp(52), ph - dp(16)));
                size(art, b, b, 0);
                for (View v : new View[]{prev, play, next}) if (v.getParent() == ctl) size(v, b, b, 0);
                t2.setVisibility(tall(t1) + tall(t2) <= ph - dp(8) ? View.VISIBLE : View.GONE);
                return;
            }
            int side = dp(14), gm = dp(wide ? 16 : 4), names = tall(t1), sub = tall(t2), hd = Math.max(dp(16), tall(app));
            int maxW = (pw - side * 2 - gm * 2) / 3;
            for (int lv = 0; lv < 5; lv++) {
                boolean head = hasInfo && lv < 1, seek = hasSeek && lv < 3, artist = lv < 4;
                int top = dp(lv < 2 ? 12 : 6), bot = dp(lv < 2 ? 8 : 5), bh = seek ? dp(lv < 2 ? 28 : 20) : 0;
                int min = dp(lv < 2 ? 44 : 36);
                int left = ph - top - bot - (head ? hd : 0) - names - (artist ? sub : 0) - bh;
                if (left < min && lv < 4) continue;
                int b = Math.max(1, Math.min(Math.min(left, dp(wide ? 60 : 52)), maxW));
                box.setPadding(side, top, side, bot);
                this.head.setVisibility(head ? View.VISIBLE : View.GONE);
                seekRow.setVisibility(seek ? View.VISIBLE : View.GONE);
                t2.setVisibility(artist ? View.VISIBLE : View.GONE);
                if (seek && bar.getLayoutParams().height != bh) {
                    bar.getLayoutParams().height = bh;
                    bar.requestLayout();
                }
                size(prev, b, b, 0);
                size(play, b, b, gm);
                size(next, b, b, 0);
                return;
            }
        }

        /** Baris yang ada isinya sekarang; susunan dikira semula hanya bila ia berubah. */
        private void showRows(boolean info, boolean seek) {
            if (info == hasInfo && seek == hasSeek) return;
            hasInfo = info;
            hasSeek = seek;
            requestLayout();
        }

        /** Ujian (setprop log.tag.CusRomSusun DEBUG): butang mesti berada penuh dalam jubin dan tidak bertindih. */
        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            super.onLayout(changed, l, t, r, b);
            if (!android.util.Log.isLoggable("CusRomSusun", android.util.Log.DEBUG)) return;
            StringBuilder o = new StringBuilder("media " + w + "x" + h + " " + getWidth() + "x" + getHeight());
            boolean ok = true;
            int edge = 0;
            for (View v : new View[]{prev, play, next}) {
                if (v.getParent() == null) continue;
                android.graphics.Rect q = new android.graphics.Rect(0, 0, v.getWidth(), v.getHeight());
                offsetDescendantRectToMyCoords(v, q);
                ok &= q.left >= edge && q.top >= 0 && q.right <= getWidth() && q.bottom <= getHeight()
                        && q.width() >= dp(32) && q.height() >= dp(32);
                edge = q.right;
                o.append(' ').append(q.toShortString());
            }
            if (h >= 2) ok &= t1.getBottom() <= ctl.getTop() && ctl.getBottom() <= box.getHeight();
            android.util.Log.d("CusRomSusun", o + (ok ? " MUAT" : " TERPOTONG"));
        }

        @Override protected void onDetachedFromWindow() {
            if (wave != null) wave.play(false);
            super.onDetachedFromWindow();
        }

        /** Leret kiri/kanan: tukar antara pemain yang aktif (bar kedudukan kekal boleh diseret). */
        @Override public boolean onInterceptTouchEvent(android.view.MotionEvent e) {
            if (cc.panelEditing()) return false;
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    swX = e.getX();
                    swY = e.getY();
                    swipe = m.count() > 1;
                    if (swipe && bar != null && seekRow.getVisibility() == View.VISIBLE) {
                        android.graphics.Rect q = new android.graphics.Rect(0, 0, bar.getWidth(), bar.getHeight());
                        offsetDescendantRectToMyCoords(bar, q);
                        if (q.contains((int) swX, (int) swY)) swipe = false;
                    }
                    return false;
                case android.view.MotionEvent.ACTION_MOVE: {
                    float dx = e.getX() - swX;
                    if (!swipe || Math.abs(dx) < dp(14) || Math.abs(dx) < Math.abs(e.getY() - swY) * 1.4f) return false;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                }
                default:
                    return false;
            }
        }

        @Override public boolean onTouchEvent(android.view.MotionEvent e) {
            if (!swipe || body == null) return super.onTouchEvent(e);
            float dx = e.getX() - swX;
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_MOVE:
                    box.setTranslationX(dx * 0.7f);
                    box.setAlpha(Math.max(0.15f, 1f - Math.abs(dx) / Math.max(1, getWidth())));
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                    if (Math.abs(dx) > getWidth() * 0.18f) {
                        int dir = dx < 0 ? 1 : -1;
                        m.select(dir);
                        lastPlaying = null;
                        refresh();
                        box.setTranslationX(dir * getWidth() * 0.45f);
                    }
                    // terus ke bawah: kembali ke tempat dengan lantunan
                case android.view.MotionEvent.ACTION_CANCEL:
                    swipe = false;
                    box.animate().translationX(0f).alpha(1f).setDuration(420).setInterpolator(POP).start();
                    return true;
                default:
                    return true;
            }
        }

        static String fmt(long ms) {
            long s = Math.max(0, ms / 1000);
            return s >= 3600 ? String.format(java.util.Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                    : String.format(java.util.Locale.ROOT, "%d:%02d", s / 60, s % 60);
        }

        private ImageView ctlBtn(int res, int desc, Runnable r) {
            ImageView b = new ImageView(getContext());
            b.setImageResource(res);
            b.setScaleType(ImageView.ScaleType.CENTER);
            b.setContentDescription(getContext().getString(desc));
            b.setClickable(true);
            pressable(b, 0.82f);
            b.setOnClickListener(v -> {
                if (cc.panelEditing()) return;
                if (res == R.drawable.ic_m_prev) keys(b, "translationX", 300, 0, -dp(6), 0);
                else if (res == R.drawable.ic_m_next) keys(b, "translationX", 300, 0, dp(6), 0);
                cc.safe(r);
                cc.refreshSoon();
            });
            return b;
        }

        private void tint(int c, int dim) {
            for (ImageView b : new ImageView[]{prev, next}) b.setImageTintList(ColorStateList.valueOf(c));
            t1.setTextColor(c);
            t2.setTextColor(dim);
            if (app != null) { app.setTextColor(dim); tPos.setTextColor(dim); tDur.setTextColor(dim); }
            if (bar != null) {
                bar.setProgressTintList(ColorStateList.valueOf(c));
                bar.setThumbTintList(ColorStateList.valueOf(c));
                bar.setProgressBackgroundTintList(ColorStateList.valueOf((c & 0x00FFFFFF) | 0x40000000));
            }
            boolean tall = h >= 2;
            if (tall) {
                // butang main: bulatan penuh warna tema
                GradientDrawable pg = new GradientDrawable();
                pg.setColor(Gaya.fill());
                // Pixel: segi bucu bulat semasa bermain, bulatan bila dijeda
                pg.setCornerRadius(Gaya.cur == Gaya.PIXEL && Boolean.TRUE.equals(lastPlaying) ? dp(15) : dp(60));
                play.setBackground(pg);
                play.setImageTintList(ColorStateList.valueOf(Gaya.cur == Gaya.PIXEL ? Cc.ON_FG : Cc.ON == Gaya.fill() ? Cc.ON_FG : 0xFF1B1C22));
            } else {
                play.setBackground(null);
                play.setImageTintList(ColorStateList.valueOf(c));
            }
        }

        @Override void refresh() {
            if (body == null) return;
            paint(body, Cc.OFF, radius());
            Snap n;
            try { n = m.snap(); } catch (Throwable t) { n = null; }
            boolean tall = h >= 2;
            Bitmap b = n == null ? null : n.art;
            boolean onArt = b != null;
            if (b != shown) {
                boolean swap = shown != null && b != null && isShown();
                shown = b;
                if (swap) {
                    // lagu bertukar: seni album pudar masuk
                    View target = tall ? bg : art;
                    target.setAlpha(0f);
                    target.animate().alpha(1f).setDuration(420).setInterpolator(EASE).start();
                }
                if (tall) {
                    bg.setImageBitmap(b);
                } else if (b != null) {
                    art.setImageTintList(null);
                    art.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    art.setImageBitmap(b);
                }
            }
            if (!tall) {
                bg.setImageDrawable(null);
                onArt = false;
                if (b == null) {
                    art.setImageResource(R.drawable.ic_m_music);
                    art.setImageTintList(ColorStateList.valueOf(Cc.DIM));
                    art.setScaleType(ImageView.ScaleType.CENTER);
                }
            }
            scrim.setVisibility(onArt ? View.VISIBLE : View.GONE);
            // halaman media penuh tanpa seni album: lambang muzik mengisi ruang kosong
            boolean blank = tall && b == null && getHeight() > dp(300);
            if (blank) {
                android.graphics.drawable.Drawable d = getContext().getDrawable(R.drawable.ic_m_music).mutate();
                d.setTint(Cc.DIM);
                bg.setImageDrawable(new android.graphics.drawable.InsetDrawable(d, 0) {
                    @Override public int getIntrinsicWidth() { return dp(72); }
                    @Override public int getIntrinsicHeight() { return dp(72); }
                });
            }
            bg.setScaleType(blank ? ImageView.ScaleType.CENTER : ImageView.ScaleType.CENTER_CROP);
            bg.setVisibility(onArt || blank ? View.VISIBLE : View.GONE);
            if (wave != null) wave.play(n != null && n.live && n.playing);
            if (n == null) {
                tint(onArt ? 0xFFFFFFFF : Cc.FG, onArt ? 0xCCFFFFFF : Cc.DIM);
                t1.setText(R.string.cc_no_media);
                t2.setText("");
                play.setImageResource(R.drawable.ic_m_play);
                showRows(false, false);
                return;
            }
            if (isShown() && !android.text.TextUtils.equals(t1.getText(), n.title)) {
                for (View v : new View[]{t1, t2}) {
                    v.setAlpha(0f);
                    v.setTranslationY(dp(6));
                    v.animate().alpha(1f).translationY(0f).setDuration(320).setInterpolator(EASE).start();
                }
            }
            t1.setText(n.title);
            t2.setText(n.live ? n.artist : getContext().getString(R.string.cc_media_resume, n.artist));
            if (lastPlaying != null && lastPlaying != n.playing && isShown()) {
                // main <-> jeda: ikon berpusing kecil dan timbul
                play.setRotation(n.playing ? -90f : 90f);
                play.setScaleX(0.6f);
                play.setScaleY(0.6f);
                play.animate().rotation(0f).scaleX(1f).scaleY(1f).setDuration(360).setInterpolator(SPRING).start();
            }
            lastPlaying = n.playing;
            tint(onArt ? 0xFFFFFFFF : Cc.FG, onArt ? 0xCCFFFFFF : Cc.DIM);
            play.setImageResource(n.playing ? R.drawable.ic_m_pause : R.drawable.ic_m_play);
            if (head != null) {
                app.setText(n.app);
                appIc.setImageDrawable(n.appIcon);
                boolean seek = n.live && n.dur > 0;
                showRows(true, seek);
                bar.setEnabled(n.canSeek);
                if (seek && !dragging) {
                    long pos = Math.min(n.pos, n.dur);
                    bar.setProgress((int) (pos * 1000 / n.dur));
                    tPos.setText(fmt(pos));
                    tDur.setText(fmt(n.dur));
                }
            }
        }
    }
}
