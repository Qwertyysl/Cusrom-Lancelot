package my.cusrom.assistant.ui;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import my.cusrom.assistant.R;

/** Senarai app (ada ikon pelancar) dengan ikon & suis, dimuat di latar supaya halaman terus dibuka. */
public final class AppPicker {
    public static void build(LinearLayout root, Predicate<String> checked, BiConsumer<String, Boolean> onChange) {
        Context c = root.getContext();
        LinearLayout g = Ui.group(root);
        Ui.Row loading = Ui.row(g, 0, c.getString(R.string.picker_loading), null, null);
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            PackageManager pm = c.getPackageManager();
            List<ResolveInfo> apps = pm.queryIntentActivities(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
            List<Object[]> rows = new ArrayList<>();
            List<String> seen = new ArrayList<>();
            for (ResolveInfo r : apps) {
                String pkg = r.activityInfo.packageName;
                if (pkg.equals(c.getPackageName()) || seen.contains(pkg)) continue;
                seen.add(pkg);
                rows.add(new Object[]{String.valueOf(r.loadLabel(pm)), pkg, r.loadIcon(pm)});
            }
            Collections.sort(rows, (a, b) -> ((String) a[0]).compareToIgnoreCase((String) b[0]));
            main.post(() -> {
                g.removeView(loading.view);
                for (Object[] r : rows) {
                    String pkg = (String) r[1];
                    Switch sw = Ui.toggle(g, 0, (String) r[0], null, checked.test(pkg), on -> onChange.accept(pkg, on));
                    LinearLayout row = (LinearLayout) sw.getParent();
                    ImageView iv = new ImageView(c);
                    iv.setImageDrawable((Drawable) r[2]);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(c, 40), Ui.dp(c, 40));
                    lp.rightMargin = Ui.dp(c, 16);
                    row.addView(iv, 0, lp);
                }
            });
        }, "apps").start();
    }
}
