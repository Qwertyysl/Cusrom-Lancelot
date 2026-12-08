package my.cusrom.assistant.pc.shell;

import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.os.Process;
import android.os.UserHandle;
import android.os.UserManager;
import android.util.Log;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import my.cusrom.assistant.helper.Features;
import my.cusrom.assistant.theme.IconPacks;

/** Senarai app untuk menu Mula & bar tugas: semua app, app disemat, app sedang berjalan. */
final class Apps {
    private static final String TAG = "CusRomShell";
    private static final String PINS = "pc_pins";

    static final class Entry {
        final ComponentName cn;
        final UserHandle user;
        final String label;
        final Drawable icon;
        boolean pinned, active;
        int taskId = -1;

        Entry(ComponentName cn, UserHandle user, String label, Drawable icon) {
            this.cn = cn; this.user = user; this.label = label; this.icon = icon;
        }

        String key() { return cn.flattenToShortString() + "#" + user.hashCode(); }
    }

    /** Urutan app berjalan yang stabil (ikut masa mula dibuka, seperti Windows). */
    private static final LinkedHashMap<String, Boolean> sRunOrder = new LinkedHashMap<>();
    private static final Map<String, Drawable> sIcons = new HashMap<>();

    private Apps() { }

    static void clearIcons() { synchronized (sIcons) { sIcons.clear(); } }

    static Drawable icon(Context c, LauncherActivityInfo i) {
        String k = i.getComponentName().flattenToShortString() + "#" + i.getUser().hashCode();
        synchronized (sIcons) {
            Drawable d = sIcons.get(k);
            if (d != null) return d;
            d = IconPacks.icon(c, i.getComponentName());
            if (d == null) d = i.getBadgedIcon(0);
            sIcons.put(k, d);
            return d;
        }
    }

    /** Semua app pelancar (semua profil), diisih ikut nama. */
    static List<Entry> all(Context c) {
        LauncherApps la = c.getSystemService(LauncherApps.class);
        List<Entry> out = new ArrayList<>();
        for (UserHandle u : c.getSystemService(UserManager.class).getUserProfiles()) {
            for (LauncherActivityInfo i : la.getActivityList(null, u)) {
                if (i.getComponentName().getPackageName().equals(c.getPackageName())
                        && !i.getComponentName().getClassName().endsWith("HubActivity")) continue;
                out.add(new Entry(i.getComponentName(), u, String.valueOf(i.getLabel()), icon(c, i)));
            }
        }
        Collator col = Collator.getInstance();
        Collections.sort(out, (a, b) -> col.compare(a.label, b.label));
        return out;
    }

    private static SharedPreferences prefs(Context c) { return Features.prefs(c); }

    static List<String> pins(Context c) {
        String s = prefs(c).getString(PINS, null);
        List<String> out = new ArrayList<>();
        if (s == null) {
            // lalai: pelayar lalai + Tetapan
            ResolveInfo web = c.getPackageManager().resolveActivity(
                    new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://")), 0);
            for (Entry e : all(c)) {
                String p = e.cn.getPackageName();
                if ((web != null && web.activityInfo != null && p.equals(web.activityInfo.packageName))
                        || p.equals("com.android.settings")) out.add(e.key());
            }
            prefs(c).edit().putString(PINS, String.join(";", out)).apply();   // sekali sahaja
            return out;
        }
        for (String k : s.split(";")) if (!k.isEmpty()) out.add(k);
        return out;
    }

    static boolean isPinned(Context c, Entry e) { return pins(c).contains(e.key()); }

    /** @return true jika kini disemat. */
    static boolean togglePin(Context c, Entry e) {
        List<String> p = pins(c);
        boolean now = !p.remove(e.key());
        if (now) p.add(e.key());
        prefs(c).edit().putString(PINS, String.join(";", p)).apply();
        return now;
    }

    private static String homePackage(Context c) {
        ResolveInfo r = c.getPackageManager().resolveActivity(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0);
        return r == null || r.activityInfo == null ? "" : r.activityInfo.packageName;
    }

    /** Item bar tugas: app disemat (ikut susunan) + app lain yang sedang berjalan. */
    static List<Entry> taskbar(Context c, String fgPkg) {
        List<Entry> all = all(c);
        Map<String, Entry> byKey = new HashMap<>();
        Map<String, Entry> byPkg = new HashMap<>();
        for (Entry e : all) {
            byKey.put(e.key(), e);
            if (e.user.equals(Process.myUserHandle()) && !byPkg.containsKey(e.cn.getPackageName()))
                byPkg.put(e.cn.getPackageName(), e);
        }
        List<Entry> out = new ArrayList<>();
        for (String k : pins(c)) {
            Entry e = byKey.get(k);
            if (e != null) { e.pinned = true; out.add(e); }
        }
        String home = homePackage(c);
        List<ActivityManager.RunningTaskInfo> tasks;
        try {
            tasks = c.getSystemService(ActivityManager.class).getRunningTasks(30);
        } catch (Exception ex) {
            Log.w(TAG, "tasks", ex);
            tasks = new ArrayList<>();
        }
        LinkedHashMap<String, Entry> running = new LinkedHashMap<>();
        boolean first = true;
        for (ActivityManager.RunningTaskInfo t : tasks) {
            ComponentName base = t.baseIntent != null && t.baseIntent.getComponent() != null
                    ? t.baseIntent.getComponent() : t.baseActivity;
            if (base == null || base.getPackageName().equals(home)) { first = false; continue; }
            Entry e = null;
            for (Entry x : out) if (x.cn.equals(base) || x.cn.getPackageName().equals(base.getPackageName())) { e = x; break; }
            if (e == null) e = byPkg.get(base.getPackageName());
            if (e == null) { first = false; continue; }
            if (e.taskId < 0) {
                e.taskId = t.taskId;
                if (first && base.getPackageName().equals(fgPkg)) e.active = true;
            }
            running.put(e.key(), e);
            first = false;
        }
        synchronized (sRunOrder) {
            sRunOrder.keySet().retainAll(running.keySet());
            for (String k : running.keySet()) sRunOrder.putIfAbsent(k, Boolean.TRUE);
            for (String k : sRunOrder.keySet()) {
                Entry e = running.get(k);
                if (e != null && !e.pinned) out.add(e);
            }
        }
        return out;
    }

    static void launch(Context c, Entry e) {
        try {
            if (e.taskId >= 0) {
                c.getSystemService(ActivityManager.class).moveTaskToFront(e.taskId, 0);
                return;
            }
        } catch (Exception ex) {
            Log.w(TAG, "front", ex);
        }
        try {
            c.getSystemService(LauncherApps.class).startMainActivity(e.cn, e.user, null, null);
        } catch (Exception ex) {
            Log.w(TAG, "launch " + e.cn, ex);
        }
    }
}
