package my.cusrom.uji.wijet;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.widget.RemoteViews;

public class Biasa extends AppWidgetProvider {
    static void tulis(Context c, int id, String s) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.isi);
        v.setTextViewText(R.id.teks, s);
        AppWidgetManager.getInstance(c).updateAppWidget(id, v);
    }

    /** Notifikasi berterusan untuk ujian butang Clear skrin kunci. */
    @Override public void onReceive(Context c, android.content.Intent i) {
        android.app.NotificationManager m = c.getSystemService(android.app.NotificationManager.class);
        if ("uji.BUANG".equals(i.getAction())) { m.cancelAll(); return; }
        if ("uji.BANYAK".equals(i.getAction())) { banyak(c, m); return; }
        if (!"uji.BERTERUSAN".equals(i.getAction())) { super.onReceive(c, i); return; }
        m.createNotificationChannel(new android.app.NotificationChannel("uji", "Uji", android.app.NotificationManager.IMPORTANCE_DEFAULT));
        m.notify(1, new android.app.Notification.Builder(c, "uji").setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("Muzik ujian").setContentText("Berterusan").setOngoing(true).build());
    }

    /** Empat kumpulan berasingan: Android menggabungkan notifikasi tunggal daripada satu app, tetapi bukan kumpulan yang lengkap. */
    private static void banyak(Context c, android.app.NotificationManager m) {
        m.createNotificationChannel(new android.app.NotificationChannel("banyak", "Banyak", android.app.NotificationManager.IMPORTANCE_DEFAULT));
        for (int g = 1; g <= 4; g++) for (int k = 0; k <= 3; k++)
            m.notify(100 * g + k, new android.app.Notification.Builder(c, "banyak").setSmallIcon(android.R.drawable.ic_dialog_email)
                    .setContentTitle("Perbualan " + g).setContentText("Mesej " + k).setGroup("g" + g).setGroupSummary(k == 0).build());
    }

    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) { for (int i : ids) tulis(c, i, "Biasa"); }
}
