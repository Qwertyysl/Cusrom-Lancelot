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

    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) { for (int i : ids) tulis(c, i, "Biasa"); }
}
