package my.cusrom.assistant.cc;

import android.app.WallpaperColors;
import android.app.WallpaperManager;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.util.Log;

/**
 * Kertas dinding skrin utama yang sudah dikaburkan (kira-kira 96x213 piksel), untuk latar kaca app CusRom dan
 * laci app. Hanya app yang ditandatangani kunci CusRom, sistem, atau launcher, Glimpse dan SystemUI bawaan ROM, dibenarkan meminta.
 */
public final class GlassProvider extends ContentProvider {
    private static final int W = 96, RADIUS = 5;
    private static volatile Bitmap raw;
    private static int rawId = -1;

    @Override public boolean onCreate() { return true; }

    private void enforce() {
        int uid = Binder.getCallingUid();
        if (uid == Process.myUid() || uid == Process.SYSTEM_UID) return;   // sistem memang sudah boleh membaca kertas dinding
        PackageManager pm = getContext().getPackageManager();
        if (pm.checkSignatures(uid, Process.myUid()) == PackageManager.SIGNATURE_MATCH) return;
        String[] ps = pm.getPackagesForUid(uid);
        if (ps != null) for (String p : ps) {
            if (!p.equals("com.android.launcher3") && !p.equals("org.lineageos.glimpse") && !p.equals("com.android.systemui")) continue;
            try {
                if ((pm.getApplicationInfo(p, 0).flags & ApplicationInfo.FLAG_SYSTEM) != 0) return;
            } catch (PackageManager.NameNotFoundException ignored) { }
        }
        throw new SecurityException("latar kaca: uid " + uid);
    }

    @Override public Bundle call(String method, String arg, Bundle in) {
        enforce();
        if ("lock".equals(method)) return lock();
        if (!"wall".equals(method) || in == null) return null;
        long id = Binder.clearCallingIdentity();
        try {
            Bitmap r = raw(getContext());
            Bitmap b = r == null ? null : Glass.tinted(r, in.getInt("tint"), in.getBoolean("dark"));
            if (b == null) return null;
            Bundle out = new Bundle();
            out.putParcelable("bmp", b);
            return out;
        } finally {
            Binder.restoreCallingIdentity(id);
        }
    }

    /** Skrin kunci kaca: kertas dinding skrin kunci yang kabur, kedudukan jam dan subjek. */
    private Bundle lock() {
        long id = Binder.clearCallingIdentity();
        try {
            Context c = getContext();
            Bundle out = my.cusrom.assistant.lock.LockStore.data(c);
            WallpaperManager wm = WallpaperManager.getInstance(c);
            boolean own = wm.getWallpaperId(WallpaperManager.FLAG_LOCK) > 0;
            Bitmap src = !own ? null : ours(wm, WallpaperManager.FLAG_LOCK) ? my.cusrom.assistant.wall.Wall3d.still(c)
                    : picture(wm, WallpaperManager.FLAG_LOCK);
            Bitmap b = src == null ? raw(c) : Glass.blurred(src, W, Math.round(W * screenRatio(c)), RADIUS);
            out.putParcelable("wall", b);
            return out;
        } finally {
            Binder.restoreCallingIdentity(id);
        }
    }

    /** Kaca bagi satu gambar skrin penuh (pratonton editor skrin kunci). */
    public static Bitmap glassOf(Context c, Bitmap b) { return Glass.blurred(b, W, Math.round(W * screenRatio(c)), RADIUS); }

    private static boolean listening;

    /** Sediakan gambar di latar belakang sekarang dan setiap kali kertas dinding bertukar. */
    static void warm(Context c) {
        Context app = c.getApplicationContext();
        if (!listening) try {
            WallpaperManager.getInstance(app).addOnColorsChangedListener((k, which) -> {
                if ((which & WallpaperManager.FLAG_SYSTEM) != 0) warm(app);
            }, new android.os.Handler(android.os.Looper.getMainLooper()));
            listening = true;
        } catch (Throwable t) { Log.w(Cc.TAG, "kaca: pendengar", t); }
        new Thread(() -> raw(app), "kaca-sedia").start();
    }

    /** Tanpa menunggu: null jika belum sedia. */
    static Bitmap ready(int tint, boolean dark) {
        Bitmap r = raw;
        return r == null ? null : Glass.tinted(r, tint, dark);
    }

    /** Gambar kecil kabur tanpa warna tema, dibuat semula hanya bila kertas dinding bertukar. */
    static synchronized Bitmap raw(Context c) {
        try {
            WallpaperManager wm = WallpaperManager.getInstance(c);
            boolean live = wm.getWallpaperInfo() != null;
            int id = live ? -2 : wm.getWallpaperId(WallpaperManager.FLAG_SYSTEM);
            if (raw != null && id == rawId && !live) return raw;
            Bitmap src = live ? live(c, wm) : picture(wm, WallpaperManager.FLAG_SYSTEM);
            if (src == null) src = colours(wm);
            Bitmap out = src == null ? null : Glass.blurred(src, W, Math.round(W * screenRatio(c)), RADIUS);
            if (out == null) return null;
            raw = out;
            rawId = id;
            return out;
        } catch (Throwable t) {
            Log.w(Cc.TAG, "kaca: kertas dinding", t);
            return null;
        }
    }

    private static float screenRatio(Context c) {
        android.util.DisplayMetrics m = c.getResources().getDisplayMetrics();
        return Math.max(m.widthPixels, m.heightPixels) / (float) Math.max(1, Math.min(m.widthPixels, m.heightPixels));
    }

    /** Fail kertas dinding dinyahkod pada saiz kecil terus, bukan 1080p penuh. */
    private static Bitmap picture(WallpaperManager wm, int which) {
        try (ParcelFileDescriptor f = wm.getWallpaperFile(which)) {
            if (f != null) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeFileDescriptor(f.getFileDescriptor(), null, o);
                int s = 1;
                while (Math.min(o.outWidth, o.outHeight) / (s * 2) >= W * 3) s *= 2;
                o.inJustDecodeBounds = false;
                o.inSampleSize = s;
                o.inPreferredConfig = Bitmap.Config.ARGB_8888;
                android.system.Os.lseek(f.getFileDescriptor(), 0, android.system.OsConstants.SEEK_SET);
                Bitmap b = BitmapFactory.decodeFileDescriptor(f.getFileDescriptor(), null, o);
                if (b != null) return b;
            }
        } catch (Throwable t) {
            Log.w(Cc.TAG, "kaca: fail kertas dinding", t);
        }
        // kertas dinding asal ROM: tiada fail pengguna
        Drawable d = wm.getBuiltInDrawable(W * 3, W * 6, true, 0.5f, 0.5f);
        if (d == null) return null;
        Bitmap b = Bitmap.createBitmap(W * 3, W * 6, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, b.getWidth(), b.getHeight());
        d.draw(new Canvas(b));
        return b;
    }

    private static boolean ours(WallpaperManager wm, int which) {
        android.app.WallpaperInfo i = android.os.Build.VERSION.SDK_INT >= 34 ? wm.getWallpaperInfo(which) : wm.getWallpaperInfo();
        return i != null && i.getServiceName().equals(my.cusrom.assistant.wall.Wall3dService.class.getName());
    }

    /** Kertas dinding hidup: gambar 3D kita sendiri, atau warna sahaja untuk yang lain. */
    private static Bitmap live(Context c, WallpaperManager wm) {
        Bitmap b = ours(wm, WallpaperManager.FLAG_SYSTEM) ? my.cusrom.assistant.wall.Wall3d.still(c) : null;
        return b != null ? b : colours(wm);
    }

    /** Kertas dinding hidup: gradien daripada warnanya. */
    private static Bitmap colours(WallpaperManager wm) {
        WallpaperColors k = wm.getWallpaperColors(WallpaperManager.FLAG_SYSTEM);
        if (k == null) return null;
        int a = k.getPrimaryColor().toArgb();
        Color s = k.getSecondaryColor(), t = k.getTertiaryColor();
        int b = s != null ? s.toArgb() : a, d = t != null ? t.toArgb() : a;
        Bitmap out = Bitmap.createBitmap(W * 2, W * 4, Bitmap.Config.ARGB_8888);
        Paint p = new Paint();
        p.setShader(new LinearGradient(0, 0, W * 2, W * 4, new int[] {a, b, d}, null, Shader.TileMode.CLAMP));
        new Canvas(out).drawPaint(p);
        return out;
    }

    /** Potong di tengah kepada nisbah skrin. */
    static Bitmap crop(Bitmap b, float ratio) {
        int w = b.getWidth(), h = b.getHeight();
        int cw = Math.min(w, Math.max(1, Math.round(h / ratio))), ch = Math.min(h, Math.max(1, Math.round(cw * ratio)));
        if (cw == w && ch == h && b.getConfig() == Bitmap.Config.ARGB_8888) return b;
        Bitmap out = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888);
        int x = (w - cw) / 2, y = (h - ch) / 2;
        new Canvas(out).drawBitmap(b, new Rect(x, y, x + cw, y + ch), new Rect(0, 0, cw, ch), null);
        return out;
    }

    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
