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
        GradientDrawable g = Glass.shape();
        g.setColor(color);
        g.setCornerRadius(rad);
        v.setBackground(v.isClickable() ? new RippleDrawable(ColorStateList.valueOf(Cc.RIPPLE), g, my.cusrom.glass.GlassKit.mask(g)) : g);
        return g;
    }

    // ------------------------------------------------------------------ animasi
    // Gelangsar (volum, kecerahan) tidak memakai mana-mana animasi di bawah.
    static final android.view.animation.Interpolator EASE =
            new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f);
    static final android.view.animation.Interpolator SPRING =
            new android.view.animation.OvershootInterpolator(2.6f);

    /** Badan jubin membesar (to > 1) atau mengecil sedikit semasa disentuh dan melantun bila dilepaskan. */
    void pressable(View v, float to) {
        v.setOnTouchListener((x, e) -> {
            if (cc.panelEditing()) return false;
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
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

    /** Jubin masuk baris demi baris ketika panel dibuka: timbul dari kecil dengan sedikit lantunan. */
    void enter(long delay) {
        setAlpha(0f);
        setScaleX(0.82f);
        setScaleY(0.82f);
        setTranslationY(-dp(22));
        animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                .setStartDelay(delay).setDuration(460).setInterpolator(POP).start();
    }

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
        private int shownBg, shownFg;
        private android.animation.ValueAnimator fade;

        Toggle(Cc cc, String id, int w, int h, int iconRes, int labelRes, Spec spec) {
            super(cc, id, w, h, 1);
            this.iconRes = iconRes;
            this.labelRes = labelRes;
            this.spec = spec;
            build();
        }

        @Override String label() { return getContext().getString(labelRes); }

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
            shownBg = 0;
            box.setClickable(true);
            pressable(box, 1.07f);
            box.setOnClickListener(v -> {
                if (cc.panelEditing()) return;
                if (!usable(spec)) { refresh(); return; }   // sama seperti jubin sistem: tidak tersedia
                boolean was;
                try { was = spec.on(); } catch (Throwable t) { was = false; }
                kick(id, ic, !was);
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
            int fg = on ? Cc.ON_FG : Cc.FG;
            int bgc = on ? Cc.ON : Cc.OFF;
            if (fade != null) fade.cancel();
            if (shownBg != 0 && shownBg != bgc && isShown()) {
                // hidup <-> mati: warna latar dan ikon beralih lembut
                GradientDrawable g = paint(body, shownBg, radius());
                final int fromBg = shownBg, fromFg = shownFg, toFg = fg;
                fade = android.animation.ValueAnimator.ofFloat(0f, 1f);
                fade.setDuration(260);
                fade.setInterpolator(EASE);
                android.animation.ArgbEvaluator ev = new android.animation.ArgbEvaluator();
                fade.addUpdateListener(a -> {
                    float f = (float) a.getAnimatedValue();
                    g.setColor((int) ev.evaluate(f, fromBg, bgc));
                    ic.setImageTintList(ColorStateList.valueOf((int) ev.evaluate(f, fromFg, toFg)));
                });
                fade.start();
            } else {
                paint(body, bgc, radius());
                ic.setImageTintList(ColorStateList.valueOf(fg));
            }
            shownBg = bgc;
            shownFg = fg;
            ring.set(busy != 0, fg);
            if (t1 != null) {
                t1.setTextColor(fg);
                String s;
                if (busy != 0) s = getContext().getString(busy > 0 ? R.string.cc_turning_on : R.string.cc_turning_off);
                else try { s = spec.sub(on); } catch (Throwable t) { s = null; }
                t2.setText(s != null ? s : getContext().getString(on ? R.string.state_on : R.string.state_off));
                t2.setTextColor(on ? (Cc.ON_FG & 0x00FFFFFF) | 0xB3000000 : Cc.DIM);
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
        private View body;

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
            int size = dp(56);
            for (int i = 0; i < 4; i++) {
                FrameLayout b = new FrameLayout(c);
                ImageView iv = new ImageView(c);
                iv.setImageResource(icons[i]);
                b.addView(iv, new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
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
            box.addView(g, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
            int p = dp(8);
            box.setPadding(p, p, p, p);
            body = box;
            addView(box, new FrameLayout.LayoutParams(-1, -1));
            refresh();
        }

        @Override void refresh() {
            if (body == null) return;
            paint(body, Cc.OFF, radius());
            for (int i = 0; i < 4; i++) {
                boolean ok = usable(specs[i]);
                boolean on;
                try { on = ok && specs[i].on(); } catch (Throwable t) { on = false; }
                btn[i].setAlpha(ok ? 1f : 0.4f);
                GradientDrawable d = new GradientDrawable();
                d.setShape(GradientDrawable.OVAL);
                d.setColor(on ? Cc.ON : (Cc.FG & 0x00FFFFFF) | 0x1F000000);
                btn[i].setBackground(new RippleDrawable(ColorStateList.valueOf(Cc.RIPPLE), d, my.cusrom.glass.GlassKit.mask(d)));
                ics[i].setImageTintList(ColorStateList.valueOf(on ? Cc.ON_FG : Cc.FG));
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
        /** 0 = penuh; 1 = tanpa kepala; 2 = rapat; 3 = tajuk dan kawalan sahaja (jubin rendah, cth landskap). */
        private int tight;
        private Bitmap shown;
        private Boolean lastPlaying;
        private int fg = Cc.FG;

        Player(Cc cc, int w, int h, Media m) {
            super(cc, "media", w, h, 4);
            this.m = m;
            build();
        }

        @Override String label() { return getContext().getString(R.string.cc_t_media); }

        @Override void build() {
            removeAllViews();
            shown = null;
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
                boolean wide = w >= 3;
                int bs = dp(wide ? 48 : 40), gm = dp(wide ? 16 : 4);
                ctl.addView(prev, new LinearLayout.LayoutParams(bs, dp(44)));
                LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(bs, bs);
                pl.leftMargin = gm;
                pl.rightMargin = gm;
                ctl.addView(play, pl);
                ctl.addView(next, new LinearLayout.LayoutParams(bs, dp(44)));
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
            if (getHeight() > 0) tight = tightFor(getHeight());
            applyTight();
            refresh();
        }

        @Override protected void onSizeChanged(int nw, int nh, int ow, int oh) {
            super.onSizeChanged(nw, nh, ow, oh);
            int t = tightFor(nh);
            if (t != tight) {
                tight = t;
                post(() -> { applyTight(); refresh(); });
            }
        }

        /** Tahap padat ikut tinggi sebenar jubin; susunan penuh perlu kira-kira 150dp. */
        private int tightFor(int px) {
            if (h < 2 || px <= 0) return 0;
            float d = px / getResources().getDisplayMetrics().density;
            return d >= 150 ? 0 : d >= 128 ? 1 : d >= 106 ? 2 : 3;
        }

        private void applyTight() {
            if (h < 2 || box == null || ctl == null) return;
            int p = dp(14);
            box.setPadding(p, dp(tight >= 2 ? 6 : 12), p, dp(tight >= 2 ? 4 : 8));
            boolean wide = w >= 3;
            int bs = dp(tight >= 2 ? 36 : wide ? 48 : 40), side = dp(tight >= 2 ? 36 : 44);
            int gm = dp(wide ? 16 : 4);
            prev.setLayoutParams(new LinearLayout.LayoutParams(bs, side));
            LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(bs, bs);
            pl.leftMargin = gm;
            pl.rightMargin = gm;
            play.setLayoutParams(pl);
            next.setLayoutParams(new LinearLayout.LayoutParams(bs, side));
            if (bar != null) {
                LinearLayout.LayoutParams bl = (LinearLayout.LayoutParams) bar.getLayoutParams();
                bl.height = dp(tight >= 2 ? 20 : 28);
                bar.setLayoutParams(bl);
            }
        }

        /** Keterlihatan kepala dan bar ikut tahap padat; yang disembunyi tidak ambil ruang. */
        private void showRows(boolean info, boolean seek) {
            if (head == null) return;
            head.setVisibility(tight >= 1 ? View.GONE : info ? View.VISIBLE : View.INVISIBLE);
            seekRow.setVisibility(seek && tight < 3 ? View.VISIBLE : tight >= 2 ? View.GONE : View.INVISIBLE);
            t2.setVisibility(tight >= 3 ? View.GONE : View.VISIBLE);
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
                pg.setShape(GradientDrawable.OVAL);
                pg.setColor(Cc.ON);
                play.setBackground(pg);
                play.setImageTintList(ColorStateList.valueOf(Cc.ON_FG));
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
            bg.setVisibility(onArt ? View.VISIBLE : View.GONE);
            tint(onArt ? 0xFFFFFFFF : Cc.FG, onArt ? 0xCCFFFFFF : Cc.DIM);
            if (n == null) {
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
