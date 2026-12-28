package my.cusrom.glass.app;

import android.app.Activity;
import android.app.Application;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import androidx.core.app.CoreComponentFactory;
import java.lang.ref.WeakReference;
import my.cusrom.glass.GlassKit;

/**
 * Tema kaca untuk app LineageOS yang sudah dikompil (kini Glimpse, galeri). Manifest app itu menunjuk ke kilang ini
 * menggantikan androidx.core.app.CoreComponentFactory (nama mesti 38 aksara). Kod app tidak disentuh: selepas
 * onCreate, latar tetingkap diganti kertas dinding kabur dan bar Material yang legap dijadikan lut cahaya.
 */
public class GlassComponentFact extends CoreComponentFactory {
    private static final String TAG = "CusRomGlass";

    @Override public Application instantiateApplication(ClassLoader cl, String name)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        Application a = super.instantiateApplication(cl, name);
        try {
            a.registerActivityLifecycleCallbacks(new Hook());
        } catch (Throwable t) {
            Log.w(TAG, "kilang", t);
        }
        return a;
    }

    private static final class Hook implements Application.ActivityLifecycleCallbacks {
        @Override public void onActivityPostCreated(Activity a, Bundle b) {
            try { apply(a); } catch (Throwable t) { Log.w(TAG, a.getClass().getName(), t); }
        }
        @Override public void onActivityCreated(Activity a, Bundle b) { }
        @Override public void onActivityStarted(Activity a) { }
        @Override public void onActivityResumed(Activity a) { }
        @Override public void onActivityPaused(Activity a) { }
        @Override public void onActivityStopped(Activity a) { }
        @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
        @Override public void onActivityDestroyed(Activity a) { }
    }

    static void apply(Activity a) {
        // gambar penuh dan pemilih kertas dinding kekal atas latar sendiri
        String n = a.getClass().getSimpleName();
        if (n.contains("View") || n.contains("Wallpaper")) return;
        TypedArray t = a.obtainStyledAttributes(new int[] {android.R.attr.colorBackground, android.R.attr.isLightTheme,
                android.R.attr.windowIsFloating, android.R.attr.windowIsTranslucent});
        int bg = t.getColor(0, 0);
        boolean dark = !t.getBoolean(1, true), skip = t.getBoolean(2, false) || t.getBoolean(3, false);
        t.recycle();
        if (skip || bg >>> 24 != 0xFF || !GlassKit.page(a, bg, dark)) return;
        View decor = a.getWindow().getDecorView();
        decor.getViewTreeObserver().addOnGlobalLayoutListener(new Bars(decor, bg, dark));
    }

    /** Fragment memasang barnya kemudian, jadi semak selepas setiap susun atur; bar yang sudah siap dilangkau. */
    private static final class Bars implements ViewTreeObserver.OnGlobalLayoutListener {
        private final WeakReference<View> root;
        private final int bg;
        private final boolean dark;

        Bars(View root, int bg, boolean dark) { this.root = new WeakReference<>(root); this.bg = bg; this.dark = dark; }

        @Override public void onGlobalLayout() {
            View r = root.get();
            if (r != null) try { walk(r, 0); } catch (Throwable t) { Log.w(TAG, "bar", t); }
        }

        private void walk(View v, int depth) {
            String n = v.getClass().getName();
            if (n.endsWith(".AppBarLayout") || n.endsWith(".CollapsingToolbarLayout")) {
                if (!(v.getBackground() instanceof Clear)) {
                    v.setBackground(new Clear());
                    v.setElevation(0);
                    v.setStateListAnimator(null);
                    call(v, "setContentScrim");
                    call(v, "setStatusBarScrim");
                    call(v, "setStatusBarForeground");
                }
            } else if (n.endsWith(".BottomNavigationView") || n.endsWith(".NavigationRailView")) {
                if (!(v.getBackground() instanceof GlassKit.Pane)) {
                    GlassKit.Pane p = new GlassKit.Pane(dark);
                    p.setColor(GlassKit.card(dark));
                    v.setBackground(p);
                    v.setBackgroundTintList((ColorStateList) null);
                    v.setElevation(0);
                }
                return;
            } else if (n.endsWith(".RecyclerView") || n.endsWith(".ViewPager2")) {
                // kandungan senarai kekal; ViewPager2 menyimpan halaman dalam RecyclerView dalamannya
                clear(v);
                if (n.endsWith(".RecyclerView") && !(v.getParent() instanceof View
                        && v.getParent().getClass().getName().endsWith(".ViewPager2"))) return;
            } else clear(v);
            if (depth < 24 && v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) walk(g.getChildAt(i), depth + 1);
            }
        }

        /** Bekas penuh yang diwarnakan sama dengan latar tetingkap akan menutup kaca. */
        private void clear(View v) {
            Drawable d = v.getBackground();
            if (v instanceof ViewGroup && d instanceof ColorDrawable && !(d instanceof Clear)
                    && ((ColorDrawable) d).getColor() == bg) v.setBackground(new Clear());
        }

        private static void call(View v, String m) {
            try { v.getClass().getMethod(m, Drawable.class).invoke(v, (Object) null); } catch (ReflectiveOperationException ignored) { }
        }
    }

    private static final class Clear extends ColorDrawable {
        Clear() { super(0); }
    }
}
