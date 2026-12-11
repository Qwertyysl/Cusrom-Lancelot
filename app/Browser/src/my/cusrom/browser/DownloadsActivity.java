package my.cusrom.browser;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.util.List;

/** Senarai muat turun: kelajuan biasa + boost (oren), bahagian sambungan, tetapan booster. */
public final class DownloadsActivity extends Activity {
    private Pal p;
    private LinearLayout list;
    private final Runnable refresh = this::render;
    private TextView clearBtn;
    private DlService.Item pendingDelete;
    private static final int RQ_DELETE = 7;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        DlService.load(this);
        build();
    }

    private void build() {
        p = Pal.of(this);
        getWindow().setStatusBarColor(p.bg);
        getWindow().setNavigationBarColor(p.bg);
        getWindow().getDecorView().setSystemUiVisibility(p.dark ? 0
                : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(p.bg);
        root.setFitsSystemWindows(true);
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Pal.dp(this, 6), 0, Pal.dp(this, 16), 0);
        android.widget.ImageView back = p.icon(this, R.drawable.ic_back, p.on, 48);
        back.setBackground(p.press(this, 0, 24));
        back.setOnClickListener(v -> finish());
        bar.addView(back);
        TextView title = p.text(this, getString(R.string.downloads), 22, p.on, false);
        title.setPadding(Pal.dp(this, 8), 0, 0, 0);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        TextView clear = p.text(this, getString(R.string.dl_clear), 14, p.pri, true);
        clear.setPadding(Pal.dp(this, 12), Pal.dp(this, 8), Pal.dp(this, 12), Pal.dp(this, 8));
        clear.setBackground(p.press(this, 0, 20));
        clear.setOnClickListener(v -> askClear());
        bar.addView(clear);
        clearBtn = clear;
        root.addView(bar, new LinearLayout.LayoutParams(-1, Pal.dp(this, 64)));
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = Pal.dp(this, 16);
        col.setPadding(pad, 0, pad, pad);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        col.addView(list);
        col.addView(section(getString(R.string.dl_save_to)));
        col.addView(folderCard());
        col.addView(section(getString(R.string.booster)));
        col.addView(boosterCard());
        sv.addView(col);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        // landskap: kandungan dihadkan lebar supaya kad tidak terlalu panjang
        if (Pal.land(this)) {
            int side = Math.max(0, (getResources().getDisplayMetrics().widthPixels - Pal.dp(this, 640)) / 2);
            col.setPadding(side + pad, 0, side + pad, pad);
        }
        setContentView(root);
        render();
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        build();
    }

    @Override protected void onResume() { super.onResume(); DlService.listeners.add(refresh); render(); }
    @Override protected void onPause() { super.onPause(); DlService.listeners.remove(refresh); }

    private TextView section(String s) {
        TextView t = p.text(this, s, 14, p.pri, true);
        t.setPadding(Pal.dp(this, 4), Pal.dp(this, 18), 0, Pal.dp(this, 8));
        return t;
    }

    private void render() {
        if (list == null) return;
        list.removeAllViews();
        List<DlService.Item> all = DlService.snapshot();
        boolean doneHeader = false, anyDone = false;
        for (DlService.Item it : all) if (it.state != DlService.RUN) anyDone = true;
        if (clearBtn != null) clearBtn.setVisibility(anyDone ? View.VISIBLE : View.GONE);
        if (all.isEmpty()) {
            TextView e = p.text(this, getString(R.string.dl_empty), 14, p.onv, false);
            e.setPadding(Pal.dp(this, 4), Pal.dp(this, 24), 0, Pal.dp(this, 8));
            list.addView(e);
        }
        for (DlService.Item it : all) {
            if (it.state != DlService.RUN && !doneHeader) {
                list.addView(section(getString(R.string.dl_finished)));
                doneHeader = true;
            }
            list.addView(card(it));
        }
    }

    private View card(DlService.Item it) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        int pad = Pal.dp(this, 14);
        c.setPadding(pad, pad, pad, pad);
        c.setBackground(p.press(this, p.sc, 22));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = Pal.dp(this, 10);
        c.setLayoutParams(lp);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView ft = p.text(this, ext(it.name), 11, p.onPc, true);
        ft.setGravity(Gravity.CENTER);
        ft.setBackground(Pal.round(this, p.pc, 14));
        head.addView(ft, new LinearLayout.LayoutParams(Pal.dp(this, 42), Pal.dp(this, 42)));
        LinearLayout nm = new LinearLayout(this);
        nm.setOrientation(LinearLayout.VERTICAL);
        nm.setPadding(Pal.dp(this, 12), 0, Pal.dp(this, 6), 0);
        TextView name = p.text(this, it.name, 15, p.on, true);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        nm.addView(name);
        nm.addView(p.text(this, subtitle(it), 12.5f, p.onv, false));
        head.addView(nm, new LinearLayout.LayoutParams(0, -2, 1));
        if (it.state == DlService.RUN) {
            android.widget.ImageView x = p.icon(this, R.drawable.ic_close, p.onv, 40);
            x.setBackground(p.press(this, 0, 20));
            x.setContentDescription(getString(R.string.cancel));
            x.setOnClickListener(v -> { DlService.cancel(it); render(); });
            head.addView(x);
        } else {
            android.widget.ImageView more = p.icon(this, R.drawable.ic_more, p.onv, 40);
            more.setBackground(p.press(this, 0, 20));
            more.setContentDescription(getString(R.string.dl_delete_file));
            more.setOnClickListener(v -> menu(it));
            head.addView(more);
        }
        c.addView(head);

        if (it.state == DlService.RUN) {
            c.addView(new Bar(it), new LinearLayout.LayoutParams(-1, Pal.dp(this, 22)));
            long normal = it.baseline < 0 ? it.speed : Math.min(it.baseline, it.speed);
            long boost = it.baseline < 0 ? 0 : Math.max(0, it.speed - it.baseline);
            SpannableStringBuilder s = new SpannableStringBuilder();
            s.append(DlService.fmtSpeed(normal));
            s.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), 0, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (boost > 0) {
                s.append("  +  ");
                int a = s.length();
                s.append(DlService.fmtSpeed(boost)).append(" boost");
                s.setSpan(new ForegroundColorSpan(p.orange), a, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                s.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), a, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (it.baseline < 0 && it.dl != null && it.done > 0 && !it.ranges) {
                s.append("  ·  ").append(getString(R.string.dl_no_boost));
            }
            LinearLayout sp = new LinearLayout(this);
            TextView l = p.text(this, s, 13.5f, p.on, false);
            sp.addView(l, new LinearLayout.LayoutParams(0, -2, 1));
            int n = it.dl == null ? 0 : it.dl.segs.size();
            if (n > 1) sp.addView(p.text(this, getString(R.string.dl_conns, n), 13, p.onv, false));
            c.addView(sp);
        } else if (it.state == DlService.DONE) {
            c.setOnClickListener(v -> openFile(it));
        }
        if (it.state != DlService.RUN) c.setOnLongClickListener(v -> { menu(it); return true; });
        return c;
    }

    private String subtitle(DlService.Item it) {
        switch (it.state) {
            case DlService.RUN: {
                String s = DlService.fmtSize(it.done) + " / " + DlService.fmtSize(it.total);
                if (it.total > 0 && it.speed > 0) {
                    long secs = (it.total - it.done) / Math.max(1, it.speed);
                    s += " · " + (secs >= 60 ? getString(R.string.dl_min_left, secs / 60) : getString(R.string.dl_sec_left, secs));
                }
                return s;
            }
            case DlService.DONE: {
                String s = DlService.fmtSize(it.total);
                if (it.avgBps > 0) {
                    s += " · " + getString(R.string.dl_avg, DlService.fmtSpeed(it.avgBps));
                    if (it.avgBoostBps > 0) s += " (boost " + DlService.fmtSpeed(it.avgBoostBps) + ")";
                }
                if (it.dir != null && !"Download".equals(it.dir)) s += " · " + it.dir;
                return s;
            }
            case DlService.CANCELLED: return getString(R.string.dl_cancelled);
            default: return getString(R.string.dl_failed) + (it.error != null ? " · " + it.error : "");
        }
    }

    private static String ext(String n) {
        int d = n.lastIndexOf('.');
        String e = d > 0 && n.length() - d <= 6 ? n.substring(d + 1) : "";
        return e.isEmpty() ? "FILE" : e.toUpperCase(java.util.Locale.ROOT);
    }

    private void openFile(DlService.Item it) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(it.uri, it.mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.no_app, Toast.LENGTH_SHORT).show();
        }
    }

    /** Pilihan untuk muat turun yang tamat: buang dari senarai sahaja, atau padam fail juga. */
    private void menu(DlService.Item it) {
        boolean file = it.state == DlService.DONE && it.uri != null;
        String[] opts = file ? new String[]{getString(R.string.dl_remove), getString(R.string.dl_delete_file)}
                : new String[]{getString(R.string.dl_remove)};
        new android.app.AlertDialog.Builder(this)
                .setTitle(it.name)
                .setItems(opts, (d, w) -> {
                    if (w == 0) DlService.remove(this, it);
                    else confirmDelete(it);
                })
                .show();
    }

    private void confirmDelete(DlService.Item it) {
        new android.app.AlertDialog.Builder(this)
                .setMessage(getString(R.string.dl_delete_ask, it.name))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.dl_delete_file, (d, w) -> {
                    android.content.IntentSender ask = DlService.deleteFile(this, it);
                    if (ask == null) { deleted(it); return; }
                    // fail bukan milik app ini lagi (cth. selepas pasang semula): sistem minta pengesahan
                    pendingDelete = it;
                    try {
                        startIntentSenderForResult(ask, RQ_DELETE, null, 0, 0, 0);
                    } catch (Exception e) {
                        pendingDelete = null;
                        Toast.makeText(this, e.toString(), Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private void deleted(DlService.Item it) {
        DlService.remove(this, it);
        Toast.makeText(this, R.string.dl_deleted, Toast.LENGTH_SHORT).show();
    }

    @Override protected void onActivityResult(int rq, int res, Intent data) {
        super.onActivityResult(rq, res, data);
        if (rq == RQ_DELETE && pendingDelete != null) {
            if (res == RESULT_OK) deleted(pendingDelete);
            pendingDelete = null;
        }
    }

    private void askClear() {
        new android.app.AlertDialog.Builder(this)
                .setMessage(R.string.dl_clear_ask)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.dl_clear, (d, w) -> DlService.clearFinished(this))
                .show();
    }

    /** Folder simpanan: Download (lalai), Download/CusRom Browser, atau subfolder lain (sedia ada atau baharu). */
    private View folderCard() {
        Store st = new Store(this);
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(Pal.dp(this, 14), Pal.dp(this, 4), Pal.dp(this, 14), Pal.dp(this, 4));
        c.setBackground(Pal.round(this, p.sc, 22));
        TextView change = p.chip(this, getString(R.string.dl_change));
        change.setOnClickListener(v -> pickFolder(st));
        c.addView(p.row(this, st.dlDir(), getString(R.string.dl_save_sub), change));
        return c;
    }

    private void pickFolder(Store st) {
        String[] opts = {getString(R.string.dl_folder_default), getString(R.string.dl_folder_app),
                getString(R.string.dl_folder_custom)};
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.dl_save_to)
                .setItems(opts, (d, w) -> {
                    if (w == 0) { st.set(Store.DL_DIR, ""); build(); }
                    else if (w == 1) { st.set(Store.DL_DIR, "CusRom Browser"); build(); }
                    else customFolder(st);
                })
                .show();
    }

    private void customFolder(Store st) {
        android.widget.EditText e = new android.widget.EditText(this);
        e.setSingleLine(true);
        e.setHint(R.string.dl_folder_hint);
        e.setText(Store.cleanDir(st.str(Store.DL_DIR, "")));
        e.setSelectAllOnFocus(true);
        android.widget.FrameLayout f = new android.widget.FrameLayout(this);
        int pad = Pal.dp(this, 20);
        f.setPadding(pad, Pal.dp(this, 8), pad, 0);
        f.addView(e);
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.dl_folder_custom)
                .setView(f)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, (d, w) -> {
                    st.set(Store.DL_DIR, Store.cleanDir(e.getText().toString()));
                    build();
                })
                .show();
    }

    private View boosterCard() {
        Store st = new Store(this);
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(Pal.dp(this, 14), Pal.dp(this, 4), Pal.dp(this, 14), Pal.dp(this, 4));
        c.setBackground(Pal.round(this, p.sc, 22));
        Switch multi = p.sw(this, st.on(Store.BOOST));
        multi.setOnCheckedChangeListener((v, on) -> st.set(Store.BOOST, on));
        c.addView(p.row(this, getString(R.string.boost_multi), getString(R.string.boost_multi_sub,
                st.num(Store.BOOST_CONN, 8)), multi));
        TextView conn = p.chip(this, String.valueOf(st.num(Store.BOOST_CONN, 8)));
        conn.setOnClickListener(v -> {
            int[] opts = {4, 8, 16};
            int cur = st.num(Store.BOOST_CONN, 8), nx = 8;
            for (int i = 0; i < opts.length; i++) if (opts[i] == cur) nx = opts[(i + 1) % opts.length];
            st.set(Store.BOOST_CONN, nx);
            build();
        });
        c.addView(p.row(this, getString(R.string.boost_conns), null, conn));
        Switch cell = p.sw(this, st.on(Store.BOOST_CELL));
        cell.setOnCheckedChangeListener((v, on) -> st.set(Store.BOOST_CELL, on));
        c.addView(p.row(this, getString(R.string.boost_cell), getString(R.string.boost_cell_sub), cell));
        TextView note = p.text(this, getString(R.string.boost_note), 12, p.onv, false);
        note.setPadding(Pal.dp(this, 2), Pal.dp(this, 4), Pal.dp(this, 2), Pal.dp(this, 10));
        c.addView(note);
        return c;
    }

    /** Bar kemajuan: setiap bahagian sambungan dilukis; sambungan pertama biru, tambahan oren. */
    private final class Bar extends View {
        final DlService.Item it;
        final Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF r = new RectF();

        Bar(DlService.Item it) { super(DownloadsActivity.this); this.it = it; }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = Pal.dp(getContext(), 8), y = (getHeight() - h) / 2f, rad = h / 2;
            pt.setColor(p.schh);
            r.set(0, y, w, y + h);
            c.drawRoundRect(r, rad, rad, pt);
            SegDownload d = it.dl;
            long total = it.total;
            if (d == null || total <= 0) return;
            List<SegDownload.Seg> segs;
            synchronized (d.segs) { segs = new java.util.ArrayList<>(d.segs); }
            c.save();
            c.clipRect(0, y, w, y + h);
            for (int i = 0; i < segs.size(); i++) {
                SegDownload.Seg s = segs.get(i);
                pt.setColor(i == 0 ? p.pri : p.orange);
                float a = s.start * w / total, b = s.pos * w / total;
                c.drawRect(a, y, Math.max(a + 1, b), y + h, pt);
            }
            c.restore();
        }
    }
}
