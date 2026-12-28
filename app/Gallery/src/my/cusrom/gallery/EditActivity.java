package my.cusrom.gallery;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Editor foto: potong, pelarasan, penapis dan lukis. Warna dikira oleh Rust pada pratonton, dan sekali lagi pada saiz penuh semasa simpan. */
public class EditActivity extends Tool {
    private static final int CROP = 0, ADJUST = 1, FILTER = 2, DRAW = 3;
    private static final int[] NAMES = {R.string.a_exposure, R.string.a_contrast, R.string.a_highlights, R.string.a_shadows, R.string.a_warmth, R.string.a_tint,
            R.string.a_saturation, R.string.a_vibrance, R.string.a_sharp, R.string.a_fade, R.string.a_grain, 0, 0, R.string.a_vignette};
    private static final int[] ORDER = {0, 1, 2, 3, 6, 7, 4, 5, 8, 13, 9, 10};
    /** Susunan sama dengan LOOKS dalam edit.rs. */
    private static final int[] LOOKS = {R.string.f_none, R.string.f_vivid, R.string.f_warm, R.string.f_cool, R.string.f_film, R.string.f_fade, R.string.f_dusk,
            R.string.f_forest, R.string.f_rose, R.string.f_mono, R.string.f_noir, R.string.f_sepia};
    private static final int[] INKS = {0xFFFFFFFF, 0xFF000000, 0xFFFF3B30, 0xFFFF9500, 0xFFFFD60A, 0xFF34C759, 0xFF0A84FF, 0xFFBF5AF2};

    private Media.Item it;
    private EditView view;
    private Bitmap raw;
    private final Bitmap[] buf = new Bitmap[3];
    private int turn, tab = ADJUST, param;
    private final int[] size = new int[2];
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private final AtomicInteger seq = new AtomicInteger();
    private final ArrayDeque<Edit> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private Edit last = new Edit();
    private ImageView bUndo, bRedo;
    private Bitmap[] looks;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Uri d = getIntent().getData();
        if (d == null) { finish(); return; }
        view = new EditView(this, this::commit);
        view.setContentDescription(getString(R.string.edit));
        stage.addView(view);
        List<Media.Item> l = Media.around(this, d);
        it = Media.foreign(this, d, getIntent().getType());
        if (l != null) for (Media.Item i : l) if (i.uri.equals(d) || String.valueOf(i.id).equals(d.getLastPathSegment())) it = i;
        if (!Rs.OK) tab = CROP;
        fillTop();
        fillTabs();
        busy(R.string.opening, -1);
        work.execute(() -> {
            try {
                Bitmap r = Store.decode(this, d, 1_300_000, size);
                for (int i = 0; i < 3; i++) buf[i] = r.copy(Bitmap.Config.ARGB_8888, true);
                ui.post(() -> {
                    if (isDestroyed()) return;
                    raw = r;
                    view.image(buf[0], raw, size[0], size[1]);
                    busy(0, 0);
                    fillPanel();
                });
                thumbs(r);
            } catch (Throwable e) {
                Log.w(Media.TAG, "editor", e);
                ui.post(() -> { u.toast(R.string.cannot_open); finish(); });
            }
        });
    }

    @Override protected void onDestroy() { work.shutdown(); super.onDestroy(); }
    @Override protected boolean dirty() { return raw != null && view.e.touched(); }

    private void thumbs(Bitmap r) {
        if (!Rs.OK) return;
        int s = u.dp(64), m = Math.min(r.getWidth(), r.getHeight());
        Bitmap sq = Bitmap.createScaledBitmap(Bitmap.createBitmap(r, (r.getWidth() - m) / 2, (r.getHeight() - m) / 2, m, m), s, s, true);
        Bitmap[] o = new Bitmap[LOOKS.length];
        for (int i = 0; i < o.length; i++) {
            o[i] = sq.copy(Bitmap.Config.ARGB_8888, true);
            float[] v = new float[14];
            v[Edit.LOOK] = i;
            v[Edit.AMOUNT] = 1;
            Rs.edit(o[i], v);
        }
        ui.post(() -> { looks = o; if (tab == FILTER && raw != null) fillPanel(); });
    }

    // ------------------------------------------------------------------ keadaan
    private void commit() {
        if (last.same(view.e)) return;
        undo.push(last);
        redo.clear();
        last = view.e.copy();
        buttons();
    }

    private void step(ArrayDeque<Edit> from, ArrayDeque<Edit> to) {
        if (from.isEmpty()) return;
        to.push(last);
        last = from.pop();
        view.e = last.copy();
        color();
        view.invalidate();
        fillPanel();
        buttons();
    }

    private void buttons() {
        bUndo.setAlpha(undo.isEmpty() ? 0.35f : 1);
        bRedo.setAlpha(redo.isEmpty() ? 0.35f : 1);
        bUndo.setEnabled(!undo.isEmpty());
        bRedo.setEnabled(!redo.isEmpty());
    }

    /** Pratonton warna: hanya permintaan terbaharu dikira. */
    private void color() {
        final int me = seq.incrementAndGet();
        final float[] v = view.e.engine();
        final boolean any = view.e.color();
        work.execute(() -> {
            if (me != seq.get() || raw == null) return;
            Bitmap o = buf[turn = (turn + 1) % 3];
            new Canvas(o).drawBitmap(raw, 0, 0, null);
            if (any && Rs.OK) Rs.edit(o, v);
            ui.post(() -> view.image(o, raw, size[0], size[1]));
        });
    }

    // ------------------------------------------------------------------ UI
    @Override protected void fillTop() {
        top.addView(u.icon(R.drawable.ic_close, R.string.cancel, v -> leave()));
        top.addView(space());
        bUndo = u.icon(R.drawable.ic_undo, R.string.undo, v -> step(undo, redo));
        bRedo = u.icon(R.drawable.ic_redo, R.string.redo, v -> step(redo, undo));
        top.addView(bUndo);
        top.addView(bRedo);
        top.addView(save(v -> store()));
        buttons();
    }

    private void fillTabs() {
        tabs.removeAllViews();
        int[][] t = {{R.drawable.ic_crop, R.string.crop, CROP}, {R.drawable.ic_adjust, R.string.adjust, ADJUST}, {R.drawable.ic_filter, R.string.filters, FILTER}, {R.drawable.ic_draw, R.string.draw, DRAW}};
        for (int[] i : t) {
            if (!Rs.OK && (i[2] == ADJUST || i[2] == FILTER)) continue;
            LinearLayout b = u.tool(i[0], i[1], v -> { tab = i[2]; fillTabs(); fillPanel(); });
            b.setMinimumWidth(u.dp(72));
            if (tab == i[2]) { u.tint(b, u.accent); b.setSelected(true); }
            tabs.addView(b);
        }
    }

    private void fillPanel() {
        panel.removeAllViews();
        if (raw == null) return;
        view.mode(tab == CROP ? EditView.CROP : tab == DRAW ? EditView.DRAW : EditView.LOOK);
        LinearLayout c = column();
        panel.addView(c);
        switch (tab) {
            case CROP -> crop(c);
            case ADJUST -> adjust(c);
            case FILTER -> filters(c);
            default -> ink(c);
        }
    }

    private int ratioAt;

    private void crop(LinearLayout c) {
        c.addView(slider(R.string.straighten, -30, 30, view.e.tilt, "°", (v, end) -> { view.e.tilt = v; view.invalidate(); if (end) commit(); }));
        LinearLayout r = strip(c);
        r.addView(u.icon(R.drawable.ic_rotate, R.string.rotate, v -> {
            Edit e = view.e;
            e.quarter = (e.quarter + 1) % 4;
            if (e.flip) e.quarter = (e.quarter + 2) % 4;
            e.crop.set(1 - e.crop.bottom, e.crop.left, 1 - e.crop.top, e.crop.right);
            ratioAt = 0;
            view.ratio(0);
            commit();
            fillPanel();
        }));
        r.addView(u.icon(R.drawable.ic_flip, R.string.flip, v -> {
            Edit e = view.e;
            e.flip = !e.flip;
            e.tilt = -e.tilt;
            e.crop.set(1 - e.crop.right, e.crop.top, 1 - e.crop.left, e.crop.bottom);
            view.invalidate();
            commit();
            fillPanel();
        }));
        float own = (float) view.e.fw(size[0], size[1]) / view.e.fh(size[0], size[1]);
        String[] n = {getString(R.string.free), getString(R.string.original), "1:1", "4:5", "3:4", "4:3", "9:16", "16:9"};
        float[] k = {0, own, 1, 0.8f, 0.75f, 4 / 3f, 9 / 16f, 16 / 9f};
        for (int i = 0; i < n.length; i++) {
            final int at = i;
            r.addView(u.pill(n[i], ratioAt == i, v -> { ratioAt = at; view.ratio(k[at]); fillPanel(); }), gap(this));
        }
    }

    private void adjust(LinearLayout c) {
        boolean plus = param >= 8;
        c.addView(slider(NAMES[param], plus && param != Edit.VIGNETTE ? 0 : -1, 1, view.e.v[param], "", (v, end) -> {
            view.e.v[param] = v;
            if (param == Edit.VIGNETTE) view.invalidate(); else color();
            if (end) { commit(); fillPanel(); }
        }));
        LinearLayout r = strip(c);
        for (int i : ORDER) {
            boolean set = view.e.v[i] != 0;
            r.addView(u.pill(getString(NAMES[i]) + (set ? " •" : ""), param == i, v -> { param = i; int x = ((View) r.getParent()).getScrollX(); fillPanel(); keep(x); }), gap(this));
        }
    }

    /** Jalur kekal pada tempatnya selepas panel dibina semula. */
    private void keep(int x) {
        LinearLayout c = (LinearLayout) panel.getChildAt(0);
        View h = c.getChildAt(c.getChildCount() - 1);
        h.post(() -> h.scrollTo(x, 0));
    }

    private void filters(LinearLayout c) {
        int on = Math.round(view.e.v[Edit.LOOK]);
        if (on != 0) c.addView(slider(R.string.strength, 0, 1, view.e.v[Edit.AMOUNT], "%", (v, end) -> { view.e.v[Edit.AMOUNT] = v; color(); if (end) commit(); }));
        LinearLayout r = strip(c);
        for (int i = 0; i < LOOKS.length; i++) {
            final int at = i;
            LinearLayout b = new LinearLayout(this);
            b.setOrientation(LinearLayout.VERTICAL);
            b.setGravity(Gravity.CENTER_HORIZONTAL);
            b.setPadding(u.dp(5), u.dp(4), u.dp(5), u.dp(2));
            ImageView p = new ImageView(this);
            if (looks != null) p.setImageBitmap(looks[i]);
            p.setOutlineProvider(new ViewOutlineProvider() { @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), u.dp(14)); } });
            p.setClipToOutline(true);
            b.addView(p, new LinearLayout.LayoutParams(u.dp(64), u.dp(64)));
            TextView t = u.label(getString(LOOKS[i]), 12, on == i ? u.accent : u.text, on == i);
            t.setPadding(0, u.dp(4), 0, u.dp(2));
            b.addView(t);
            b.setContentDescription(getString(LOOKS[i]));
            b.setSelected(on == i);
            b.setOnClickListener(v -> {
                view.e.v[Edit.LOOK] = at;
                view.e.v[Edit.AMOUNT] = 1;
                color();
                commit();
                int x = ((View) r.getParent()).getScrollX();
                fillPanel();
                keep(x);
            });
            r.addView(b);
        }
    }

    private void ink(LinearLayout c) {
        c.addView(slider(R.string.thickness, 0.002f, 0.06f, view.width, "", (v, end) -> view.width = v));
        LinearLayout r = strip(c);
        for (int k : INKS) {
            View d = new View(this);
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            g.setColor(k);
            boolean on = (view.color | 0xFF000000) == k;
            g.setStroke(u.dp(on ? 3 : 1), on ? u.accent : 0x66FFFFFF);
            d.setBackground(g);
            d.setContentDescription(String.format(java.util.Locale.ROOT, "#%06X", k & 0xFFFFFF));
            d.setOnClickListener(v -> { view.color = k & 0xFFFFFF | view.color & 0xFF000000; fillPanel(); });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(u.dp(34), u.dp(34));
            p.setMargins(u.dp(6), u.dp(6), u.dp(6), u.dp(6));
            r.addView(d, p);
        }
        boolean pen = view.color >>> 24 == 255;
        r.addView(u.pill(getString(R.string.pen), pen, v -> { view.color |= 0xFF000000; fillPanel(); }), gap(this));
        r.addView(u.pill(getString(R.string.marker), !pen, v -> { view.color = view.color & 0xFFFFFF | 0x70000000; fillPanel(); }), gap(this));
    }

    private void store() {
        if (!dirty()) { finish(); return; }
        busy(R.string.saving, -1);
        final Edit e = view.e.copy();
        work.execute(() -> {
            Uri r = null;
            try {
                long t = System.currentTimeMillis();
                Bitmap out = e.render(Store.decode(this, it.uri, Store.MAX));
                long t1 = System.currentTimeMillis();
                boolean png = it.mime.endsWith("png");
                r = Store.image(this, out, Store.base(it.name) + "_edit", png, png ? 100 : 95, it);
                Log.i(Media.TAG, "edit " + out.getWidth() + "x" + out.getHeight() + " kira " + (t1 - t) + " ms, simpan " + (System.currentTimeMillis() - t1) + " ms");
                out.recycle();
            } catch (Throwable x) { Log.w(Media.TAG, "simpan edit", x); }
            final Uri u0 = r;
            ui.post(() -> {
                busy(0, 0);
                u.toast(u0 != null ? R.string.saved : R.string.not_saved);
                if (u0 == null) return;
                setResult(RESULT_OK, new Intent().setData(u0));
                finish();
            });
        });
    }
}
