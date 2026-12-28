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
        getWindow().setStatusBarColor(p.wall != null ? 0 : p.bg);
        getWindow().setNavigationBarColor(p.wall != null ? 0 : p.bg);
        getWindow().getDecorView().setSystemUiVisibility(p.dark ? 0
                : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        p.fill(root);
        root.setFitsSystemWindows(true);
        android.widget.ImageView clear = p.iconBtn(this, R.drawable.ic_delete_sweep, getString(R.string.dl_clear), 0, p.onv, 48);
        clear.setOnClickListener(v -> askClear());
        clearBtn = clear;
        root.addView(p.pageHeader(this, getString(R.string.downloads), clear));
        ScrollView sv = new ScrollView(this);
        sv.setClipToPadding(false);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = Pal.dp(this, 16);
        // landskap: kandungan dihadkan 640 dp di tengah supaya jubin tidak terlalu panjang
        int side = Pal.land(this) ? Math.max(0, (getResources().getDisplayMetrics().widthPixels - Pal.dp(this, 640)) / 2) : 0;
        col.setPadding(side + pad, 0, side + pad, Pal.dp(this, 24));
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        col.addView(list);
        settings(col);
        sv.addView(col);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        render();
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        Pal.reflow(this);   // helaian terbuka ikut lebar orientasi baharu
        build();
    }

    @Override protected void onResume() { super.onResume(); DlService.listeners.add(refresh); render(); }
    @Override protected void onPause() { super.onPause(); DlService.listeners.remove(refresh); }

    private TextView section(String s) {
        TextView t = p.text(this, s, 14, p.pri, true);
        t.setPadding(Pal.dp(this, 16), Pal.dp(this, 22), 0, Pal.dp(this, 8));
        return t;
    }

    /** Kad yang butiran sambungannya dibuka (kekal walaupun senarai dibina semula setiap 500 ms). */
    private static final java.util.Set<Long> open = new java.util.HashSet<>();
    private android.app.Dialog sheet;

    private void render() {
        if (list == null) return;
        list.removeAllViews();
        List<DlService.Item> all = DlService.snapshot();
        List<DlService.Item> act = new java.util.ArrayList<>(), fin = new java.util.ArrayList<>();
        for (DlService.Item it : all) (it.active() ? act : fin).add(it);
        if (clearBtn != null) clearBtn.setVisibility(fin.isEmpty() ? View.GONE : View.VISIBLE);
        if (all.isEmpty()) { list.addView(empty()); return; }
        if (!act.isEmpty()) {
            list.addView(section(getString(R.string.dl_active)));
            for (DlService.Item it : act) list.addView(card(it));
        }
        if (!fin.isEmpty()) {
            List<View> rows = new java.util.ArrayList<>();
            for (DlService.Item it : fin) rows.add(doneTile(it));
            p.seg(this, list, getString(R.string.dl_finished), rows);
        }
    }

    /** Keadaan kosong: ikon besar dalam bulatan tonal, tajuk dan keterangan. */
    private View empty() {
        LinearLayout e = new LinearLayout(this);
        e.setOrientation(LinearLayout.VERTICAL);
        e.setGravity(Gravity.CENTER_HORIZONTAL);
        e.setPadding(0, Pal.dp(this, 36), 0, Pal.dp(this, 12));
        android.widget.ImageView ic = p.icon(this, R.drawable.ic_download, p.onPc, 72);
        int ip = Pal.dp(this, 20);
        ic.setPadding(ip, ip, ip, ip);
        ic.setBackground(Pal.round(this, p.pc, 36));
        e.addView(ic, new LinearLayout.LayoutParams(Pal.dp(this, 72), Pal.dp(this, 72)));
        TextView t = p.text(this, getString(R.string.dl_empty), 18, p.on, false);
        t.setPadding(0, Pal.dp(this, 16), 0, Pal.dp(this, 4));
        e.addView(t);
        TextView s = p.text(this, getString(R.string.dl_empty_sub), 13.5f, p.onv, false);
        s.setGravity(Gravity.CENTER);
        e.addView(s);
        return e;
    }

    /** Butang pil tonal dengan ikon. */
    private View pill(int icon, String label, int bg, int fg, boolean outlined, Runnable r) {
        LinearLayout b = new LinearLayout(this);
        b.setGravity(Gravity.CENTER);
        b.setPadding(Pal.dp(this, 14), 0, Pal.dp(this, 16), 0);
        b.setBackground(outlined ? new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf((p.on & 0x00FFFFFF) | 0x22000000),
                Pal.stroke(this, 0, p.outline, 20), Pal.round(this, 0xFFFFFFFF, 20)) : p.press(this, bg, 20));
        android.widget.ImageView i = p.icon(this, icon, fg, 18);
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(Pal.dp(this, 18), Pal.dp(this, 18));
        il.rightMargin = Pal.dp(this, 6);
        b.addView(i, il);
        b.addView(p.text(this, label, 14, fg, true));
        b.setOnClickListener(v -> r.run());
        b.setContentDescription(label);
        return b;
    }

    /** Kad muat turun aktif: petak jenis, nama, bar tebal, kelajuan, butang tonal. */
    private View card(DlService.Item it) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        int pad = Pal.dp(this, 16);
        c.setPadding(pad, pad, pad, Pal.dp(this, 14));
        c.setBackground(Pal.round(this, p.sc, 24));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = Pal.dp(this, 10);
        c.setLayoutParams(lp);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(p.fileTile(this, it.name, 48));
        LinearLayout nm = new LinearLayout(this);
        nm.setOrientation(LinearLayout.VERTICAL);
        nm.setPadding(Pal.dp(this, 14), 0, 0, 0);
        TextView name = p.text(this, it.name, 15.5f, p.on, true);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        nm.addView(name);
        boolean warn = it.state == DlService.PAUSED && it.error != null;
        TextView sub = p.text(this, subtitle(it), 13, warn ? p.orange : p.onv, false);
        sub.setMaxLines(2);
        nm.addView(sub);
        head.addView(nm, new LinearLayout.LayoutParams(0, -2, 1));
        if (it.total > 0) {
            TextView pct = p.text(this, (int) (it.done * 100 / Math.max(1, it.total)) + "%", 15, p.pri, true);
            pct.setPadding(Pal.dp(this, 8), 0, 0, 0);
            head.addView(pct);
        }
        c.addView(head);

        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, Pal.dp(this, 12));
        bl.topMargin = Pal.dp(this, 14);
        bl.bottomMargin = Pal.dp(this, 10);
        c.addView(new Bar(it), bl);

        if (it.state == DlService.RUN && it.stop != DlService.STOP_PAUSE) {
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

        // butang: jeda/sambung (tonal), batal (bergaris), butiran sambungan di kanan
        LinearLayout acts = new LinearLayout(this);
        acts.setGravity(Gravity.CENTER_VERTICAL);
        acts.setPadding(0, Pal.dp(this, 12), 0, 0);
        int h = Pal.dp(this, 40);
        if (it.state == DlService.RUN) {
            if (it.pausable() && it.stop != DlService.STOP_PAUSE)
                acts.addView(pill(R.drawable.ic_pause, getString(R.string.dl_pause), p.pc, p.onPc, false,
                        () -> { DlService.pause(this, it); render(); }), new LinearLayout.LayoutParams(-2, h));
        } else {
            acts.addView(pill(R.drawable.ic_play, getString(R.string.dl_resume), p.pri, p.onPri, false,
                    () -> DlService.resume(this, it)), new LinearLayout.LayoutParams(-2, h));
        }
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, h);
        if (acts.getChildCount() > 0) cl.leftMargin = Pal.dp(this, 8);
        acts.addView(pill(R.drawable.ic_close, getString(R.string.cancel), 0, p.on, true, () -> askCancel(it)), cl);
        acts.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        if (it.ranges) {
            boolean shown = open.contains(it.id);
            TextView more = p.text(this, getString(shown ? R.string.dl_detail_hide : R.string.dl_detail_show), 13.5f, p.pri, true);
            more.setGravity(Gravity.CENTER);
            more.setPadding(Pal.dp(this, 10), 0, Pal.dp(this, 10), 0);
            more.setBackground(p.press(this, 0, 20));
            more.setOnClickListener(v -> {
                if (!open.remove(it.id)) open.add(it.id);
                render();
            });
            acts.addView(more, new LinearLayout.LayoutParams(-2, h));
        }
        c.addView(acts);
        if (it.ranges && open.contains(it.id)) {
            View d = detail(it);
            d.setBackground(Pal.round(this, p.sch, 16));
            int dp = Pal.dp(this, 12);
            d.setPadding(dp, Pal.dp(this, 8), dp, Pal.dp(this, 10));
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, -2);
            dl.topMargin = Pal.dp(this, 10);
            c.addView(d, dl);
        }
        return c;
    }

    /** Jubin muat turun yang tamat: tekan = buka, butang/tekan lama = menu. */
    private View doneTile(DlService.Item it) {
        android.widget.ImageView more = p.iconBtn(this, R.drawable.ic_more, getString(R.string.more), 0, p.onv, 40);
        more.setOnClickListener(v -> menu(it));
        boolean ok = it.state == DlService.DONE;
        CharSequence sub = subtitle(it);
        if (!ok) {
            SpannableStringBuilder s = new SpannableStringBuilder(sub);
            s.setSpan(new ForegroundColorSpan(it.state == DlService.CANCELLED ? p.onv : p.orange), 0, s.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sub = s;
        }
        LinearLayout t = p.tile(this, p.fileTile(this, it.name, 44), it.name, sub, more,
                ok ? () -> openFile(it) : () -> menu(it));
        if (!ok) t.getChildAt(0).setAlpha(0.55f);
        t.setOnLongClickListener(v -> { menu(it); return true; });
        return t;
    }

    /** Folder simpanan dan booster sebagai jubin bersegmen. */
    private void settings(LinearLayout col) {
        Store st = new Store(this);
        List<View> f = new java.util.ArrayList<>();
        TextView change = p.chip(this, getString(R.string.dl_change));
        change.setOnClickListener(v -> pickFolder(st));
        f.add(p.tile(this, p.leadIcon(this, R.drawable.ic_folder, p.pc, p.onPc), st.dlDir(),
                getString(R.string.dl_save_sub_tap), change, () -> openFolder(this, st.dlDir())));
        p.seg(this, col, getString(R.string.dl_save_to), f);

        List<View> b = new java.util.ArrayList<>();
        Switch multi = p.sw(this, st.on(Store.BOOST));
        multi.setOnCheckedChangeListener((v, on) -> st.set(Store.BOOST, on));
        b.add(p.tile(this, p.leadIcon(this, R.drawable.ic_bolt, p.pc, p.onPc), getString(R.string.boost_multi),
                getString(R.string.boost_multi_sub, st.num(Store.BOOST_CONN, 8)), multi, multi::toggle));
        TextView conn = p.chip(this, String.valueOf(st.num(Store.BOOST_CONN, 8)));
        Runnable cycle = () -> {
            int[] opts = {4, 8, 16};
            int cur = st.num(Store.BOOST_CONN, 8), nx = 8;
            for (int i = 0; i < opts.length; i++) if (opts[i] == cur) nx = opts[(i + 1) % opts.length];
            st.set(Store.BOOST_CONN, nx);
            build();
        };
        conn.setOnClickListener(v -> cycle.run());
        b.add(p.tile(this, p.leadIcon(this, R.drawable.ic_link, p.sch, p.onv), getString(R.string.boost_conns), null, conn, cycle));
        Switch cell = p.sw(this, st.on(Store.BOOST_CELL));
        cell.setOnCheckedChangeListener((v, on) -> st.set(Store.BOOST_CELL, on));
        b.add(p.tile(this, p.leadIcon(this, R.drawable.ic_globe, p.sch, p.onv), getString(R.string.boost_cell),
                getString(R.string.boost_cell_sub), cell, cell::toggle));
        p.seg(this, col, getString(R.string.booster), b);
        TextView note = p.text(this, getString(R.string.boost_note), 12.5f, p.onv, false);
        note.setPadding(Pal.dp(this, 16), Pal.dp(this, 10), Pal.dp(this, 16), 0);
        col.addView(note);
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

    // ------------------------------------------------------------------ helaian

    private android.app.Dialog show(View content) {
        if (sheet != null && sheet.isShowing()) sheet.dismiss();
        sheet = p.sheet(this, content);
        sheet.show();
        return sheet;
    }

    /** Kepala helaian: petak jenis fail, nama dan keterangan. */
    private View fileHead(DlService.Item it, CharSequence sub) {
        LinearLayout h = new LinearLayout(this);
        h.setGravity(Gravity.CENTER_VERTICAL);
        h.setPadding(Pal.dp(this, 4), 0, Pal.dp(this, 4), Pal.dp(this, 12));
        h.addView(p.fileTile(this, it.name, 52));
        LinearLayout nm = new LinearLayout(this);
        nm.setOrientation(LinearLayout.VERTICAL);
        nm.setPadding(Pal.dp(this, 14), 0, 0, 0);
        TextView n = p.text(this, it.name, 16, p.on, true);
        n.setMaxLines(2);
        n.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        nm.addView(n);
        if (sub != null) nm.addView(p.text(this, sub, 13, p.onv, false));
        h.addView(nm, new LinearLayout.LayoutParams(0, -2, 1));
        return h;
    }

    /** Baris tindakan dalam helaian: ikon, label, warna pilihan. */
    private View action(int icon, String label, int color, Runnable r) {
        LinearLayout a = new LinearLayout(this);
        a.setGravity(Gravity.CENTER_VERTICAL);
        a.setMinimumHeight(Pal.dp(this, 56));
        a.setPadding(Pal.dp(this, 12), 0, Pal.dp(this, 12), 0);
        a.setBackground(p.press(this, 0, 18));
        a.addView(p.icon(this, icon, color, 24));
        TextView t = p.text(this, label, 16, color == p.onv ? p.on : color, false);
        t.setPadding(Pal.dp(this, 18), 0, 0, 0);
        a.addView(t);
        a.setOnClickListener(v -> { if (sheet != null) sheet.dismiss(); r.run(); });
        return a;
    }

    /**
     * Helaian pengesahan: ikon dalam bulatan, tajuk, mesej, kemudian [neg] [pos]. it != null
     * menunjukkan petak fail di bawah tajuk. danger = butang merah untuk tindakan yang memadam.
     */
    private void confirm(int icon, String title, String msg, DlService.Item it, String neg, String pos,
            int posIcon, boolean danger, Runnable onPos) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        int fg = danger ? p.danger() : p.onPc;
        int bg = danger ? ((p.danger() & 0x00FFFFFF) | (p.dark ? 0x40000000 : 0x1F000000)) : p.pc;
        android.widget.ImageView ic = p.icon(this, icon, danger && p.dark ? 0xFFFFB4AB : fg, 52);
        int ip = Pal.dp(this, 14);
        ic.setPadding(ip, ip, ip, ip);
        ic.setBackground(Pal.round(this, bg, 26));
        col.addView(ic, new LinearLayout.LayoutParams(Pal.dp(this, 52), Pal.dp(this, 52)));
        TextView t = p.text(this, title, 20, p.on, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, Pal.dp(this, 14), 0, 0);
        col.addView(t, new LinearLayout.LayoutParams(-1, -2));
        if (it != null) {
            LinearLayout chip = new LinearLayout(this);
            chip.setGravity(Gravity.CENTER_VERTICAL);
            chip.setBackground(Pal.round(this, p.sch, 18));
            chip.setPadding(Pal.dp(this, 10), Pal.dp(this, 10), Pal.dp(this, 14), Pal.dp(this, 10));
            chip.addView(p.fileTile(this, it.name, 36));
            TextView n = p.text(this, it.name, 14, p.on, true);
            n.setSingleLine(true);
            n.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            n.setPadding(Pal.dp(this, 12), 0, 0, 0);
            chip.addView(n, new LinearLayout.LayoutParams(0, -2, 1));
            if (it.total > 0) chip.addView(p.text(this, DlService.fmtSize(it.total), 13, p.onv, false));
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-1, -2);
            cl.topMargin = Pal.dp(this, 14);
            col.addView(chip, cl);
        }
        if (msg != null) {
            TextView m = p.text(this, msg, 14, p.onv, false);
            m.setGravity(Gravity.CENTER);
            m.setPadding(Pal.dp(this, 8), Pal.dp(this, 12), Pal.dp(this, 8), 0);
            col.addView(m, new LinearLayout.LayoutParams(-1, -2));
        }
        LinearLayout btns = p.sheetButtons(this, neg, pos, danger ? p.danger() : 0, posIcon,
                () -> sheet.dismiss(), () -> { sheet.dismiss(); onPos.run(); });
        col.addView(btns, new LinearLayout.LayoutParams(-1, -2));
        show(col);
    }

    private void askCancel(DlService.Item it) {
        String q = it.done <= 0 ? null : getString(R.string.dl_cancel_ask, DlService.fmtSize(it.done));
        confirm(R.drawable.ic_close, getString(R.string.dl_cancel_title), q, it, getString(R.string.dl_keep),
                getString(R.string.cancel), R.drawable.ic_close, it.done > 0, () -> { DlService.cancel(this, it); render(); });
    }

    /** Menu muat turun yang tamat: buka, folder, buang dari senarai, padam fail (merah). */
    private void menu(DlService.Item it) {
        boolean file = it.state == DlService.DONE && it.uri != null;
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(fileHead(it, subtitle(it)));
        if (file) {
            col.addView(action(R.drawable.ic_open_new, getString(R.string.open), p.onv, () -> openFile(it)));
            col.addView(action(R.drawable.ic_folder, getString(R.string.dl_open_folder), p.onv, () -> openFolder(this, it.dir)));
        }
        col.addView(action(R.drawable.ic_delete_sweep, getString(R.string.dl_remove), p.onv, () -> confirmRemove(it)));
        if (file) {
            View div = new View(this);
            div.setBackgroundColor(p.schh);
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, Math.max(1, Pal.dp(this, 1)));
            dl.setMargins(Pal.dp(this, 12), Pal.dp(this, 4), Pal.dp(this, 12), Pal.dp(this, 4));
            col.addView(div, dl);
            col.addView(action(R.drawable.ic_delete, getString(R.string.dl_delete_file),
                    p.dark ? 0xFFFFB4AB : p.danger(), () -> confirmDelete(it)));
        }
        show(col);
    }

    private void confirmRemove(DlService.Item it) {
        confirm(R.drawable.ic_delete_sweep, getString(R.string.dl_remove), getString(R.string.dl_remove_msg), it,
                getString(R.string.cancel), getString(R.string.dl_remove_short), 0, false, () -> DlService.remove(this, it));
    }

    private void confirmDelete(DlService.Item it) {
        confirm(R.drawable.ic_delete, getString(R.string.dl_delete_title), getString(R.string.dl_delete_msg), it,
                getString(R.string.cancel), getString(R.string.dl_delete_short), R.drawable.ic_delete, true, () -> {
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
                });
    }

    private void askClear() {
        confirm(R.drawable.ic_delete_sweep, getString(R.string.dl_clear), getString(R.string.dl_clear_ask), null,
                getString(R.string.cancel), getString(R.string.dl_clear), 0, false, () -> DlService.clearFinished(this));
    }

    /** Folder simpanan: Download (lalai), Download/CusRom Browser, atau subfolder lain. */
    private void pickFolder(Store st) {
        String cur = Store.cleanDir(st.str(Store.DL_DIR, ""));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = p.text(this, getString(R.string.dl_save_to), 20, p.on, false);
        t.setPadding(Pal.dp(this, 4), 0, 0, Pal.dp(this, 4));
        col.addView(t);
        TextView s = p.text(this, getString(R.string.dl_save_sub), 13.5f, p.onv, false);
        s.setPadding(Pal.dp(this, 4), 0, 0, Pal.dp(this, 10));
        col.addView(s);
        boolean isApp = "CusRom Browser".equals(cur);
        col.addView(folderOpt(getString(R.string.dl_folder_default), "Download", cur.isEmpty(),
                () -> { st.set(Store.DL_DIR, ""); build(); }));
        col.addView(folderOpt(getString(R.string.dl_folder_app), "Download/CusRom Browser", isApp,
                () -> { st.set(Store.DL_DIR, "CusRom Browser"); build(); }));
        boolean custom = !cur.isEmpty() && !isApp;
        col.addView(folderOpt(getString(R.string.dl_folder_custom), custom ? "Download/" + cur : null, custom,
                () -> customFolder(st)));
        show(col);
    }

    private View folderOpt(String title, String sub, boolean on, Runnable r) {
        android.widget.ImageView end = p.icon(this, R.drawable.ic_check, p.pri, 22);
        end.setVisibility(on ? View.VISIBLE : View.INVISIBLE);
        LinearLayout t = p.tile(this, p.leadIcon(this, R.drawable.ic_folder, on ? p.pc : p.sch, on ? p.onPc : p.onv),
                title, sub, end, () -> { sheet.dismiss(); r.run(); });
        t.setBackground(on ? p.press(this, (p.pc & 0x00FFFFFF) | 0x55000000, 20) : p.press(this, 0, 20));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Pal.dp(this, 4);
        t.setLayoutParams(lp);
        return t;
    }

    private void customFolder(Store st) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = p.text(this, getString(R.string.dl_folder_custom), 20, p.on, false);
        t.setPadding(Pal.dp(this, 4), 0, 0, Pal.dp(this, 14));
        col.addView(t);
        LinearLayout field = new LinearLayout(this);
        field.setGravity(Gravity.CENTER_VERTICAL);
        field.setBackground(Pal.round(this, p.sch, 18));
        field.setPadding(Pal.dp(this, 14), 0, Pal.dp(this, 14), 0);
        TextView pre = p.text(this, "Download/", 15, p.onv, false);
        field.addView(pre);
        android.widget.EditText e = new android.widget.EditText(this);
        e.setSingleLine(true);
        e.setHint(R.string.dl_folder_hint_short);
        e.setText(Store.cleanDir(st.str(Store.DL_DIR, "")));
        e.setSelectAllOnFocus(true);
        e.setTextSize(15);
        e.setTextColor(p.on);
        e.setHintTextColor(p.outline);
        e.setBackground(null);
        e.setPadding(0, Pal.dp(this, 16), 0, Pal.dp(this, 16));
        // landskap: tanpa mod ekstrak skrin penuh papan kekunci (helaian kekal kelihatan)
        e.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        field.addView(e, new LinearLayout.LayoutParams(0, -2, 1));
        col.addView(field, new LinearLayout.LayoutParams(-1, -2));
        TextView hint = p.text(this, getString(R.string.dl_folder_hint), 12.5f, p.onv, false);
        hint.setPadding(Pal.dp(this, 6), Pal.dp(this, 8), 0, 0);
        col.addView(hint);
        Runnable save = () -> {
            st.set(Store.DL_DIR, Store.cleanDir(e.getText().toString()));
            sheet.dismiss();
            build();
        };
        e.setOnEditorActionListener((v, a, ev) -> { save.run(); return true; });
        col.addView(p.sheetButtons(this, getString(R.string.cancel), getString(R.string.save), 0, R.drawable.ic_check,
                () -> sheet.dismiss(), save), new LinearLayout.LayoutParams(-1, -2));
        android.app.Dialog d = show(col);
        if (d.getWindow() != null)
            d.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                    | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        e.requestFocus();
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

    /** Bar kemajuan: peta kepingan (siap = biru, sedang dimuat = oren); tanpa Range = satu bar. */
    private final class Bar extends View {
        final DlService.Item it;
        final Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF r = new RectF();

        Bar(DlService.Item it) { super(DownloadsActivity.this); this.it = it; }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = Pal.dp(getContext(), 10), y = (getHeight() - h) / 2f, rad = h / 2;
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
