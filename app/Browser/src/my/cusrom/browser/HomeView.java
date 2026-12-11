package my.cusrom.browser;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/**
 * Laman utama: ikon jenama, pil carian, dail laju 4 lajur (landskap: panel kiri + 6 lajur),
 * kad statistik tonal. Edit: tekan lama kad = ubah; mod Edit = buang (–) dan seret untuk susun.
 */
@SuppressLint("ViewConstructor")
final class HomeView extends ScrollView {
    static final int MAX = 12;
    private static final int[] TILE = {0xFFD93025, 0xFF1A73E8, 0xFF0F9D58, 0xFF5865F2, 0xFF6F42C1,
            0xFFE37400, 0xFF00897B, 0xFFC2185B};

    interface Host {
        void open(String url);
        /** Ketik pil carian: fokus bar alamat. */
        void search();
        /** Tab semasa ialah tab penyamaran. */
        boolean incognito();
    }

    private final Pal p;
    private final Store st;
    private final Host host;
    private boolean edit;
    private List<Store.Dial> dials;
    private FrameLayout grid;
    private final List<View> cells = new ArrayList<>();
    private int cols, cellW, cellH, gap;

    HomeView(Context c, Pal p, Store st, Host host) {
        super(c);
        this.p = p;
        this.st = st;
        this.host = host;
        setFillViewport(true);
        setBackgroundColor(p.bg);
        build();
    }

    void build() {
        removeAllViews();
        Context c = getContext();
        dials = st.dials();
        boolean land = Pal.land(c);
        int pad = Pal.dp(c, land ? 24 : 18);
        if (host.incognito()) { buildIncognito(c, land, pad); return; }
        LinearLayout outer = new LinearLayout(c);
        outer.setOrientation(land ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        outer.setPadding(pad, Pal.dp(c, land ? 12 : 22), pad, Pal.dp(c, 16));

        // jenama (ikon CusRom Browser kekal seperti dahulu)
        LinearLayout brand = new LinearLayout(c);
        brand.setOrientation(LinearLayout.VERTICAL);
        brand.setGravity(Gravity.CENTER_HORIZONTAL);
        ImageView logo = new ImageView(c);
        logo.setImageResource(R.drawable.ic_brand);
        brand.addView(logo, new LinearLayout.LayoutParams(Pal.dp(c, land ? 72 : 84), Pal.dp(c, land ? 72 : 84)));
        if (!land) {
            TextView t = p.text(c, c.getString(R.string.app_name), 22, p.on, false);
            t.setPadding(0, Pal.dp(c, 6), 0, Pal.dp(c, 18));
            brand.addView(t);
        }

        LinearLayout stats = new LinearLayout(c);
        stats.setOrientation(land ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        stats.addView(stat(c, R.drawable.ic_shield_ok, fmtCount(st.blockedWeek()), c.getString(R.string.stat_blocked),
                p.greenC, p.onGreenC), statLp(land, true));
        stats.addView(stat(c, R.drawable.ic_saver, DlService.fmtSize(st.savedMonth()), c.getString(R.string.stat_saved),
                p.pc, p.onPc), statLp(land, false));

        LinearLayout main = new LinearLayout(c);
        main.setOrientation(LinearLayout.VERTICAL);
        if (!land) {
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, Pal.dp(c, 56));
            sl.bottomMargin = Pal.dp(c, 18);
            main.addView(searchPill(c), sl);
        }
        LinearLayout head = new LinearLayout(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Pal.dp(c, 4), 0, 0, Pal.dp(c, 8));
        TextView ht = p.text(c, c.getString(edit ? R.string.dial_drag : R.string.speed_dial), 14, p.pri, true);
        head.addView(ht, new LinearLayout.LayoutParams(0, -2, 1));
        ImageView ed = p.iconBtn(c, edit ? R.drawable.ic_check : R.drawable.ic_edit,
                c.getString(edit ? R.string.done : R.string.edit), edit ? p.pc : p.sch, edit ? p.onPc : p.onv, 40);
        ed.setOnClickListener(v -> { edit = !edit; build(); });
        head.addView(ed);
        main.addView(head);

        cols = land ? 6 : 4;
        gap = Pal.dp(c, 8);
        int avail = c.getResources().getDisplayMetrics().widthPixels - 2 * pad - (land ? Pal.dp(c, 220) + pad : 0);
        cellW = (avail - gap * (cols - 1)) / cols;
        cellH = Pal.dp(c, 92);
        grid = new FrameLayout(c);
        grid.setClipChildren(false);
        cells.clear();
        int n = dials.size() + (dials.size() < MAX && !edit ? 1 : 0);
        for (int i = 0; i < dials.size(); i++) cells.add(card(c, i));
        if (n > dials.size()) cells.add(addCard(c));
        for (int i = 0; i < cells.size(); i++) {
            View v = cells.get(i);
            grid.addView(v, new FrameLayout.LayoutParams(cellW, cellH));
            place(v, i);
        }
        int rows = (cells.size() + cols - 1) / cols;
        main.addView(grid, new LinearLayout.LayoutParams(-1, Math.max(1, rows) * (cellH + gap)));

        if (land) {
            LinearLayout side = new LinearLayout(c);
            side.setOrientation(LinearLayout.VERTICAL);
            side.setGravity(Gravity.CENTER_HORIZONTAL);
            side.addView(brand);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
            slp.topMargin = Pal.dp(c, 12);
            side.addView(stats, slp);
            outer.addView(side, new LinearLayout.LayoutParams(Pal.dp(c, 220), -2));
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, -2, 1);
            mlp.leftMargin = pad;
            outer.addView(main, mlp);
        } else {
            outer.addView(brand, new LinearLayout.LayoutParams(-1, -2));
            outer.addView(main);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
            slp.topMargin = Pal.dp(c, 8);
            outer.addView(stats, slp);
        }
        addView(outer, new LayoutParams(-1, -2));
    }

    /** Pil carian laman utama: membuka bar alamat (papan kekunci terus keluar). */
    private View searchPill(Context c) {
        LinearLayout pill = new LinearLayout(c);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(Pal.dp(c, 18), 0, Pal.dp(c, 18), 0);
        pill.setBackground(p.press(c, p.sch, 28));
        pill.addView(p.icon(c, R.drawable.ic_search, p.onv, 24));
        TextView hint = p.text(c, c.getString(R.string.url_hint), 16, p.onv, false);
        hint.setPadding(Pal.dp(c, 14), 0, 0, 0);
        pill.addView(hint);
        pill.setOnClickListener(v -> host.search());
        return pill;
    }

    /** Laman utama tab penyamaran: penerangan ringkas apa yang tidak disimpan. */
    private void buildIncognito(Context c, boolean land, int pad) {
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(pad, Pal.dp(c, land ? 16 : 48), pad, pad);
        ImageView ic = p.icon(c, R.drawable.ic_incognito, p.on, 72);
        ic.setScaleX(1.6f);
        ic.setScaleY(1.6f);
        ic.setBackground(Pal.round(c, p.sch, 36));
        col.addView(ic, new LinearLayout.LayoutParams(Pal.dp(c, 72), Pal.dp(c, 72)));
        TextView t = p.text(c, c.getString(R.string.incognito_title), 24, p.on, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, Pal.dp(c, 18), 0, Pal.dp(c, 8));
        col.addView(t);
        TextView s = p.text(c, c.getString(R.string.incognito_sub), 14, p.onv, false);
        s.setGravity(Gravity.CENTER);
        s.setMaxWidth(Pal.dp(c, 420));
        col.addView(s);
        if (!land) {
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, Pal.dp(c, 56));
            sl.topMargin = Pal.dp(c, 28);
            col.addView(searchPill(c), sl);
        }
        addView(col, new LayoutParams(-1, -2));
    }

    private LinearLayout.LayoutParams statLp(boolean land, boolean first) {
        LinearLayout.LayoutParams lp = land ? new LinearLayout.LayoutParams(-1, -2) : new LinearLayout.LayoutParams(0, -2, 1);
        if (!first) {
            if (land) lp.topMargin = Pal.dp(getContext(), 10); else lp.leftMargin = Pal.dp(getContext(), 10);
        }
        return lp;
    }

    /** Kad statistik tonal: ikon, angka besar, label. */
    private View stat(Context c, int icon, String big, String label, int bg, int fg) {
        LinearLayout s = new LinearLayout(c);
        s.setOrientation(LinearLayout.VERTICAL);
        s.setPadding(Pal.dp(c, 16), Pal.dp(c, 14), Pal.dp(c, 16), Pal.dp(c, 14));
        s.setBackground(Pal.round(c, bg, 24));
        ImageView i = p.icon(c, icon, fg, 24);
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(Pal.dp(c, 24), Pal.dp(c, 24));
        il.bottomMargin = Pal.dp(c, 10);
        s.addView(i, il);
        s.addView(p.text(c, big, 26, fg, false));
        TextView l = p.text(c, label, 12.5f, fg, false);
        l.setAlpha(0.85f);
        s.addView(l);
        return s;
    }

    private static String fmtCount(int n) {
        return String.format(java.util.Locale.getDefault(), "%,d", n);
    }

    private void place(View v, int i) {
        v.setTranslationX((i % cols) * (cellW + gap));
        v.setTranslationY((i / cols) * (cellH + gap));
    }

    private View card(Context c, int i) {
        Store.Dial d = dials.get(i);
        FrameLayout f = new FrameLayout(c);
        f.setClipChildren(false);
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(0, Pal.dp(c, 4), 0, 0);
        box.setBackground(p.press(c, 0, 18));
        box.addView(favicon(c, d), new LinearLayout.LayoutParams(Pal.dp(c, 56), Pal.dp(c, 56)));
        TextView name = p.text(c, d.name, 12.5f, p.on, false);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setGravity(Gravity.CENTER);
        name.setPadding(Pal.dp(c, 4), Pal.dp(c, 8), Pal.dp(c, 4), 0);
        box.addView(name, new LinearLayout.LayoutParams(-1, -2));
        f.addView(box, new FrameLayout.LayoutParams(-1, -1));
        if (edit) {
            ImageView x = p.icon(c, R.drawable.ic_close, p.bg, 22);
            x.setScaleX(0.75f);
            x.setScaleY(0.75f);
            x.setBackground(Pal.round(c, p.on, 11));
            x.setContentDescription(c.getString(R.string.remove));
            FrameLayout.LayoutParams xl = new FrameLayout.LayoutParams(Pal.dp(c, 22), Pal.dp(c, 22), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            xl.leftMargin = Pal.dp(c, 28);
            f.addView(x, xl);
            x.setOnClickListener(v -> { dials.remove(i); st.saveDials(dials); build(); });
            box.setOnTouchListener(new Drag(f, i));
        } else {
            box.setOnClickListener(v -> host.open(d.url));
            box.setOnLongClickListener(v -> { editDialog(i); return true; });
        }
        return f;
    }

    private View favicon(Context c, Store.Dial d) {
        Bitmap b = Icons.load(c, d.url);
        if (b != null) {
            ImageView iv = new ImageView(c);
            iv.setImageBitmap(b);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setPadding(Pal.dp(c, 6), Pal.dp(c, 6), Pal.dp(c, 6), Pal.dp(c, 6));
            iv.setPadding(Pal.dp(c, 12), Pal.dp(c, 12), Pal.dp(c, 12), Pal.dp(c, 12));
            iv.setBackground(Pal.round(c, p.sch, 18));
            iv.setClipToOutline(true);
            return iv;
        }
        String n = d.name.isEmpty() ? "?" : d.name.substring(0, 1).toUpperCase();
        TextView t = p.text(c, n, 20, 0xFFFFFFFF, true);
        t.setGravity(Gravity.CENTER);
        String h = Uri.parse(d.url).getHost();
        int col = TILE[Math.abs((h == null ? d.name : h).hashCode()) % TILE.length];
        t.setBackground(Pal.round(c, col, 18));
        return t;
    }

    private View addCard(Context c) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(0, Pal.dp(c, 4), 0, 0);
        box.setBackground(p.press(c, 0, 18));
        ImageView plus = p.icon(c, R.drawable.ic_add, p.onv, 56);
        GradientDrawable g = Pal.round(c, 0, 18);
        g.setStroke(Pal.dp(c, 1.5f), p.outline, Pal.dp(c, 5), Pal.dp(c, 4));
        plus.setBackground(g);
        box.addView(plus);
        TextView t = p.text(c, c.getString(R.string.add), 12.5f, p.on, false);
        t.setPadding(0, Pal.dp(c, 8), 0, 0);
        box.addView(t);
        box.setOnClickListener(v -> editDialog(-1));
        return box;
    }

    /** Helaian edit pintasan: nama + alamat, Buang / Simpan. i = -1 untuk tambah baharu. */
    void editDialog(int i) {
        editDialog(i, null, null);
    }

    void editDialog(int i, String presetName, String presetUrl) {
        Context c = getContext();
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(p.text(c, c.getString(i < 0 ? R.string.add_shortcut : R.string.edit_shortcut), 18, p.on, true));
        EditText name = field(c, c.getString(R.string.name), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        EditText url = field(c, c.getString(R.string.address), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        if (i >= 0) { name.setText(dials.get(i).name); url.setText(dials.get(i).url); }
        else { if (presetName != null) name.setText(presetName); if (presetUrl != null) url.setText(presetUrl); }
        col.addView(name);
        col.addView(url);
        LinearLayout btns = new LinearLayout(c);
        btns.setGravity(Gravity.END);
        btns.setPadding(0, Pal.dp(c, 14), 0, 0);
        Dialog[] dlg = new Dialog[1];
        if (i >= 0) {
            TextView rm = p.button(c, c.getString(R.string.remove), false);
            rm.setOnClickListener(v -> { dials.remove(i); st.saveDials(dials); dlg[0].dismiss(); build(); });
            btns.addView(rm);
        }
        TextView save = p.button(c, c.getString(R.string.save), true);
        save.setOnClickListener(v -> {
            String u = url.getText().toString().trim();
            String n = name.getText().toString().trim();
            if (u.isEmpty()) return;
            if (!u.contains("://")) u = "https://" + u;
            if (n.isEmpty()) { String h = Uri.parse(u).getHost(); n = h == null ? u : h.replaceFirst("^www\\.", ""); }
            if (i >= 0) { dials.get(i).name = n; dials.get(i).url = u; }
            else if (dials.size() < MAX) dials.add(new Store.Dial(n, u));
            st.saveDials(dials);
            dlg[0].dismiss();
            build();
        });
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-2, -2);
        sl.leftMargin = Pal.dp(c, 8);
        btns.addView(save, sl);
        col.addView(btns);
        dlg[0] = p.sheet(c, col);
        dlg[0].show();
    }

    private EditText field(Context c, String hint, int type) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setInputType(type);
        e.setSingleLine(true);
        e.setTextColor(p.on);
        e.setHintTextColor(p.onv);
        e.setBackground(Pal.round(c, p.bg, 14));
        e.setPadding(Pal.dp(c, 16), Pal.dp(c, 14), Pal.dp(c, 16), Pal.dp(c, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Pal.dp(c, 10);
        e.setLayoutParams(lp);
        return e;
    }

    /** Seret kad dalam mod Edit: kad mengikut jari, dilepas = susunan baharu. */
    private final class Drag implements OnTouchListener {
        final View cell;
        final int from;
        float dx, dy;

        Drag(View cell, int from) { this.cell = cell; this.from = from; }

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    dx = e.getRawX() - cell.getTranslationX();
                    dy = e.getRawY() - cell.getTranslationY();
                    cell.bringToFront();
                    cell.animate().scaleX(1.06f).scaleY(1.06f).setDuration(120).start();
                    requestDisallowInterceptTouchEvent(true);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    cell.setTranslationX(e.getRawX() - dx);
                    cell.setTranslationY(e.getRawY() - dy);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    requestDisallowInterceptTouchEvent(false);
                    int c = Math.round(cell.getTranslationX() / (cellW + gap));
                    int r = Math.round(cell.getTranslationY() / (cellH + gap));
                    int to = Math.max(0, Math.min(dials.size() - 1, r * cols + Math.max(0, Math.min(cols - 1, c))));
                    if (to != from) {
                        Store.Dial d = dials.remove(from);
                        dials.add(to, d);
                        st.saveDials(dials);
                    }
                    build();
                    return true;
                default:
                    return false;
            }
        }
    }

    List<Store.Dial> dials() { return dials; }
}
