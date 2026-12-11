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
    private View clearBtn;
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
        android.widget.ImageView clear = p.iconBtn(this, R.drawable.ic_delete_sweep, getString(R.string.dl_clear), 0, p.onv, 48);
        clear.setOnClickListener(v -> askClear());
        clearBtn = clear;
        root.addView(p.pageHeader(this, getString(R.string.downloads), clear));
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

    /** Kad yang butiran sambungannya dibuka (kekal walaupun senarai dibina semula setiap 500 ms). */
    private static final java.util.Set<Long> open = new java.util.HashSet<>();

    private void render() {
        if (list == null) return;
        list.removeAllViews();
        List<DlService.Item> all = DlService.snapshot();
        // aktif (berjalan/dijeda) di atas, kemudian yang tamat
        List<DlService.Item> sorted = new java.util.ArrayList<>();
        for (DlService.Item it : all) if (it.active()) sorted.add(it);
        for (DlService.Item it : all) if (!it.active()) sorted.add(it);
        boolean doneHeader = false, anyDone = false;
        for (DlService.Item it : all) if (!it.active()) anyDone = true;
        if (clearBtn != null) clearBtn.setVisibility(anyDone ? View.VISIBLE : View.GONE);
        if (all.isEmpty()) {
            TextView e = p.text(this, getString(R.string.dl_empty), 14, p.onv, false);
            e.setPadding(Pal.dp(this, 4), Pal.dp(this, 24), 0, Pal.dp(this, 8));
            list.addView(e);
        }
        for (DlService.Item it : sorted) {
            if (!it.active() && !doneHeader) {
                list.addView(section(getString(R.string.dl_finished)));
                doneHeader = true;
            }
            list.addView(card(it));
        }
    }

    private android.widget.ImageView headBtn(int icon, int desc, Runnable r) {
        android.widget.ImageView b = p.icon(this, icon, p.onv, 40);
        b.setBackground(p.press(this, 0, 20));
        b.setContentDescription(getString(desc));
        b.setOnClickListener(v -> r.run());
        return b;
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
        ft.setSingleLine(true);
        ft.setBackground(Pal.round(this, p.pc, 14));
        head.addView(ft, new LinearLayout.LayoutParams(Pal.dp(this, 42), Pal.dp(this, 42)));
        LinearLayout nm = new LinearLayout(this);
        nm.setOrientation(LinearLayout.VERTICAL);
        nm.setPadding(Pal.dp(this, 12), 0, Pal.dp(this, 6), 0);
        TextView name = p.text(this, it.name, 15, p.on, true);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        nm.addView(name);
        TextView sub = p.text(this, subtitle(it), 12.5f, it.state == DlService.PAUSED && it.error != null ? p.orange : p.onv, false);
        nm.addView(sub);
        head.addView(nm, new LinearLayout.LayoutParams(0, -2, 1));
        if (it.state == DlService.RUN) {
            boolean pausing = it.stop == DlService.STOP_PAUSE;
            if (it.pausable() && !pausing) head.addView(headBtn(R.drawable.ic_pause, R.string.dl_pause, () -> { DlService.pause(this, it); render(); }));
            head.addView(headBtn(R.drawable.ic_close, R.string.cancel, () -> askCancel(it)));
        } else if (it.state == DlService.PAUSED) {
            head.addView(headBtn(R.drawable.ic_play, R.string.dl_resume, () -> DlService.resume(this, it)));
            head.addView(headBtn(R.drawable.ic_close, R.string.cancel, () -> askCancel(it)));
        } else {
            head.addView(headBtn(R.drawable.ic_more, R.string.more, () -> menu(it)));
        }
        c.addView(head);

        if (it.active()) {
            c.addView(new Bar(it), new LinearLayout.LayoutParams(-1, Pal.dp(this, 22)));
            if (it.state == DlService.RUN) {
                long normal = DlService.normal(it);
                long boost = Math.max(0, it.speed - normal);
                SpannableStringBuilder s = new SpannableStringBuilder();
                s.append(DlService.fmtSpeed(normal));
                s.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), 0, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (boost > 0) {
                    s.append("  +  ");
                    int a = s.length();
                    s.append(DlService.fmtSpeed(boost)).append(" boost");
                    s.setSpan(new ForegroundColorSpan(p.orange), a, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    s.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), a, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                } else if (it.dl != null && it.done > 0 && !it.ranges) {
                    s.append("  ·  ").append(getString(R.string.dl_no_boost));
                }
                LinearLayout sp = new LinearLayout(this);
                sp.setGravity(Gravity.CENTER_VERTICAL);
                sp.addView(p.text(this, s, 13.5f, p.on, false), new LinearLayout.LayoutParams(0, -2, 1));
                int n = conns(it.dl);
                if (n > 0 && it.ranges) sp.addView(p.text(this, getString(R.string.dl_conns, n), 13, p.onv, false));
                c.addView(sp);
            }
            if (it.ranges) {
                boolean shown = open.contains(it.id);
                TextView more = p.text(this, getString(shown ? R.string.dl_detail_hide : R.string.dl_detail_show), 13, p.pri, true);
                more.setPadding(0, Pal.dp(this, 8), 0, 0);
                c.addView(more);
                if (shown) c.addView(detail(it));
                c.setOnClickListener(v -> {
                    if (!open.remove(it.id)) open.add(it.id);
                    render();
                });
            }
        } else if (it.state == DlService.DONE) {
            c.setOnClickListener(v -> openFile(it));
        }
        if (!it.active()) c.setOnLongClickListener(v -> { menu(it); return true; });
        return c;
    }

    private static int conns(ChunkDl d) {
        if (d == null) return 0;
        int n = 0;
        for (byte s : d.wState) if (s == ChunkDl.W_RECV || s == ChunkDl.W_CONNECT) n++;
        return n;
    }

    /** Butiran: ringkasan kepingan/cubaan/pautan, kemudian satu baris setiap sambungan. */
    private View detail(DlService.Item it) {
        LinearLayout d = new LinearLayout(this);
        d.setOrientation(LinearLayout.VERTICAL);
        d.setPadding(0, Pal.dp(this, 8), 0, 0);
        ChunkDl e = it.dl;
        int total = 0, done = 0;
        if (e != null && e.chunks() > 0) {
            total = e.chunks();
            for (int i = 0; i < total; i++) if (e.got.get(i) >= e.len(i)) done++;
        } else if (it.got != null && it.chunk > 0) {
            total = it.got.length;
            for (int i = 0; i < total; i++) if (it.got[i] >= Math.min(it.chunk, it.total - i * it.chunk)) done++;
        }
        String sum = getString(R.string.dl_detail_sum, done, total, e == null ? 0 : e.retries.get(), e == null ? 0 : e.relinks.get());
        d.addView(p.text(this, sum, 12.5f, p.onv, false));
        if (e == null || it.state != DlService.RUN) {
            TextView t = p.text(this, getString(R.string.dl_detail_paused), 12.5f, p.onv, false);
            t.setPadding(0, Pal.dp(this, 6), 0, 0);
            d.addView(t);
            return d;
        }
        for (int w = 0; w < e.wState.length; w++) {
            String net = it.cell && DlService.cellUp && w % 2 == 1 ? getString(R.string.dl_net_cell) : getString(R.string.dl_net_main);
            String line;
            int ch = e.wChunk[w];
            switch (e.wState[w]) {
                case ChunkDl.W_CONNECT: line = getString(R.string.dl_w_connect, ch + 1); break;
                case ChunkDl.W_RECV: {
                    long pct = ch >= 0 ? e.got.get(ch) * 100 / Math.max(1, e.len(ch)) : 0;
                    line = getString(R.string.dl_w_recv, ch + 1, (int) pct, DlService.fmtSpeed(e.wSpeed[w]));
                    break;
                }
                case ChunkDl.W_WAIT: line = getString(R.string.dl_w_wait, err(e.wErr[w])); break;
                case ChunkDl.W_DONE: line = getString(R.string.dl_w_done); break;
                default: line = getString(R.string.dl_w_idle);
            }
            if (e.wRetries[w] > 0) line += " · " + getString(R.string.dl_w_retries, e.wRetries[w]);
            TextView t = p.text(this, "#" + (w + 1) + "  " + net + " · " + line, 12.5f,
                    e.wState[w] == ChunkDl.W_WAIT ? p.orange : e.wState[w] == ChunkDl.W_RECV ? p.on : p.onv, false);
            t.setPadding(0, Pal.dp(this, 4), 0, 0);
            d.addView(t);
        }
        return d;
    }

    private String err(String e) {
        if ("slow".equals(e)) return getString(R.string.dl_err_slow);
        if (e == null || "net".equals(e)) return getString(R.string.dl_err_net);
        return "HTTP " + e;
    }

    private void askCancel(DlService.Item it) {
        String q = it.done <= 0 ? getString(R.string.dl_cancel_ask0, it.name)
                : getString(R.string.dl_cancel_ask, DlService.fmtSize(it.done));
        p.dialog(this, R.drawable.ic_close, getString(R.string.cancel), q,
                getString(R.string.dl_keep), getString(R.string.cancel), null, () -> { DlService.cancel(this, it); render(); }).show();
    }

    private String subtitle(DlService.Item it) {
        switch (it.state) {
            case DlService.RUN: {
                if (it.stop == DlService.STOP_PAUSE) return getString(R.string.dl_pausing);
                String s = DlService.fmtSize(it.done) + " / " + DlService.fmtSize(it.total);
                if (it.total > 0 && it.speed > 0) {
                    long secs = (it.total - it.done) / Math.max(1, it.speed);
                    s += " · " + (secs >= 60 ? getString(R.string.dl_min_left, secs / 60) : getString(R.string.dl_sec_left, secs));
                }
                return s;
            }
            case DlService.PAUSED: {
                String s = DlService.fmtSize(it.done) + " / " + DlService.fmtSize(it.total);
                return it.error != null ? getString(R.string.dl_stopped, it.error) + " · " + s
                        : getString(R.string.dl_paused) + " · " + s;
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
        Intent i = DlService.openIntent(it);
        // APK: pemasang pakej memerlukan kebenaran "Pasang app tidak diketahui" untuk Browser
        if (DlService.APK.equals(i.getType()) && !getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(this, R.string.dl_allow_install, Toast.LENGTH_LONG).show();
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        android.net.Uri.parse("package:" + getPackageName())));
                return;
            } catch (ActivityNotFoundException ignored) { }
        }
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.no_app, Toast.LENGTH_SHORT).show();
        }
    }

    /** Buka folder simpanan dalam app Fail (DocumentsUI); sandaran: senarai Muat turun sistem. */
    static void openFolder(Activity a, String dir) {
        String d = dir == null || dir.isEmpty() ? "Download" : dir;
        android.net.Uri u = android.provider.DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents", "primary:" + d);
        Intent[] tries = {
                new Intent(Intent.ACTION_VIEW).setDataAndType(u, android.provider.DocumentsContract.Document.MIME_TYPE_DIR)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                new Intent("android.provider.action.BROWSE").setData(u),
                new Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS),
        };
        for (Intent i : tries) {
            try { a.startActivity(i); return; } catch (Exception ignored) { }
        }
        Toast.makeText(a, R.string.no_app, Toast.LENGTH_SHORT).show();
    }

    /** Pilihan untuk muat turun yang tamat: buang dari senarai sahaja, atau padam fail juga. */
    private void menu(DlService.Item it) {
        boolean file = it.state == DlService.DONE && it.uri != null;
        String[] opts = file ? new String[]{getString(R.string.dl_open_folder), getString(R.string.dl_remove), getString(R.string.dl_delete_file)}
                : new String[]{getString(R.string.dl_remove)};
        new android.app.AlertDialog.Builder(this)
                .setTitle(it.name)
                .setItems(opts, (d, w) -> {
                    if (!file) { confirmRemove(it); return; }
                    if (w == 0) openFolder(this, it.dir);
                    else if (w == 1) confirmRemove(it);
                    else confirmDelete(it);
                })
                .show();
    }

    private void confirmRemove(DlService.Item it) {
        p.dialog(this, R.drawable.ic_delete, getString(R.string.dl_remove), getString(R.string.dl_remove_ask, it.name),
                getString(R.string.cancel), getString(R.string.dl_remove), null, () -> DlService.remove(this, it)).show();
    }

    private void confirmDelete(DlService.Item it) {
        p.dialog(this, R.drawable.ic_delete, getString(R.string.dl_delete_file), getString(R.string.dl_delete_ask, it.name),
                getString(R.string.cancel), getString(R.string.dl_delete_file), null, () -> {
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
                }).show();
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
        p.dialog(this, R.drawable.ic_delete_sweep, getString(R.string.dl_clear), getString(R.string.dl_clear_ask),
                getString(R.string.cancel), getString(R.string.dl_clear), null, () -> DlService.clearFinished(this)).show();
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
        LinearLayout r = p.row(this, R.drawable.ic_folder, st.dlDir(), getString(R.string.dl_save_sub_tap), change);
        r.setBackground(p.press(this, 0, 16));
        r.setOnClickListener(v -> openFolder(this, st.dlDir()));
        c.addView(r);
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

    /** Bar kemajuan: peta kepingan (siap = biru, sedang dimuat = oren); tanpa Range = satu bar. */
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
            long total = it.total;
            if (total <= 0) return;
            c.save();
            android.graphics.Path clip = new android.graphics.Path();
            clip.addRoundRect(r, rad, rad, android.graphics.Path.Direction.CW);
            c.clipPath(clip);
            ChunkDl d = it.dl;
            if (d != null && d.ranges && d.chunks() > 0) {
                for (int i = 0; i < d.chunks(); i++) {
                    long g = d.got.get(i);
                    if (g <= 0) continue;
                    pt.setColor(d.busy(i) ? p.orange : p.pri);
                    float a = d.start(i) * w / total, b = (d.start(i) + g) * w / total;
                    c.drawRect(a, y, Math.max(a + 1, b), y + h, pt);
                }
            } else if (it.got != null && it.chunk > 0) {
                pt.setColor(p.pri);
                for (int i = 0; i < it.got.length; i++) {
                    if (it.got[i] <= 0) continue;
                    float a = i * it.chunk * w / (float) total, b = (i * it.chunk + it.got[i]) * w / (float) total;
                    c.drawRect(a, y, Math.max(a + 1, b), y + h, pt);
                }
            } else {
                pt.setColor(p.pri);
                c.drawRect(0, y, it.done * w / total, y + h, pt);
            }
            c.restore();
        }
    }
}
