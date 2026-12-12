package my.cusrom.assistant.dns;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.database.ContentObserver;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.format.Formatter;
import android.util.ArrayMap;
import android.util.Log;
import android.util.SizeF;
import android.view.View;
import android.widget.RemoteViews;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Locale;
import java.util.Map;
import my.cusrom.assistant.R;

/**
 * Widget DNS skrin utama: A (2x2) jumlah disekat hari ini, B (4x2) tambah carta 7 hari.
 * Warna ikut tema sistem (warna dinamik). Dikemas kini setiap 30 minit oleh pelancar, dan
 * bila statistik / mod DNS berubah (pemerhati dalam servis pembantu, dihadkan 1 minit).
 */
public class DnsWidget extends AppWidgetProvider {
    private static final String TAG = "CusRomDns";

    /** 4x2: kelas berasingan supaya pelancar menyenaraikan dua saiz. */
    public static final class Wide extends DnsWidget {
        @Override boolean wide() { return true; }
    }

    boolean wide() { return false; }

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        for (int id : ids) push(c, m, id, wide());
    }

    @Override
    public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m, int id, Bundle o) {
        push(c, m, id, wide());
    }

    /** Kemas kini semua widget DNS yang diletak. */
    public static void updateAll(Context c) {
        try {
            AppWidgetManager m = AppWidgetManager.getInstance(c);
            if (m == null) return;
            for (int id : m.getAppWidgetIds(new ComponentName(c, DnsWidget.class))) push(c, m, id, false);
            for (int id : m.getAppWidgetIds(new ComponentName(c, Wide.class))) push(c, m, id, true);
        } catch (Exception e) { Log.w(TAG, "widget", e); }
    }

    private static void push(Context c, AppWidgetManager m, int id, boolean wide) {
        long[][] d = Dns.days(c, 7);
        // Satu RemoteViews bagi setiap saiz yang pelancar laporkan (potret dan landskap),
        // supaya carta dilukis tepat pada ruang sebenar dalam kedua-dua orientasi.
        Bundle o = m.getAppWidgetOptions(id);
        ArrayList<SizeF> sizes = o == null ? null
                : o.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF.class);
        if (sizes == null || sizes.isEmpty()) {
            sizes = new ArrayList<>();
            int w = o == null ? 0 : o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0);
            int h = o == null ? 0 : o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0);
            sizes.add(new SizeF(w > 0 ? w : (wide ? 300 : 150), h > 0 ? h : 160));
        }
        Map<SizeF, RemoteViews> map = new ArrayMap<>();
        for (SizeF sz : sizes) {
            if (map.size() >= 4) break;
            if (!map.containsKey(sz)) map.put(sz, views(c, d, wide, sz.getWidth(), sz.getHeight()));
        }
        m.updateAppWidget(id, new RemoteViews(map));
    }

    private static RemoteViews views(Context c, long[][] d, boolean wide, float wdp, float hdp) {
        RemoteViews v = new RemoteViews(c.getPackageName(), wide ? R.layout.dns_widget_wide : R.layout.dns_widget_small);
        long today = d[6][1];
        NumberFormat nf = NumberFormat.getInstance();
        String mode = Dns.mode(c);
        v.setTextViewText(R.id.w_mode, "off".equals(mode) ? c.getString(R.string.dns_w_off) : Dns.label(c));
        v.setTextViewText(R.id.w_count, nf.format(today));
        String saved = Formatter.formatShortFileSize(c, today * Dns.KB_PER_BLOCK * 1024L);
        v.setTextViewText(R.id.w_saved, c.getString(wide ? R.string.dns_w_saved : R.string.dns_w_saved_short, saved));
        float dens = c.getResources().getDisplayMetrics().density;
        float fs = c.getResources().getConfiguration().fontScale;
        float cw, ch;
        if (wide) {
            long week = 0;
            for (long[] x : d) week += x[1];
            v.setTextViewText(R.id.w_week, c.getString(R.string.dns_w_week, nf.format(week)));
            // padding 14+14, jarak lajur 14, nisbah lajur 1 : 1.3; teks minggu ~16sp + 6dp
            cw = (wdp - 42) * 1.3f / 2.3f;
            ch = hdp - 28 - 17 * fs - 6;
        } else {
            // padding 14+14, cip 26, jarak 10, nombor 40sp, baris teks ~16sp + 2, jarak carta 8
            cw = wdp - 28;
            ch = hdp - 28 - 26 - 10 - 47 * fs - 18 * fs - 8;
        }
        if (cw >= 60 && ch >= 18) {
            v.setViewVisibility(R.id.w_chart, View.VISIBLE);
            v.setImageViewBitmap(R.id.w_chart, chart(c, d, (int) (cw * dens), (int) (ch * dens), dens, wide));
        } else {
            v.setViewVisibility(R.id.w_chart, View.GONE);
        }
        Intent open = new Intent(c, DnsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        v.setOnClickPendingIntent(R.id.w_root, PendingIntent.getActivity(c, wide ? 2 : 1, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        return v;
    }

    /** Carta bar 7 hari: hari ini warna penuh, hari lain pudar; label hari di bawah (4x2 sahaja). */
    private static Bitmap chart(Context c, long[][] d, int w, int h, float dens, boolean labels) {
        // hadkan saiz (memori RemoteViews)
        float k = Math.min(1f, 520f / Math.max(w, h));
        w = Math.max(1, (int) (w * k));
        h = Math.max(1, (int) (h * k));
        dens *= k;
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        int accent = c.getColor(R.color.dns_w_accent), dim = c.getColor(R.color.dns_w_dim);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        t.setColor(dim);
        t.setTextSize(10 * dens * c.getResources().getConfiguration().fontScale);
        t.setTextAlign(Paint.Align.CENTER);
        float label = labels ? t.getTextSize() + 5 * dens : 0, area = h - label;
        long max = 1;
        for (long[] x : d) max = Math.max(max, x[1]);
        float slot = w / 7f, bw = Math.min(slot * 0.72f, 28 * dens), r = Math.min(bw / 2, 7 * dens);
        Calendar day = Calendar.getInstance();
        day.add(Calendar.DAY_OF_MONTH, -6);
        Paint.FontMetrics fm = t.getFontMetrics();
        for (int i = 0; i < 7; i++) {
            float cx = slot * i + slot / 2;
            float bh = Math.max(2 * r, area * d[i][1] / (float) max);
            p.setColor(i == 6 ? accent : (accent & 0x00FFFFFF) | 0x40000000);
            cv.drawRoundRect(new RectF(cx - bw / 2, area - bh, cx + bw / 2, area), r, r, p);
            if (labels) {
                String n = day.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.SHORT, Locale.getDefault());
                t.setColor(i == 6 ? accent : dim);
                t.setFakeBoldText(i == 6);
                cv.drawText(n == null || n.isEmpty() ? "" : n.substring(0, 1), cx, h - fm.descent, t);
            }
            day.add(Calendar.DAY_OF_MONTH, 1);
        }
        return b;
    }

    // ------------------------------------------------------------------ pemerhati

    private static ContentObserver observer;
    private static long lastPush;

    /** Dipanggil oleh servis pembantu (sentiasa hidup): kemas kini widget bila data berubah. */
    public static void attach(Context c) {
        if (observer != null) return;
        Context app = c.getApplicationContext();
        Handler h = new Handler(Looper.getMainLooper());
        Runnable run = () -> { lastPush = SystemClock.uptimeMillis(); updateAll(app); };
        observer = new ContentObserver(h) {
            @Override public void onChange(boolean self) {
                h.removeCallbacks(run);
                long wait = Math.max(0, 60_000 - (SystemClock.uptimeMillis() - lastPush));
                h.postDelayed(run, wait);
            }
        };
        try {
            app.getContentResolver().registerContentObserver(Settings.Global.getUriFor(Dns.STATS), false, observer);
            app.getContentResolver().registerContentObserver(Settings.Global.getUriFor(Dns.MODE), false, observer);
            app.getContentResolver().registerContentObserver(Settings.Global.getUriFor(Dns.SPEC), false, observer);
        } catch (Exception e) { Log.w(TAG, "pemerhati widget", e); }
        h.post(run);
    }

    public static void detach(Context c) {
        if (observer == null) return;
        try { c.getApplicationContext().getContentResolver().unregisterContentObserver(observer); } catch (Exception ignored) { }
        observer = null;
    }
}
