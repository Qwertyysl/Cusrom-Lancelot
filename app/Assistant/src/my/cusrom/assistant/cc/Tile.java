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

    void paint(View v, int color, float rad) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(rad);
        v.setBackground(v.isClickable() ? new RippleDrawable(ColorStateList.valueOf(Cc.RIPPLE), g, null) : g);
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
        title.setSingleLine(false);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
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
            box.setClickable(true);
            box.setOnClickListener(v -> {
                if (cc.panelEditing()) return;
                cc.safe(spec::click);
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
            boolean on;
            try { on = spec.on(); } catch (Throwable t) { on = false; }
            int busy = 0;
            try { busy = spec.busy(); } catch (Throwable ignored) { }
            int fg = on ? Cc.ON_FG : Cc.FG;
            paint(body, on ? Cc.ON : Cc.OFF, radius());
            ic.setImageTintList(ColorStateList.valueOf(fg));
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
            body.setStateDescription(getContext().getString(on ? R.string.state_on : R.string.state_off));
        }
    }

    // ------------------------------------------------------------------ kumpulan sambungan
    static final class Group extends Tile {
        final int[] icons, labels;
        final Spec[] specs;
        private final View[] btn = new View[4];
        private final ImageView[] ics = new ImageView[4];
        private View body;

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
                b.setOnClickListener(v -> {
                    if (cc.panelEditing()) return;
                    cc.safe(specs[k]::click);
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
                boolean on;
                try { on = specs[i].on(); } catch (Throwable t) { on = false; }
                GradientDrawable d = new GradientDrawable();
                d.setShape(GradientDrawable.OVAL);
                d.setColor(on ? Cc.ON : (Cc.FG & 0x00FFFFFF) | 0x1F000000);
                btn[i].setBackground(new RippleDrawable(ColorStateList.valueOf(Cc.RIPPLE), d, null));
                ics[i].setImageTintList(ColorStateList.valueOf(on ? Cc.ON_FG : Cc.FG));
                btn[i].setStateDescription(getContext().getString(on ? R.string.state_on : R.string.state_off));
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
    interface Media {
        CharSequence title();
        CharSequence artist();
        Bitmap art();
        boolean playing();
        boolean present();
        void prev();
        void toggle();
        void next();
        void open();
    }

    static final class Player extends Tile {
        final Media m;
        private View body;
        private ImageView art, play;
        private TextView t1, t2;

        Player(Cc cc, int w, int h, Media m) {
            super(cc, "media", w, h, 4);
            this.m = m;
            build();
        }

        @Override String label() { return getContext().getString(R.string.cc_t_media); }

        @Override void build() {
            removeAllViews();
            Context c = getContext();
            boolean tall = h >= 2;
            boolean big = tall && w >= 3;   // kad besar: seni album besar di kiri, kawalan di kanan
            LinearLayout box = new LinearLayout(c);
            box.setOrientation(tall && !big ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
            box.setGravity(tall && !big ? Gravity.NO_GRAVITY : Gravity.CENTER_VERTICAL);
            int p = dp(14);
            box.setPadding(p, p, p, p);
            art = big ? new ImageView(c) {
                @Override protected void onMeasure(int ws, int hs) {
                    int side = MeasureSpec.getSize(hs);   // segi empat: lebar ikut tinggi kad
                    setMeasuredDimension(side, side);
                }
            } : new ImageView(c);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            art.setClipToOutline(true);
            GradientDrawable ab = new GradientDrawable();
            ab.setColor((Cc.FG & 0x00FFFFFF) | 0x1A000000);
            ab.setCornerRadius(dp(big ? 20 : 10));
            art.setBackground(ab);
            LinearLayout.LayoutParams al = big ? new LinearLayout.LayoutParams(-2, -1)
                    : new LinearLayout.LayoutParams(dp(tall ? 44 : 40), dp(tall ? 44 : 40));
            box.addView(art, al);
            LinearLayout right = big ? new LinearLayout(c) : box;
            if (big) {
                right.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(0, -1, 1);
                rl.leftMargin = dp(14);
                box.addView(right, rl);
            }
            LinearLayout txt = new LinearLayout(c);
            txt.setOrientation(LinearLayout.VERTICAL);
            t1 = text(c, "", big ? 16 : 14, Cc.FG, true);
            t2 = text(c, "", big ? 13 : 12, Cc.DIM, false);
            if (big) {
                t1.setSingleLine(false);
                t1.setMaxLines(2);
                t1.setEllipsize(TextUtils.TruncateAt.END);
            }
            txt.addView(t1);
            txt.addView(t2);
            LinearLayout.LayoutParams tl;
            if (big) {
                tl = new LinearLayout.LayoutParams(-1, 0, 1);
                txt.setGravity(Gravity.TOP);
            } else if (tall) {
                tl = new LinearLayout.LayoutParams(-1, 0, 1);
                txt.setGravity(Gravity.BOTTOM);
                tl.bottomMargin = dp(4);
            } else {
                tl = new LinearLayout.LayoutParams(0, -2, 1);
                tl.leftMargin = dp(12);
            }
            right.addView(txt, tl);
            LinearLayout ctl = new LinearLayout(c);
            ctl.setGravity(Gravity.CENTER_VERTICAL);
            if (tall) ctl.setWeightSum(3);
            ImageView prev = ctlBtn(R.drawable.ic_m_prev, R.string.cc_prev, m::prev);
            play = ctlBtn(R.drawable.ic_m_play, R.string.cc_play, m::toggle);
            ImageView next = ctlBtn(R.drawable.ic_m_next, R.string.cc_next, m::next);
            for (ImageView b : new ImageView[]{prev, play, next}) {
                LinearLayout.LayoutParams bl = tall ? new LinearLayout.LayoutParams(0, dp(44), 1) : new LinearLayout.LayoutParams(dp(40), dp(40));
                ctl.addView(b, bl);
            }
            right.addView(ctl, new LinearLayout.LayoutParams(tall ? -1 : -2, -2));
            box.setClickable(true);
            box.setOnClickListener(v -> { if (!cc.panelEditing()) cc.safe(m::open); });
            body = box;
            addView(box, new FrameLayout.LayoutParams(-1, -1));
            refresh();
        }

        private ImageView ctlBtn(int res, int desc, Runnable r) {
            ImageView b = new ImageView(getContext());
            b.setImageResource(res);
            b.setImageTintList(ColorStateList.valueOf(Cc.FG));
            b.setScaleType(ImageView.ScaleType.CENTER);
            b.setContentDescription(getContext().getString(desc));
            b.setClickable(true);
            b.setOnClickListener(v -> {
                if (cc.panelEditing()) return;
                cc.safe(r);
                cc.refreshSoon();
            });
            return b;
        }

        @Override void refresh() {
            if (body == null) return;
            paint(body, Cc.OFF, radius());
            boolean has;
            try { has = m.present(); } catch (Throwable t) { has = false; }
            if (!has) {
                t1.setText(R.string.cc_no_media);
                t2.setText("");
                art.setImageResource(R.drawable.ic_m_music);
                art.setImageTintList(ColorStateList.valueOf(Cc.DIM));
                art.setScaleType(ImageView.ScaleType.CENTER);
                play.setImageResource(R.drawable.ic_m_play);
                return;
            }
            t1.setText(m.title());
            t2.setText(m.artist());
            Bitmap b = m.art();
            if (b != null) {
                art.setImageTintList(null);
                art.setScaleType(ImageView.ScaleType.CENTER_CROP);
                art.setImageBitmap(b);
            } else {
                art.setImageResource(R.drawable.ic_m_music);
                art.setImageTintList(ColorStateList.valueOf(Cc.DIM));
                art.setScaleType(ImageView.ScaleType.CENTER);
            }
            play.setImageResource(m.playing() ? R.drawable.ic_m_pause : R.drawable.ic_m_play);
        }
    }
}
