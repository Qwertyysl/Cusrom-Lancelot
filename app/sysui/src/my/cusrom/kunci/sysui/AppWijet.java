package my.cusrom.kunci.sysui;

import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Outline;
import android.os.AsyncTask;
import android.os.Bundle;
import android.util.Log;
import android.util.SizeF;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import my.cusrom.kunci.Wijet;

/**
 * Widget Android daripada app lain di skrin kunci, di tempat yang ditentukan oleh Wijet. Untuk dilihat sahaja: sentuhan
 * terus kepada skrin kunci. Kemas kini diterima hanya semasa skrin kunci dipapar.
 */
final class AppWijet extends FrameLayout {
    private static final String TAG = "CusRomKunci";
    private final AppWidgetHost tuan;
    private final AppWidgetManager urus;
    private final SharedPreferences ingat;
    private final HashMap<String, AppWidgetHostView> papar = new HashMap<>();
    private int versi = -1;
    private boolean dengar;

    private static final int TUAN = 0x4B554E43;
    /** Nombor yang disediakan untuk halaman tetapan app, belum berada dalam susunan yang disimpan. */
    private static final HashMap<String, Integer> tunggu = new HashMap<>();

    /**
     * Widget yang mesti ditetapkan dalam appnya: ikat satu nombor dan pulangkan halaman tetapannya dalam `buka`.
     * "sedia" = nombor widget ini sudah ada dan pernah ditetapkan.
     */
    static Bundle minta(Context c, String k) throws ReflectiveOperationException {
        Bundle b = new Bundle();
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        int id = c.getSharedPreferences("cusrom_widget", 0).getInt(k, 0);
        if (id != 0 && m.getAppWidgetInfo(id) != null) { b.putBoolean("sedia", true); return b; }
        lupa(c, k);
        AppWidgetHost h = new AppWidgetHost(c, TUAN);
        id = h.allocateAppWidgetId();
        try {
            Bundle o = new Bundle();
            o.putInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, AppWidgetProviderInfo.WIDGET_CATEGORY_KEYGUARD);
            if (!m.bindAppWidgetIdIfAllowed(id, ComponentName.unflattenFromString(k.substring(Wijet.APP.length())), o)) throw new IllegalStateException("tidak dapat diikat");
            // sama seperti AppWidgetHost.startAppWidgetConfigureActivityForResult, tetapi halaman itu dibuka oleh editor
            Object l = Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, Context.APPWIDGET_SERVICE);
            Object s = Class.forName("com.android.internal.appwidget.IAppWidgetService$Stub").getMethod("asInterface", android.os.IBinder.class).invoke(null, l);
            Object i = Class.forName("com.android.internal.appwidget.IAppWidgetService").getMethod("createAppWidgetConfigIntentSender", String.class, int.class, int.class)
                    .invoke(s, c.getOpPackageName(), id, 0);
            if (i == null) throw new IllegalStateException("tiada halaman tetapan");
            b.putParcelable("buka", (android.content.IntentSender) i);
            tunggu.put(k, id);
            return b;
        } catch (ReflectiveOperationException | RuntimeException e) { h.deleteAppWidgetId(id); throw e; }
    }

    static void lupa(Context c, String k) {
        Integer id = tunggu.remove(k);
        if (id != null) new AppWidgetHost(c, TUAN).deleteAppWidgetId(id);
    }

    AppWijet(Context c) {
        super(c);
        tuan = new AppWidgetHost(c, TUAN);
        urus = AppWidgetManager.getInstance(c);
        ingat = c.getSharedPreferences("cusrom_widget", 0);
        setVisibility(INVISIBLE);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) { return false; }

    /** Pasang yang baharu, lepaskan yang dibuang. Pulangkan kunci yang boleh dipapar. */
    Set<String> susun(List<String> kad) {
        HashSet<String> mahu = new HashSet<>();
        for (String s : kad) if (s.startsWith(Wijet.APP)) mahu.add(Wijet.Pilihan.kunci(s));
        SharedPreferences.Editor e = ingat.edit();
        HashSet<Integer> guna = new HashSet<>();
        for (Map.Entry<String, ?> m : ingat.getAll().entrySet()) {
            if (mahu.contains(m.getKey())) { guna.add((Integer) m.getValue()); continue; }
            e.remove(m.getKey());
            View v = papar.remove(m.getKey());
            if (v != null) removeView(v);
        }
        for (int id : tuan.getAppWidgetIds()) if (!guna.contains(id) && !tunggu.containsValue(id)) tuan.deleteAppWidgetId(id);
        for (String k : mahu) {
            if (papar.containsKey(k)) continue;
            try {
                ComponentName n = ComponentName.unflattenFromString(k.substring(Wijet.APP.length()));
                int id = ingat.getInt(k, 0);
                Integer siap = tunggu.remove(k);
                if (siap != null) { id = siap; e.putInt(k, id); }
                AppWidgetProviderInfo info = id == 0 ? null : urus.getAppWidgetInfo(id);
                if (info == null) {
                    if (id != 0) tuan.deleteAppWidgetId(id);
                    id = tuan.allocateAppWidgetId();
                    Bundle o = new Bundle();
                    o.putInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, AppWidgetProviderInfo.WIDGET_CATEGORY_KEYGUARD);
                    if (!urus.bindAppWidgetIdIfAllowed(id, n, o) || (info = urus.getAppWidgetInfo(id)) == null) {
                        tuan.deleteAppWidgetId(id);
                        e.remove(k);
                        Log.w(TAG, "app tidak dapat dipasang");
                        continue;
                    }
                    if (info.configure != null && (info.widgetFeatures & AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL) == 0) {
                        // belum pernah ditetapkan (nombor lama hilang): jangan tinggalkan kad kosong
                        tuan.deleteAppWidgetId(id);
                        e.remove(k);
                        Log.w(TAG, "app perlu ditetapkan semula");
                        continue;
                    }
                    e.putInt(k, id);
                }
                AppWidgetHostView v = tuan.createView(getContext(), id, info);
                v.setExecutor(AsyncTask.THREAD_POOL_EXECUTOR);
                v.setPadding(0, 0, 0, 0);
                v.setClipToOutline(true);
                v.setOutlineProvider(new ViewOutlineProvider() {
                    @Override public void getOutline(View w, Outline o) { o.setRoundRect(0, 0, w.getWidth(), w.getHeight(), 22 * getResources().getDisplayMetrics().density); }
                });
                papar.put(k, v);
                addView(v);
                Log.i(TAG, "app dipasang " + n.getPackageName());
            } catch (RuntimeException x) { Log.w(TAG, "app gagal: " + x); }
        }
        e.apply();
        versi = -1;
        return Collections.unmodifiableSet(new HashSet<>(papar.keySet()));
    }

    /** Setiap bingkai semasa skrin kunci dilihat. */
    void ikut(Wijet w, float alfa, float naik) {
        if (papar.isEmpty()) return;
        if (!dengar) { dengar = true; tuan.startListening(); }
        if (versi != w.versi()) {
            versi = w.versi();
            for (Map.Entry<String, AppWidgetHostView> m : papar.entrySet()) {
                AppWidgetHostView v = m.getValue();
                boolean ada = false;
                for (Wijet.Petak p : w.petak()) if (!p.bulat && p.kunci.equals(m.getKey())) {
                    ada = true;
                    int pw = Math.round(p.r.width()), ph = Math.round(p.r.height());
                    LayoutParams l = (LayoutParams) v.getLayoutParams();
                    if (l.width != pw || l.height != ph) {
                        v.setLayoutParams(new LayoutParams(pw, ph));
                        float d = getResources().getDisplayMetrics().density;
                        v.updateAppWidgetSize(new Bundle(), Collections.singletonList(new SizeF(pw / d, ph / d)));
                    }
                    v.setTranslationX(p.r.left);
                    v.setTranslationY(p.r.top);
                }
                v.setVisibility(ada ? VISIBLE : INVISIBLE);
            }
        }
        float a = alfa * Wijet.pudar(naik), y = w.turun(naik);
        if (getAlpha() != a) setAlpha(a);
        if (getTranslationY() != y) setTranslationY(y);
        if (getVisibility() != VISIBLE) setVisibility(VISIBLE);
    }

    void sorok() {
        if (getVisibility() != INVISIBLE) setVisibility(INVISIBLE);
        if (dengar) { dengar = false; tuan.stopListening(); }
    }
}
