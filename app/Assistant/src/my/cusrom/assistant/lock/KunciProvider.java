package my.cusrom.assistant.lock;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;

/** Rupa jam dan objek foto skrin kunci untuk SystemUI bawaan ROM. App lain ditolak: objek itu datang dari foto pengguna. */
public final class KunciProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    private void semak() {
        int uid = Binder.getCallingUid();
        if (uid == Process.myUid() || uid == Process.SYSTEM_UID) return;
        PackageManager pm = getContext().getPackageManager();
        String[] ps = pm.getPackagesForUid(uid);
        if (ps != null) for (String p : ps) if (p.equals("com.android.systemui")) try {
            if ((pm.getApplicationInfo(p, 0).flags & ApplicationInfo.FLAG_SYSTEM) != 0) return;
        } catch (PackageManager.NameNotFoundException ignored) { }
        throw new SecurityException("skrin kunci: uid " + uid);
    }

    @Override public Bundle call(String method, String arg, Bundle in) {
        semak();
        if ("tetap".equals(method)) {
            GayaActivity.terimaTetap(arg, in == null ? null : in.getParcelable("buka", android.content.IntentSender.class), in != null && in.getBoolean("sedia"));
            return null;
        }
        long id = Binder.clearCallingIdentity();
        try {
            return "lock".equals(method) ? KunciStore.data(getContext()) : "wijet".equals(method) ? KunciStore.dataWijet(getContext()) : null;
        } finally { Binder.restoreCallingIdentity(id); }
    }

    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
