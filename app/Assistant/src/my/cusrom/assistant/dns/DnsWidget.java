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
import android.util.Log;
import android.widget.RemoteViews;
import java.text.NumberFormat;
import java.util.Calendar;
import java.util.Locale;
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
        RemoteViews v = new RemoteViews(c.getPackageName(), wide ? R.layout.dns_widget_wide : R.layout.dns_widget_small);
        long[][] d = Dns.days(c, 7);
        long today = d[6][1];
        NumberFormat nf = NumberFormat.getInstance();
        String mode = Dns.mode(c);
        v.setTextViewText(R.id.w_mode, "off".equals(mode) ? c.getString(R.string.dns_w_off) : Dns.label(c));
        v.setTextViewText(R.id.w_count, nf.format(today));
        v.setTextViewText(R.id.w_saved, c.getString(R.string.dns_w_saved,
                Formatter.formatShortFileSize(c, today * Dns.KB_PER_BLOCK * 1024L)));
        if (wide) {
            long week = 0;
            for (long[] x : d) week += x[1];
            v.setTextViewText(R.id.w_week, c.getString(R.string.dns_w_week, nf.format(week)));
            Bundle o = m.getAppWidgetOptions(id);
            float dens = c.getResources().getDisplayMetrics().density;
            int wdp = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 300);
            int hdp = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 140);
            int cw = (int) (Math.max(120, (wdp - 44) * 1.3f / 2.3f) * dens);
            int ch = (int) (Math.max(50, hdp - 32 - 24) * dens);
            v.setImageViewBitmap(R.id.w_chart, chart(c, d, cw, ch, dens));
        }
        Intent open = new Intent(c, DnsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        v.setOnClickPendingIntent(R.id.w_root, PendingIntent.getActivity(c, wide ? 2 : 1, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        m.updateAppWidget(id, v);
    }

    /** Carta bar 7 hari: hari ini warna penuh, hari lain pudar; label hari di bawah. */
    private static Bitmap chart(Context c, long[][] d, int w, int h, float dens) {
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
        t.setTextSize(10 * dens);
        t.setTextAlign(Paint.Align.CENTER);
        float label = 14 * dens, top = 2 * dens, area = h - label - top;
        long max = 1;
        for (long[] x : d) max = Math.max(max, x[1]);
        float slot = w / 7f, bw = Math.min(slot * 0.56f, 18 * dens), r = bw / 2;
        Calendar day = Calendar.getInstance();
        day.add(Calendar.DAY_OF_MONTH, -6);
        for (int i = 0; i < 7; i++) {
            float cx = slot * i + slot / 2;
            float bh = Math.max(bw, area * d[i][1] / (float) max);
            p.setColor(i == 6 ? accent : (accent & 0x00FFFFFF) | 0x59000000);
            cv.drawRoundRect(new RectF(cx - bw / 2, top + area - bh, cx + bw / 2, top + area), r, r, p);
            String n = day.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.SHORT, Locale.getDefault());
            cv.drawText(n == null ? "" : n.substring(0, 1), cx, h - 2 * dens, t);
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
