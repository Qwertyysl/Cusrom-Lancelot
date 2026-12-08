package my.cusrom.assistant.pc.shell;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import my.cusrom.assistant.R;

/** Menu Mula CusRom: cari, grid semua app (pek ikon Mod PC jika dipilih), Tetapan / kunci / kuasa. */
final class StartMenu {
    private StartMenu() { }

    static View build(Shell s, boolean focusSearch) {
        Context c = s.svc;
        LinearLayout p = Look.col(c);
        int pad = Look.dp(c, 14);
        p.setPadding(pad, pad, pad, Look.dp(c, 10));

        LinearLayout sr = Look.row(c);
        sr.setBackground(Look.round(c, Look.CARD, 99, 0));
        sr.setPadding(Look.dp(c, 12), 0, Look.dp(c, 12), 0);
        sr.addView(Look.icon(c, R.drawable.ic_m_search, Look.TEXT3, 16));
        EditText q = new EditText(c);
        q.setHint(R.string.pcs_search_hint);
        q.setHintTextColor(Look.TEXT3);
        q.setTextColor(Look.TEXT);
        q.setTextSize(14);
        q.setBackground(null);
        q.setSingleLine(true);
        q.setImeOptions(EditorInfo.IME_ACTION_GO);
        q.setPadding(Look.dp(c, 10), 0, 0, 0);
        sr.addView(q, new LinearLayout.LayoutParams(0, Look.dp(c, 40), 1));
        p.addView(sr, new LinearLayout.LayoutParams(-1, Look.dp(c, 40)));

        TextView head = Look.text(c, c.getString(R.string.pcs_all_apps), 13, Look.TEXT, true);
        head.setPadding(Look.dp(c, 4), Look.dp(c, 14), 0, Look.dp(c, 8));
        p.addView(head);

        int cols = c.getResources().getDisplayMetrics().widthPixels >= Look.dp(c, 560) ? 6 : 5;
        GridLayout grid = new GridLayout(c);
        grid.setColumnCount(cols);
        ScrollView sv = new ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(grid);
        int maxH = c.getResources().getDisplayMetrics().heightPixels - s.barH - Look.dp(c, 200);
        int gh = Math.max(Look.dp(c, 200), Math.min(maxH, Look.dp(c, 420)));
        p.addView(sv, new LinearLayout.LayoutParams(-1, gh));

        List<Apps.Entry> all = Apps.all(c);
        List<Apps.Entry> shown = new ArrayList<>();
        Runnable fill = () -> {
            String f = q.getText().toString().trim().toLowerCase(Locale.ROOT);
            grid.removeAllViews();
            shown.clear();
            for (Apps.Entry e : all) if (f.isEmpty() || e.label.toLowerCase(Locale.ROOT).contains(f)) shown.add(e);
            for (Apps.Entry e : shown) grid.addView(cell(s, e, cols));
            head.setText(f.isEmpty() ? c.getString(R.string.pcs_all_apps)
                    : shown.isEmpty() ? c.getString(R.string.pcs_no_match) : c.getString(R.string.pcs_results));
        };
        q.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence a, int b, int d, int e) { }
            @Override public void onTextChanged(CharSequence a, int b, int d, int e) { }
            @Override public void afterTextChanged(Editable e) { fill.run(); }
        });
        q.setOnEditorActionListener((v, id, ev) -> {
            boolean go = id == EditorInfo.IME_ACTION_GO
                    || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER && ev.getAction() == KeyEvent.ACTION_DOWN);
            if (go && !shown.isEmpty()) s.onApp(shown.get(0));
            return go;
        });
        fill.run();

        // baris bawah: profil · kunci skrin · tetapan · kuasa
        LinearLayout ft = Look.row(c);
        ft.setPadding(Look.dp(c, 2), Look.dp(c, 10), 0, 0);
        View div = new View(c);
        div.setBackgroundColor(Look.BORDER);
        p.addView(div, new LinearLayout.LayoutParams(-1, Math.max(1, Look.dp(c, 1))));
        TextView av = Look.text(c, "C", 12, Look.ON_ACCENT, true);
        av.setGravity(Gravity.CENTER);
        av.setBackground(Look.round(c, Look.ACCENT, 99, 0));
        ft.addView(av, new LinearLayout.LayoutParams(Look.dp(c, 26), Look.dp(c, 26)));
        TextView name = Look.text(c, "CusRom", 13, Look.TEXT2, false);
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(0, -2, 1);
        nl.leftMargin = Look.dp(c, 8);
        ft.addView(name, nl);
        ft.addView(action(c, R.drawable.ic_m_lock, R.string.pcs_lock,
                () -> s.global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN, 150)));
        ft.addView(action(c, R.drawable.ic_m_settings, R.string.pcs_settings,
                () -> s.startActivity(new Intent(Settings.ACTION_SETTINGS))));
        ft.addView(action(c, R.drawable.ic_m_power, R.string.pcs_power,
                () -> s.global(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG, 150)));
        p.addView(ft);

        if (focusSearch) {
            q.requestFocus();
            q.postDelayed(() -> c.getSystemService(InputMethodManager.class).showSoftInput(q, 0), 120);
        }
        return p;
    }

    private static View cell(Shell s, Apps.Entry e, int cols) {
        Context c = s.svc;
        LinearLayout v = Look.col(c);
        v.setGravity(Gravity.CENTER_HORIZONTAL);
        v.setPadding(Look.dp(c, 2), Look.dp(c, 8), Look.dp(c, 2), Look.dp(c, 6));
        v.setBackground(Look.press(c, 0, 10));
        ImageView i = new ImageView(c);
        i.setImageDrawable(e.icon);
        v.addView(i, new LinearLayout.LayoutParams(Look.dp(c, 38), Look.dp(c, 38)));
        TextView t = Look.text(c, e.label, 11, Look.TEXT2, false);
        t.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-1, -2);
        tl.topMargin = Look.dp(c, 5);
        v.addView(t, tl);
        v.setOnClickListener(x -> s.onApp(e));
        v.setOnLongClickListener(x -> {
            boolean now = Apps.togglePin(c, e);
            Toast.makeText(c, now ? R.string.pcs_pinned : R.string.pcs_unpinned, Toast.LENGTH_SHORT).show();
            s.scheduleApps();
            return true;
        });
        GridLayout.LayoutParams gl = new GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED),
                GridLayout.spec(GridLayout.UNDEFINED, 1f));
        gl.width = 0;
        v.setLayoutParams(gl);
        return v;
    }

    private static View action(Context c, int icon, int desc, Runnable r) {
        FrameLayout f = new FrameLayout(c);
        f.addView(Look.icon(c, icon, Look.TEXT2, 18), new FrameLayout.LayoutParams(Look.dp(c, 18), Look.dp(c, 18), Gravity.CENTER));
        f.setBackground(Look.press(c, 0, 8));
        f.setContentDescription(c.getString(desc));
        f.setOnClickListener(v -> r.run());
        f.setLayoutParams(new LinearLayout.LayoutParams(Look.dp(c, 36), Look.dp(c, 36)));
        return f;
    }
}
