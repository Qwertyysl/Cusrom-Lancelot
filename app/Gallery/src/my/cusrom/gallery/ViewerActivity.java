package my.cusrom.gallery;

import android.app.Activity;
import android.app.WallpaperManager;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Insets;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.ExifInterface;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.format.DateUtils;
import android.text.format.Formatter;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Foto dan video skrin penuh, juga untuk app lain (VIEW) dan butang foto terakhir kamera (REVIEW). */
public class ViewerActivity extends Activity implements Pager.Listener {
    private U u;
    private FrameLayout root;
    private Pager pager;
    private LinearLayout top, bar, seekRow;
    private TextView title, subtitle, now, total;
    private ImageView play;
    private SeekBar seek;
    private boolean chrome = true, own;
    private ColorDrawable back;
    private List<Media.Item> items = new ArrayList<>();
    private Insets bars = Insets.NONE;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Media.Item removing;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        u = new U(this, true);
        U.edge(this, false);
        back = new ColorDrawable(0xFF000000);
        getWindow().setBackgroundDrawable(back);
        root = new FrameLayout(this);
        pager = new Pager(this, this);
        root.addView(pager);
        View shade = new View(this);   // tajuk kekal terbaca atas foto cerah
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] {0x99000000, 0x00000000}));
        top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(u.icon(R.drawable.ic_back, R.string.back, v -> finish()));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        title = u.label("", 16, 0xFFFFFFFF, true);
        title.setMaxLines(1);
        subtitle = u.label("", 13, 0xFFD6D6DC, false);
        subtitle.setMaxLines(1);
        col.addView(title);
        col.addView(subtitle);
        top.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(u.icon(R.drawable.ic_info, R.string.info, v -> info()));
        top.addView(u.icon(R.drawable.ic_more, R.string.more, v -> more()));
        top.setBackground(shade.getBackground());
        root.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.VERTICAL);
        foot.setGravity(Gravity.CENTER_HORIZONTAL);
        seekRow = new LinearLayout(this);
        seekRow.setGravity(Gravity.CENTER_VERTICAL);
        seekRow.setPadding(u.dp(14), u.dp(4), u.dp(14), u.dp(4));
        seekRow.setBackground(u.bar(u.dp(22)));
        now = u.label("0:00", 12, 0xFFFFFFFF, false);
        total = u.label("0:00", 12, 0xFFFFFFFF, false);
        seek = new SeekBar(this);
        seek.setProgressTintList(android.content.res.ColorStateList.valueOf(u.accent));
        seek.setThumbTintList(android.content.res.ColorStateList.valueOf(u.accent));
        seek.setContentDescription(getString(R.string.position));
        seekRow.addView(now);
        seekRow.addView(seek, new LinearLayout.LayoutParams(0, u.dp(36), 1));
        seekRow.addView(total);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.bottomMargin = u.dp(10);
        foot.addView(seekRow, sp);
        bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER);
        bar.setPadding(u.dp(6), u.dp(4), u.dp(6), u.dp(4));
        bar.setBackground(u.bar(u.dp(28)));
        foot.addView(bar);
        root.addView(foot, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        play = u.icon(R.drawable.ic_play, R.string.play, v -> toggle());
        play.setBackground(u.press(u.pane(0x8C1C1C22, u.dp(36)), u.dp(36)));
        play.setScaleX(1.1f);
        play.setScaleY(1.1f);
        root.addView(play, new FrameLayout.LayoutParams(u.dp(72), u.dp(72), Gravity.CENTER));
        root.setOnApplyWindowInsetsListener((v, i) -> {
            if (i.isVisible(WindowInsets.Type.navigationBars()) || bars == Insets.NONE) bars = U.bars(i);
            top.setPadding(bars.left + u.dp(6), bars.top + u.dp(4), bars.right + u.dp(6), u.dp(22));
            int side = Math.max(u.dp(14), (root.getWidth() - u.dp(640)) / 2);
            foot.setPadding(bars.left + side, 0, bars.right + side, bars.bottom + u.dp(14));
            return i;
        });
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            private boolean was;
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                now.setText(Media.time(p));
                if (user && mp != null && ready) mp.seekTo(p, MediaPlayer.SEEK_CLOSEST);
            }
            @Override public void onStartTrackingTouch(SeekBar s) { was = mp != null && ready && mp.isPlaying(); if (mp == null) start(false); else if (was) mp.pause(); }
            @Override public void onStopTrackingTouch(SeekBar s) { if (was && mp != null) mp.start(); }
        });
        setContentView(root);
        open(b);
    }

    private void open(Bundle b) {
        Intent in = getIntent();
        int at = b != null ? b.getInt("at") : in.getIntExtra("at", -1);
        if (in.getData() == null) {
            if (Media.shown == null || at < 0) { finish(); return; }   // proses dimatikan: kembali ke grid
            own = true;
            items = new ArrayList<>(Media.shown);
            pager.set(items, at);
            page(pager.index());
            return;
        }
        Uri d = in.getData();
        Media.Item one = Media.foreign(this, d, in.getType());
        items = new ArrayList<>(List.of(one));
        pager.set(items, 0);
        page(0);
        if (checkSelfPermission(android.Manifest.permission.READ_MEDIA_IMAGES) != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        new Thread(() -> {
            List<Media.Item> l = Media.around(this, d);
            if (l == null) return;
            int k = 0;
            long id = android.content.ContentUris.parseId(d);
            for (int i = 0; i < l.size(); i++) if (l.get(i).id == id) k = i;
            final int kk = k;
            ui.post(() -> { if (!isDestroyed() && mp == null) { own = true; items = l; pager.set(l, kk); page(kk); } });
        }, "gal-around").start();
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); setIntent(i); halt(); open(null); }
    @Override protected void onSaveInstanceState(Bundle o) { super.onSaveInstanceState(o); o.putInt("at", pager.index()); }
    @Override protected void onPause() { super.onPause(); if (mp != null && ready && mp.isPlaying()) toggle(); }
    @Override protected void onDestroy() { halt(); ui.removeCallbacksAndMessages(null); super.onDestroy(); }

    // ------------------------------------------------------------------ halaman
    @Override public void page(int i) {
        halt();
        MainActivity.last = i;
        Media.Item it = pager.item();
        if (it == null) { finish(); return; }
        if (it.date > 0) {
            title.setText(DateUtils.formatDateTime(this, it.date, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_YEAR));
            subtitle.setText(DateUtils.formatDateTime(this, it.date, DateUtils.FORMAT_SHOW_TIME) + (it.bucket.isEmpty() ? "" : "  ·  " + it.bucket));
        } else {
            title.setText(it.name);
            subtitle.setText("");
        }
        subtitle.setVisibility(subtitle.length() == 0 ? View.GONE : View.VISIBLE);
        bar.removeAllViews();
        bar.addView(u.tool(R.drawable.ic_share, R.string.share, v -> Actions.share(this, List.of(it))));
        if (it.video || !it.gif()) bar.addView(u.tool(R.drawable.ic_edit, R.string.edit, v -> edit(it)));
        if (it.id >= 0) {
            LinearLayout h = u.tool(it.fav ? R.drawable.ic_heart_on : R.drawable.ic_heart, R.string.favourite, v -> { Actions.favourite(this, List.of(it), !it.fav); it.fav = !it.fav; page(pager.index()); });
            if (it.fav) u.tint(h, 0xFFFF6B7A);
            h.setSelected(it.fav);
            bar.addView(h);
            bar.addView(u.tool(R.drawable.ic_trash, R.string.delete, v -> { removing = it; Actions.trash(this, List.of(it), true); }));
        }
        seekRow.setVisibility(it.video ? View.VISIBLE : View.GONE);
        play.setVisibility(it.video ? View.VISIBLE : View.GONE);
        play.setAlpha(1f);
        icon(false);
        seek.setMax((int) Math.max(1, it.dur));
        seek.setProgress(0);
        total.setText(Media.time(it.dur));
        Page p = pager.cur();
        if (p != null) { p.onFail = () -> { if (pager.cur() == p) u.toast(R.string.cannot_open); }; if (p.failed) p.onFail.run(); }
    }

    @Override public void tap() { chrome(!chrome); }

    private void chrome(boolean on) {
        chrome = on;
        Pager.hide(top, !on);
        Pager.hide((View) bar.getParent(), !on);
        Media.Item it = pager.item();
        if (it != null && it.video) Pager.hide(play, !on && mp != null && ready && mp.isPlaying());
        WindowInsetsController c = getWindow().getInsetsController();
        if (c == null) return;
        c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        if (on) c.show(WindowInsets.Type.systemBars()); else c.hide(WindowInsets.Type.systemBars());
    }

    @Override public void pull(float f) {
        back.setAlpha(Math.round(255 * (1 - f * 0.7f)));
        float a = Math.max(0, 1 - f * 4);
        if (chrome) { top.setAlpha(a); ((View) bar.getParent()).setAlpha(a); }
        if (play.getVisibility() == View.VISIBLE && mp == null) play.setAlpha(a);
    }

    @Override public void close() { finish(); }
    @Override public void up() { info(); }

    private void edit(Media.Item it) {
        startActivity(new Intent(this, it.video ? VideoActivity.class : EditActivity.class).setDataAndType(it.uri, it.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
    }

    @Override protected void onActivityResult(int q, int r, Intent d) {
        if (q != Actions.REQ) return;
        Media.Item gone = removing;
        removing = null;
        if (gone == null) return;
        if (r != RESULT_OK) return;
        int i = items.indexOf(gone);
        if (i < 0) return;
        items.remove(i);
        if (own) Media.shown = items;
        if (items.isEmpty()) { finish(); return; }
        pager.set(items, i);
        page(pager.index());
    }

    // ------------------------------------------------------------------ menu
    private void more() {
        Media.Item it = pager.item();
        if (it == null) return;
        U.Sheet s = u.sheet(null);
        if (!it.video && !it.gif())
            s.row(R.drawable.ic_person, getString(R.string.cutout), getString(R.string.cutout_sub), () -> startActivity(new Intent(this, CutActivity.class).setDataAndType(it.uri, it.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)));
        if (!it.gif()) s.row(R.drawable.ic_compress, getString(R.string.compress), Formatter.formatShortFileSize(this, it.size), () -> Compress.ask(this, u, it));
        if (it.video) s.row(R.drawable.ic_frame, getString(R.string.save_frame), null, () -> frame(it));
        else {
            s.row(R.drawable.ic_wallpaper, getString(R.string.wallpaper), null, () -> wallpaper(it));
            suite(s, it, "wall.Wall3dActivity", R.drawable.ic_wallpaper, R.string.wall3d, R.string.wall3d_sub);
            // SystemUI menetapkan nilai ini bila lapisan jam kaca sudah dimuat
            if (android.provider.Settings.Global.getInt(getContentResolver(), "cusrom_lock_capable", 0) == 1)
                suite(s, it, "lock.LockScreenActivity", R.drawable.ic_lock, R.string.lockscreen, R.string.lockscreen_sub);
        }
        s.row(R.drawable.ic_open, getString(R.string.open_with), null, () -> Actions.send(this, it, Intent.ACTION_VIEW, R.string.open_with));
        s.show();
    }

    /** Halaman Assistant CusRom yang menerima foto; tiada baris jika app itu tiada. */
    private void suite(U.Sheet s, Media.Item it, String page, int icon, int name, int sub) {
        Intent k = new Intent().setComponent(new ComponentName("my.cusrom.assistant", "my.cusrom.assistant." + page))
                .setData(it.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (getPackageManager().resolveActivity(k, 0) != null) s.row(icon, getString(name), getString(sub), () -> Actions.go(this, k));
    }

    private void wallpaper(Media.Item it) {
        try {
            startActivity(WallpaperManager.getInstance(this).getCropAndSetWallpaperIntent(it.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (Exception e) {
            Actions.send(this, it, Intent.ACTION_ATTACH_DATA, R.string.wallpaper);
        }
    }

    private void frame(Media.Item it) {
        long at = mp != null && ready ? mp.getCurrentPosition() : seek.getProgress();
        new Thread(() -> {
            boolean ok = false;
            try (android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever()) {
                r.setDataSource(this, it.uri);
                android.graphics.Bitmap b = r.getFrameAtTime(at * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST);
                ok = b != null && Store.image(this, b, Store.base(it.name) + "_" + at, false, 95, null) != null;
            } catch (Exception e) { Log.w(Media.TAG, "bingkai", e); }
            final boolean k = ok;
            ui.post(() -> u.toast(k ? R.string.saved : R.string.not_saved));
        }, "gal-frame").start();
    }

    private void info() {
        Media.Item it = pager.item();
        if (it == null) return;
        U.Sheet s = u.sheet(getString(R.string.info));
        if (it.date > 0) s.row(R.drawable.ic_info, DateUtils.formatDateTime(this, it.date, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_YEAR | DateUtils.FORMAT_SHOW_WEEKDAY | DateUtils.FORMAT_SHOW_TIME), null, null);
        String dim = it.w > 0 ? it.w + " × " + it.h + (it.video ? "" : String.format(Locale.ROOT, "  ·  %.1f MP", it.w * (long) it.h / 1e6)) : "";
        s.row(it.video ? R.drawable.ic_video : R.drawable.ic_photo, it.name, dim + (it.size > 0 ? (dim.isEmpty() ? "" : "  ·  ") + Formatter.formatShortFileSize(this, it.size) : "")
                + (it.video ? "  ·  " + Media.time(it.dur) : "") + "\n" + it.path, null);
        if (!it.video) try (InputStream in = getContentResolver().openInputStream(it.id >= 0 && checkSelfPermission(android.Manifest.permission.ACCESS_MEDIA_LOCATION)
                == android.content.pm.PackageManager.PERMISSION_GRANTED ? MediaStore.setRequireOriginal(it.uri) : it.uri)) {
            ExifInterface x = new ExifInterface(in);
            String m = x.getAttribute(ExifInterface.TAG_MODEL);
            StringBuilder t = new StringBuilder();
            double f = x.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0), e = x.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0),
                    mm = x.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0);
            if (f > 0) t.append(String.format(Locale.ROOT, "f/%.1f  ", f));
            if (e > 0) t.append(e >= 0.3 ? String.format(Locale.ROOT, "%.1f s  ", e) : "1/" + Math.round(1 / e) + " s  ");
            if (mm > 0) t.append(String.format(Locale.ROOT, "%.1f mm  ", mm));
            int iso = x.getAttributeInt(ExifInterface.TAG_ISO_SPEED_RATINGS, 0);
            if (iso > 0) t.append("ISO ").append(iso);
            if (m != null || t.length() > 0) s.row(R.drawable.ic_adjust, m == null ? getString(R.string.camera) : m, t.length() == 0 ? null : t, null);
            float[] ll = new float[2];
            if (x.getLatLong(ll) && (ll[0] != 0 || ll[1] != 0))
                s.row(R.drawable.ic_open, getString(R.string.location), String.format(Locale.ROOT, "%.5f, %.5f", ll[0], ll[1]), () ->
                        Actions.go(this, new Intent(Intent.ACTION_VIEW, Uri.parse(String.format(Locale.ROOT, "geo:%f,%f?q=%f,%f", ll[0], ll[1], ll[0], ll[1])))));
        } catch (Exception e) { Log.w(Media.TAG, "exif", e); }
        s.show();
    }

    // ------------------------------------------------------------------ video
    private MediaPlayer mp;
    private boolean ready;
    private AudioFocusRequest focus;

    private void icon(boolean playing) {
        play.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        play.setContentDescription(getString(playing ? R.string.pause : R.string.play));
    }

    private void toggle() {
        if (mp == null) { start(true); return; }
        if (!ready) return;
        if (mp.isPlaying()) { mp.pause(); icon(false); getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); chrome(true); return; }
        if (mp.getCurrentPosition() >= mp.getDuration() - 200) mp.seekTo(0);
        run();
    }

    private void run() {
        mp.start();
        icon(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ui.removeCallbacks(tick);
        ui.post(tick);
        ui.removeCallbacks(fade);
        ui.postDelayed(fade, 1500);
    }

    private final Runnable fade = () -> { if (mp != null && ready && mp.isPlaying() && chrome) chrome(false); };
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (mp == null || !ready) return;
            if (mp.isPlaying()) { seek.setProgress(mp.getCurrentPosition()); ui.postDelayed(this, 200); }
        }
    };

    private void start(boolean go) {
        Page p = pager.cur();
        Media.Item it = pager.item();
        if (p == null || it == null || !it.video) return;
        AudioAttributes aa = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build();
        final MediaPlayer m = new MediaPlayer();
        mp = m;
        ready = false;
        try {
            m.setAudioAttributes(aa);
            m.setDataSource(this, it.uri);
        } catch (Exception e) {
            Log.w(Media.TAG, "video", e);
            halt();
            u.toast(R.string.cannot_open);
            return;
        }
        AudioManager am = getSystemService(AudioManager.class);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(aa).setOnAudioFocusChangeListener(c -> {
            if (c < 0 && mp != null && ready && mp.isPlaying()) toggle();
        }).build();
        am.requestAudioFocus(focus);
        m.setOnVideoSizeChangedListener((x, w, h) -> { if (mp == m) p.videoSize(w, h); });
        m.setOnErrorListener((x, a, c) -> { if (mp == m) { halt(); u.toast(R.string.cannot_open); } return true; });
        m.setOnCompletionListener(x -> { if (mp == m) { icon(false); seek.setProgress(seek.getMax()); chrome(true); getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); } });
        m.setOnPreparedListener(x -> {
            if (mp != m) return;
            ready = true;
            it.dur = m.getDuration();
            seek.setMax(Math.max(1, m.getDuration()));
            total.setText(Media.time(m.getDuration()));
            if (seek.getProgress() > 0) m.seekTo(seek.getProgress(), MediaPlayer.SEEK_CLOSEST);
            if (go) run();
        });
        p.surface(s -> { if (mp == m) { m.setSurface(s); m.prepareAsync(); } });
    }

    private void halt() {
        ui.removeCallbacks(tick);
        ui.removeCallbacks(fade);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        MediaPlayer m = mp;
        mp = null;
        ready = false;
        if (m != null) {
            m.release();
            if (pager.cur() != null) pager.cur().noSurface();
        }
        if (focus != null) { getSystemService(AudioManager.class).abandonAudioFocusRequest(focus); focus = null; }
    }
}
