package my.cusrom.browser;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.text.DateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;

/** Sejarah: carian, dikumpul ikut hari, buang satu atau semua. */
public final class HistoryActivity extends Activity {
    private Pal p;
    private LinearLayout list;
    private String query = "";
    private final Handler h = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        build();
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        Pal.reflow(this);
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
        ImageView clear = p.iconBtn(this, R.drawable.ic_delete_sweep, getString(R.string.history_clear), 0, p.onv, 48);
        clear.setOnClickListener(v -> askClear());
        root.addView(p.pageHeader(this, getString(R.string.history), clear));

        int pad = Pal.dp(this, 16);
        int side = Pal.land(this) ? Math.max(0, (getResources().getDisplayMetrics().widthPixels - Pal.dp(this, 640)) / 2) : 0;
        EditText q = new EditText(this);
        q.setSingleLine(true);
        q.setHint(R.string.history_search);
        q.setText(query);
        q.setTextSize(15);
        q.setTextColor(p.on);
        q.setHintTextColor(p.onv);
        q.setBackground(Pal.round(this, p.sch, 28));
        q.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0);
        q.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(p.onv));
        q.setCompoundDrawablePadding(Pal.dp(this, 12));
        q.setPadding(Pal.dp(this, 16), 0, Pal.dp(this, 16), 0);
        q.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable e) {
                query = e.toString();
                h.removeCallbacks(reload);
                h.postDelayed(reload, 150);
            }
        });
        LinearLayout.LayoutParams ql = new LinearLayout.LayoutParams(-1, Pal.dp(this, 52));
        ql.leftMargin = ql.rightMargin = pad + side;
        ql.bottomMargin = Pal.dp(this, 4);
        root.addView(q, ql);

        ScrollView sv = new ScrollView(this);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(pad + side, 0, pad + side, pad);
        sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        reload.run();
    }

    private final Runnable reload = () -> {
        String q = query;
        History.IO.execute(() -> {
            List<History.Entry> all = History.of(this).list(q, 400);
            h.post(() -> { if (q.equals(query)) render(all); });
        });
    };

    private void render(List<History.Entry> all) {
        list.removeAllViews();
        if (all.isEmpty()) {
            TextView e = p.text(this, getString(R.string.history_empty), 14, p.onv, false);
            e.setPadding(Pal.dp(this, 4), Pal.dp(this, 24), 0, 0);
            list.addView(e);
            return;
        }
        String day = null;
        LinearLayout card = null;
        DateFormat tf = android.text.format.DateFormat.getTimeFormat(this);
        for (History.Entry en : all) {
            String d = dayLabel(en.time);
            if (!d.equals(day)) {
                day = d;
                TextView s = p.text(this, d, 14, p.pri, true);
                s.setPadding(Pal.dp(this, 4), Pal.dp(this, 16), 0, Pal.dp(this, 8));
                list.addView(s);
                card = p.card(this, false);
                card.setPadding(Pal.dp(this, 12), Pal.dp(this, 4), Pal.dp(this, 4), Pal.dp(this, 4));
                list.addView(card);
            }
            card.addView(item(en, tf.format(new Date(en.time))));
        }
    }

    private View item(History.Entry en, String time) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, Pal.dp(this, 8), 0, Pal.dp(this, 8));
        r.setBackground(p.press(this, 0, 14));
        Bitmap b = Icons.load(this, en.url);
        ImageView ic;
        if (b != null) {
            ic = new ImageView(this);
            ic.setImageBitmap(b);
            ic.setScaleType(ImageView.ScaleType.FIT_CENTER);
            ic.setPadding(Pal.dp(this, 6), Pal.dp(this, 6), Pal.dp(this, 6), Pal.dp(this, 6));
            ic.setBackground(Pal.round(this, p.bg, 12));
        } else {
            ic = p.icon(this, R.drawable.ic_globe, p.onv, 40);
            ic.setBackground(Pal.round(this, p.bg, 12));
        }
        r.addView(ic, new LinearLayout.LayoutParams(Pal.dp(this, 40), Pal.dp(this, 40)));
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.setPadding(Pal.dp(this, 14), 0, Pal.dp(this, 4), 0);
        String host = Uri.parse(en.url).getHost();
        TextView a = p.text(this, en.title == null || en.title.isEmpty() ? en.url : en.title, 15, p.on, false);
        a.setSingleLine(true);
        a.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tx.addView(a);
        TextView s = p.text(this, (host == null ? en.url : host.replaceFirst("^www\\.", "")) + " · " + time, 12.5f, p.onv, false);
        s.setSingleLine(true);
        s.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tx.addView(s);
        r.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
        ImageView x = p.iconBtn(this, R.drawable.ic_close, getString(R.string.remove), 0, p.onv, 40);
        x.setOnClickListener(v -> History.IO.execute(() -> { History.of(this).delete(en.id); h.post(reload); }));
        r.addView(x);
        r.setOnClickListener(v -> {
            startActivity(new Intent(this, BrowserActivity.class).setAction(BrowserActivity.ACT_OPEN)
                    .setData(Uri.parse(en.url)));
            finish();
        });
        return r;
    }

    private String dayLabel(long t) {
        if (DateUtils.isToday(t)) return getString(R.string.today);
        if (DateUtils.isToday(t + DateUtils.DAY_IN_MILLIS)) return getString(R.string.yesterday);
        Calendar c = Calendar.getInstance();
        int y = c.get(Calendar.YEAR);
        c.setTimeInMillis(t);
        int flags = DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_WEEKDAY
                | (c.get(Calendar.YEAR) == y ? DateUtils.FORMAT_NO_YEAR : DateUtils.FORMAT_SHOW_YEAR);
        return DateUtils.formatDateTime(this, t, flags);
    }

    private void askClear() {
        p.dialog(this, R.drawable.ic_delete_sweep, getString(R.string.history_clear), getString(R.string.history_clear_ask),
                getString(R.string.cancel), getString(R.string.clear), null,
                () -> History.IO.execute(() -> { History.of(this).clear(); h.post(reload); })).show();
    }
}
