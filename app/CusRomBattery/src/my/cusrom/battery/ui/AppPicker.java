package my.cusrom.battery.ui;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/** Senarai app (yang ada ikon pelancar) dengan kotak semak. */
public final class AppPicker {
    public static void build(LinearLayout root, Predicate<String> checked, BiConsumer<String, Boolean> onChange) {
        Context c = root.getContext();
        PackageManager pm = c.getPackageManager();
        List<ResolveInfo> apps = pm.queryIntentActivities(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
        List<String[]> rows = new ArrayList<>();
        for (ResolveInfo r : apps) {
            String pkg = r.activityInfo.packageName;
            if (pkg.equals(c.getPackageName())) continue;
            boolean dup = false;
            for (String[] x : rows) if (x[1].equals(pkg)) { dup = true; break; }
            if (!dup) rows.add(new String[]{String.valueOf(r.loadLabel(pm)), pkg});
        }
        Collections.sort(rows, (a, b) -> a[0].compareToIgnoreCase(b[0]));
        for (String[] r : rows) {
            CheckBox cb = new CheckBox(c);
            cb.setText(r[0]);
            cb.setTextSize(16);
            cb.setPadding(Ui.dp(c, 8), Ui.dp(c, 10), 0, Ui.dp(c, 10));
            cb.setChecked(checked.test(r[1]));
            cb.setOnCheckedChangeListener((v, on) -> onChange.accept(r[1], on));
            root.addView(cb);
        }
    }
}
