package my.cusrom.gallery;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import my.cusrom.glass.GlassKit;

/** Foto mengikut hari dan album. */
public class MainActivity extends Activity implements Grid.Listener {
    private static final int PHOTOS = 0, ALBUMS = 1, REQ_PERM = 5;
    private static final long FAV = -1, VID = -2, TRASH = -3, NONE = Long.MIN_VALUE;

    protected U u;
    private FrameLayout root;
    private Grid grid;
    private ScrollView albumView;
    private LinearLayout top, tabs, actions;
    private TextView empty;
    private int tab = PHOTOS;
    /** Album terbuka (NONE = tiada). */
    private long album = NONE;
    private String albumName;
    private List<Media.Item> all = new ArrayList<>(), bin = new ArrayList<>();
    private Insets bars = Insets.NONE;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean back, loaded;
    private int loading;
    private final OnBackInvokedCallback onBack = this::goBack;

    protected boolean pick() { return false; }
    /** Pemilih: jenis yang diterima. */
    protected Predicate<Media.Item> accept() { return i -> true; }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        u = new U(this, false);
        if (!GlassKit.page(this, u.bg, u.dark)) getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(u.bg));
        U.edge(this, !u.dark);
        if (b != null) { tab = b.getInt("tab"); album = b.getLong("album", NONE); albumName = b.getString("name"); }
        root = new FrameLayout(this);
        grid = new Grid(u, this);
        grid.single(pick());
        albumView = new ScrollView(this);
        albumView.setClipToPadding(false);
        albumView.setVerticalScrollBarEnabled(false);
        empty = u.label("", 16, u.sub, false);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(u.dp(40), 0, u.dp(40), 0);
        root.addView(grid);
        root.addView(albumView);
        root.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        tabs = floating();
        actions = floating();
        root.setOnApplyWindowInsetsListener((v, i) -> { bars = U.bars(i); place(); return i; });
        setContentView(root);
        render();
        if (granted()) load(); else askPermission();
        getContentResolver().registerContentObserver(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), true, watch);
    }

    @Override protected void onSaveInstanceState(Bundle o) {
        super.onSaveInstanceState(o);
        o.putInt("tab", tab);
        o.putLong("album", album);
        o.putString("name", albumName);
    }

    @Override protected void onDestroy() {
        getContentResolver().unregisterContentObserver(watch);
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override protected void onResume() {
        super.onResume();
        if (!loaded && granted()) load();   // kebenaran diberi dalam Tetapan
        else if (loaded && last >= 0 && Media.shown == grid.items()) grid.show(last);
        last = -1;
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_BACKGROUND) Thumbs.trim();
    }

    private LinearLayout floating() {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER);
        l.setPadding(u.dp(6), u.dp(4), u.dp(6), u.dp(4));
        l.setBackground(u.bar(u.dp(28)));
        l.setElevation(u.dp(6));
        l.setClickable(true);
        root.addView(l, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        return l;
    }

    /** Ruang untuk bar sistem, tajuk dan bar bawah; potret dan landskap. */
    private void place() {
        int head = bars.top + u.dp(64), foot = bars.bottom + u.dp(92);
        top.setPadding(bars.left + u.dp(20), bars.top + u.dp(8), bars.right + u.dp(8), u.dp(8));
        grid.setPadding(bars.left, head, bars.right, foot);
        albumView.setPadding(bars.left, head, bars.right, foot);
        for (LinearLayout l : new LinearLayout[] {tabs, actions}) {
            FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) l.getLayoutParams();
            p.bottomMargin = bars.bottom + u.dp(14);
            l.setLayoutParams(p);
        }
    }

    // ------------------------------------------------------------------ kebenaran
    private static final String[] PERMS = {Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.ACCESS_MEDIA_LOCATION};

    private boolean granted() {
        return checkSelfPermission(PERMS[0]) == PackageManager.PERMISSION_GRANTED || checkSelfPermission(PERMS[1]) == PackageManager.PERMISSION_GRANTED;
    }

    private void askPermission() { requestPermissions(PERMS, REQ_PERM); }

    @Override public void onRequestPermissionsResult(int q, String[] p, int[] r) {
        if (q != REQ_PERM) return;
        if (granted()) { load(); return; }
        empty.setVisibility(View.VISIBLE);
        empty.setText(R.string.need_access);
        empty.setOnClickListener(v -> {
            if (shouldShowRequestPermissionRationale(PERMS[0])) askPermission();
            else Actions.go(this, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null)));
        });
    }

    // ------------------------------------------------------------------ data
    private final ContentObserver watch = new ContentObserver(new Handler(Looper.getMainLooper())) {
        @Override public void onChange(boolean self) { ui.removeCallbacks(reload); ui.postDelayed(reload, 350); }
    };
    private final Runnable reload = () -> { if (granted()) load(); };

    private void load() {
        final int me = ++loading;
        new Thread(() -> {
            Predicate<Media.Item> ok = accept();
            List<Media.Item> a = Media.load(this, false), t = pick() ? new ArrayList<>() : Media.load(this, true);
            if (pick()) a.removeIf(i -> !ok.test(i));
            ui.post(() -> {
                if (me != loading || isDestroyed()) return;
                all = a;
                bin = t;
                loaded = true;
                render();
            });
        }, "gal-load").start();
    }

    private List<Media.Item> current() {
        if (album == NONE) return all;
        if (album == TRASH) return bin;
        List<Media.Item> o = new ArrayList<>();
        for (Media.Item i : all) if (album == FAV ? i.fav : album == VID ? i.video : i.bucketId == album) o.add(i);
        return o;
    }

    // ------------------------------------------------------------------ paparan
    private void render() {
        boolean list = tab == PHOTOS || album != NONE;
        grid.setVisibility(list ? View.VISIBLE : View.GONE);
        albumView.setVisibility(list ? View.GONE : View.VISIBLE);
        List<Media.Item> cur = list ? current() : all;
        if (list) grid.set(cur, album != TRASH); else buildAlbums();
        empty.setVisibility(loaded && cur.isEmpty() && (list || bin.isEmpty()) ? View.VISIBLE : View.GONE);
        if (loaded) { empty.setText(album == TRASH ? R.string.empty_trash : R.string.empty); empty.setOnClickListener(null); empty.setClickable(false); }
        header();
        footer();
        backKey();
    }

    private void backKey() {
        boolean want = grid.selecting() || album != NONE || tab != PHOTOS;
        if (want == back) return;
        back = want;
        OnBackInvokedDispatcher d = getOnBackInvokedDispatcher();
        if (want) d.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, onBack);
        else d.unregisterOnBackInvokedCallback(onBack);
    }

    protected final List<Media.Item> items() { return grid.items(); }

    private void goBack() {
        if (grid.selecting()) { grid.end(); return; }
        if (album != NONE) { album = NONE; albumName = null; }
        else tab = PHOTOS;
        render();
    }

    private void header() {
        top.removeAllViews();
        boolean sel = grid.selecting();
        if (sel || album != NONE) {
            ImageView b = u.icon(sel ? R.drawable.ic_close : R.drawable.ic_back, sel ? R.string.cancel : R.string.back, v -> goBack());
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(u.dp(48), u.dp(48));
            p.setMarginStart(-u.dp(12));
            top.addView(b, p);
        }
        String s = sel ? getString(R.string.n_selected, grid.chosen.size()) : albumName != null ? albumName
                : pick() ? getString(R.string.pick) : getString(tab == PHOTOS ? R.string.photos : R.string.albums);
        TextView t = u.label(s, sel || album != NONE ? 20 : 28, u.text, true);
        t.setMaxLines(1);
        top.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        if (sel) {
            TextView a = u.pill(getString(R.string.select_all), false, v -> grid.all());
            top.addView(a, new LinearLayout.LayoutParams(-2, u.dp(40)));
        } else if (album == TRASH && !bin.isEmpty()) {
            TextView a = u.pill(getString(R.string.empty_bin), false, v ->
                    u.ask(getString(R.string.empty_bin), getString(R.string.delete_forever_q, bin.size()), R.string.delete, () -> Actions.delete(this, bin)));
            top.addView(a, new LinearLayout.LayoutParams(-2, u.dp(40)));
        }
        View sp = new View(this);
        top.addView(sp, new LinearLayout.LayoutParams(u.dp(12), 1));
    }

    private void footer() {
        boolean sel = grid.selecting();
        actions.setVisibility(sel ? View.VISIBLE : View.GONE);
        tabs.setVisibility(sel || album != NONE ? View.GONE : View.VISIBLE);
        if (sel) {
            actions.removeAllViews();
            if (album == TRASH) {
                actions.addView(u.tool(R.drawable.ic_restore, R.string.restore, v -> { Actions.trash(this, grid.picked(), false); }));
                actions.addView(u.tool(R.drawable.ic_trash, R.string.delete, v -> {
                    List<Media.Item> p = grid.picked();
                    u.ask(getString(R.string.delete), getString(R.string.delete_forever_q, p.size()), R.string.delete, () -> Actions.delete(this, p));
                }));
                return;
            }
            boolean every = true;
            for (Media.Item i : grid.picked()) every &= i.fav;
            final boolean on = !every;
            actions.addView(u.tool(R.drawable.ic_share, R.string.share, v -> Actions.share(this, grid.picked())));
            actions.addView(u.tool(every ? R.drawable.ic_heart_on : R.drawable.ic_heart, R.string.favourite, v -> { Actions.favourite(this, grid.picked(), on); grid.end(); }));
            actions.addView(u.tool(R.drawable.ic_trash, R.string.delete, v -> Actions.trash(this, grid.picked(), true)));
            return;
        }
        tabs.removeAllViews();
        tabs.addView(tabButton(R.drawable.ic_photo, R.string.photos, PHOTOS));
        tabs.addView(tabButton(R.drawable.ic_album, R.string.albums, ALBUMS));
    }

    private View tabButton(int icon, int name, int which) {
        LinearLayout b = u.tool(icon, name, v -> {
            if (tab == which) { if (which == PHOTOS) grid.setSelection(0); else albumView.smoothScrollTo(0, 0); return; }
            tab = which;
            render();
        });
        b.setMinimumWidth(u.dp(88));
        if (tab == which) { u.tint(b, u.accent); b.setSelected(true); }
        return b;
    }

    private void buildAlbums() {
        int y = albumView.getScrollY();
        albumView.removeAllViews();
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(u.dp(14), u.dp(6), u.dp(14), 0);
        List<Media.Item> fav = new ArrayList<>(), vid = new ArrayList<>();
        for (Media.Item i : all) { if (i.fav) fav.add(i); if (i.video) vid.add(i); }
        // jalan pintas
        LinearLayout quick = null;
        Object[][] q = {{R.drawable.ic_heart, R.string.favourites, FAV, fav.size()}, {R.drawable.ic_video, R.string.videos, VID, vid.size()},
                {R.drawable.ic_trash, R.string.trash, TRASH, bin.size()}};
        int n = 0;
        for (Object[] o : q) {
            if (pick() && (long) o[2] == TRASH) continue;
            if (n++ % 3 == 0) { quick = new LinearLayout(this); col.addView(quick); }
            LinearLayout b = new LinearLayout(this);
            b.setOrientation(LinearLayout.VERTICAL);
            b.setPadding(u.dp(14), u.dp(14), u.dp(14), u.dp(12));
            b.setBackground(u.press(u.pane(u.card, u.dp(20)), u.dp(20)));
            ImageView i = new ImageView(this);
            i.setImageResource((int) o[0]);
            i.setImageTintList(android.content.res.ColorStateList.valueOf(u.accent));
            b.addView(i, new LinearLayout.LayoutParams(u.dp(24), u.dp(24)));
            TextView t = u.label(getString((int) o[1]), 14, u.text, true);
            t.setMaxLines(1);
            t.setPadding(0, u.dp(10), 0, 0);
            b.addView(t);
            b.addView(u.label(String.valueOf(o[3]), 13, u.sub, false));
            b.setOnClickListener(v -> openAlbum((long) o[2], getString((int) o[1])));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
            p.setMargins(u.dp(4), u.dp(4), u.dp(4), u.dp(10));
            quick.addView(b, p);
        }
        List<Media.Album> al = Media.albums(all);
        int w = getResources().getDisplayMetrics().widthPixels - bars.left - bars.right;
        int per = Math.max(2, w / u.dp(190));
        LinearLayout row = null;
        for (int i = 0; i < al.size(); i++) {
            if (i % per == 0) { row = new LinearLayout(this); col.addView(row); }
            row.addView(card(al.get(i)), new LinearLayout.LayoutParams(0, -2, 1));
        }
        if (row != null) for (int i = al.size(); i % per != 0; i++) row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        albumView.addView(col);
        albumView.post(() -> albumView.scrollTo(0, y));
    }

    private View card(Media.Album a) {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setPadding(u.dp(4), u.dp(4), u.dp(4), u.dp(12));
        b.setBackground(u.press(null, u.dp(22)));
        ImageView i = new ImageView(this) {
            @Override protected void onMeasure(int w, int h) { super.onMeasure(w, w); }
        };
        i.setScaleType(ImageView.ScaleType.CENTER_CROP);
        i.setBackground(u.pane(u.card, u.dp(20)));
        i.setClipToOutline(true);
        Thumbs.into(i, a.items.get(0));
        b.addView(i, new LinearLayout.LayoutParams(-1, -2));
        TextView t = u.label(a.name, 15, u.text, true);
        t.setMaxLines(1);
        t.setPadding(u.dp(6), u.dp(8), u.dp(6), 0);
        b.addView(t);
        TextView n = u.label(String.valueOf(a.items.size()), 13, u.sub, false);
        n.setPadding(u.dp(6), u.dp(1), u.dp(6), 0);
        b.addView(n);
        b.setContentDescription(a.name);
        b.setOnClickListener(v -> openAlbum(a.id, a.name));
        return b;
    }

    private void openAlbum(long id, String name) {
        album = id;
        albumName = name;
        render();
        grid.setSelection(0);
    }

    // ------------------------------------------------------------------ grid
    static int last = -1;

    @Override public void open(int index, View cell) {
        if (album == TRASH) {   // tong sampah: pilih untuk pulih atau padam
            Media.Item i = grid.items().get(index);
            u.sheet(i.name).row(R.drawable.ic_restore, getString(R.string.restore), null, () -> Actions.trash(this, List.of(i), false))
                    .row(R.drawable.ic_trash, getString(R.string.delete), getString(R.string.delete_forever), () -> Actions.delete(this, List.of(i))).show();
            return;
        }
        Media.shown = grid.items();
        Intent i = new Intent(this, ViewerActivity.class).putExtra("at", index);
        startActivity(i, android.app.ActivityOptions.makeScaleUpAnimation(cell, 0, 0, cell.getWidth(), cell.getHeight()).toBundle());
    }

    /** Pilihan berubah: kepala dan bar sahaja, grid tidak dibina semula. */
    @Override public void selection(int n) {
        header();
        footer();
        backKey();
    }

    @Override protected void onActivityResult(int req, int res, Intent d) {
        if (req == Actions.REQ && res == RESULT_OK && grid.selecting()) grid.end();
    }
}
