package my.cusrom.assistant.update;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.format.Formatter;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import my.cusrom.assistant.R;
import my.cusrom.assistant.ui.Ui;

/**
 * Butiran sambungan muat turun OTA dari enjin (Settings.Global cusrom_ota_conns, format
 * ChunkDownloader.snapshot): peta kepingan dan satu baris setiap sambungan.
 */
final class ConnView extends LinearLayout {
    /** Ringkasan dari baris pertama "v1 siap jumlah cubaan pautanBaharu" + bilangan sambungan aktif. */
    static final class Snap {
        int done, total, retries, relinks, active;
        String map = "";
        String[][] workers = new String[0][];
    }

    static Snap parse(String v) {
        if (v == null || !v.startsWith("v1 ")) return null;
        try {
            String[] l = v.split("\n");
            String[] h = l[0].split(" ");
            Snap s = new Snap();
            s.done = Integer.parseInt(h[1]);
            s.total = Integer.parseInt(h[2]);
            s.retries = Integer.parseInt(h[3]);
            s.relinks = Integer.parseInt(h[4]);
            s.map = l.length > 1 ? l[1] : "";
            int nw = Math.max(0, l.length - 2);
            s.workers = new String[nw][];
            for (int i = 0; i < nw; i++) {
                s.workers[i] = l[i + 2].split(" ");
                if (s.workers[i].length >= 6 && ("1".equals(s.workers[i][0]) || "2".equals(s.workers[i][0]))) s.active++;
            }
            return s;
        } catch (RuntimeException e) {
            return null;
        }
    }

    static String summary(Context c, Snap s) {
        return c.getString(R.string.update_conn_sum, s.active, s.done, s.total, s.retries, s.relinks);
    }

    private final Ui.Pal p;
    private final MapBar bar;
    private final LinearLayout rows;

    ConnView(Context c) {
        super(c);
        p = Ui.pal(c);
        setOrientation(VERTICAL);
        setPadding(Ui.dp(c, 20), Ui.dp(c, 4), Ui.dp(c, 20), Ui.dp(c, 16));
        bar = new MapBar(c);
        addView(bar, new LayoutParams(-1, Ui.dp(c, 14)));
        TextView legend = Ui.text(c, c.getString(R.string.update_conn_legend), 12, p.onSurfaceVar, false);
        legend.setPadding(0, Ui.dp(c, 6), 0, Ui.dp(c, 8));
        addView(legend);
        rows = new LinearLayout(c);
        rows.setOrientation(VERTICAL);
        addView(rows);
    }

    void set(Snap s) {
        if (s == null) return;
        bar.map = s.map;
        bar.invalidate();
        Context c = getContext();
        while (rows.getChildCount() > s.workers.length) rows.removeViewAt(rows.getChildCount() - 1);
        for (int i = 0; i < s.workers.length; i++) {
            TextView t;
            if (i < rows.getChildCount()) t = (TextView) rows.getChildAt(i);
            else {
                t = Ui.text(c, "", 13, p.onSurface, false);
                t.setPadding(0, Ui.dp(c, 3), 0, Ui.dp(c, 3));
                rows.addView(t);
            }
            String[] w = s.workers[i];
            t.setText("#" + (i + 1) + "  " + line(c, w));
            boolean wait = w.length >= 6 && "3".equals(w[0]);
            t.setTextColor(wait ? p.error : "2".equals(w[0]) ? p.onSurface : p.onSurfaceVar);
        }
    }

    private static String line(Context c, String[] w) {
        if (w.length < 6) return "";
        String st = w[0], chunk = w[1], err = w[5];
        long speed = num(w[3]);
        int retries = (int) num(w[4]);
        String r;
        switch (st) {
            case "1": r = c.getString(R.string.update_conn_connect, (int) num(chunk) + 1); break;
            case "2": r = c.getString(R.string.update_conn_recv, (int) num(chunk) + 1, (int) num(w[2]),
                    Formatter.formatShortFileSize(c, speed) + "/s"); break;
            case "3": r = c.getString(R.string.update_conn_wait, err(c, err)); break;
            case "4": r = c.getString(R.string.update_conn_done); break;
            default: r = c.getString(R.string.update_conn_idle);
        }
        if (retries > 0) r += " · " + c.getString(R.string.update_conn_retries, retries);
        return r;
    }

    static String err(Context c, String e) {
        if ("slow".equals(e)) return c.getString(R.string.update_conn_err_slow);
        if ("net".equals(e) || "-".equals(e)) return c.getString(R.string.update_conn_err_net);
        return "HTTP " + e;
    }

    private static long num(String s) {
        try { return Long.parseLong(s); } catch (RuntimeException e) { return 0; }
    }

    /** Peta kepingan: siap (warna utama), sedang dimuat (tertier), separa (pudar), belum (latar). */
    private final class MapBar extends View {
        String map = "";
        final Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG);
        final android.graphics.Path clip = new android.graphics.Path();

        MapBar(Context c) { super(c); }

        @Override protected void onDraw(Canvas cv) {
            int n = map.length();
            float w = getWidth(), h = getHeight(), rad = Ui.dp(getContext(), 4);
            clip.reset();
            clip.addRoundRect(0, 0, w, h, rad, rad, android.graphics.Path.Direction.CW);
            cv.save();
            cv.clipPath(clip);
            pt.setColor(Ui.alpha(p.onSurfaceVar, 0.18f));
            cv.drawRect(0, 0, w, h, pt);
            if (n == 0) { cv.restore(); return; }
            float cw = w / n;
            for (int i = 0; i < n; i++) {
                char ch = map.charAt(i);
                if (ch == '.') continue;
                pt.setColor(ch == '#' ? p.primary : ch == '>' ? p.onTertiaryC : Ui.alpha(p.primary, 0.4f));
                // kepingan bersebelahan sama warna dilukis sekali (tiada garis halus antara sel)
                int j = i;
                while (j + 1 < n && map.charAt(j + 1) == ch) j++;
                cv.drawRect(i * cw, 0, (j + 1) * cw, h, pt);
                i = j;
            }
            cv.restore();
        }
    }
}
