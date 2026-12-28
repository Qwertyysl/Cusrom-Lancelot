package my.cusrom.gallery;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.text.format.DateUtils;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Grid foto mengikut hari. Cubit = lebih atau kurang lajur; tekan lama lalu seret = pilih banyak. */
final class Grid extends ListView {
    interface Listener {
        void open(int index, View cell);
        void selection(int n);
    }

    private final U u;
    private final Listener l;
    private List<Media.Item> items = new ArrayList<>();
    /** Baris: >= 0 item pertama; < 0 = pengepala bagi item -(n+1). */
    private int[] rows = new int[0];
    private int cols, base;
    private boolean headers = true, selecting, single;
    final Set<Long> chosen = new LinkedHashSet<>();
    private final ScaleGestureDetector pinch;
    private boolean pinched;
    private int dragFrom = -1, dragLast = -1;
    private Set<Long> dragBase;
    private final Drawable tick, play, heart;

    Grid(U u, Listener l) {
        super(u.c);
        this.u = u;
        this.l = l;
        base = u.c.getSharedPreferences("gal", 0).getInt("cols", 4);
        setDivider(null);
        setSelector(new android.graphics.drawable.ColorDrawable(0));
        setClipToPadding(false);
        setFastScrollEnabled(true);
        setVerticalScrollBarEnabled(false);
        setScrollingCacheEnabled(false);
        tick = icon(R.drawable.ic_check, u.ink);
        play = icon(R.drawable.ic_play, 0xFFFFFFFF);
        heart = icon(R.drawable.ic_heart_on, 0xFFFFFFFF);
        pinch = new ScaleGestureDetector(u.c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                float s = d.getScaleFactor();
                if (s < 1.25f && s > 0.8f) return false;
                pinched = true;
                int n = Math.max(3, Math.min(6, base + (s > 1 ? -1 : 1)));
                if (n != base) {
                    base = n;
                    u.c.getSharedPreferences("gal", 0).edit().putInt("cols", n).apply();
                    layoutCols();
                }
                return true;
            }
        });
        setAdapter(ad);
    }

    private Drawable icon(int res, int color) {
        Drawable d = u.c.getDrawable(res).mutate();
        d.setTintList(ColorStateList.valueOf(color));
        return d;
    }

    void single(boolean on) { single = on; }

    void set(List<Media.Item> list, boolean byDay) {
        items = list;
        headers = byDay;
        if (selecting) {
            Set<Long> live = new LinkedHashSet<>();
            for (Media.Item i : list) if (chosen.contains(i.id)) live.add(i.id);
            chosen.retainAll(live);
            if (chosen.isEmpty()) end(); else l.selection(chosen.size());
        }
        build();
    }

    List<Media.Item> items() { return items; }

    List<Media.Item> picked() {
        List<Media.Item> out = new ArrayList<>();
        for (Media.Item i : items) if (chosen.contains(i.id)) out.add(i);
        return out;
    }

    boolean selecting() { return selecting; }

    void end() {
        selecting = false;
        chosen.clear();
        refresh();
        l.selection(0);
    }

    void all() {
        boolean every = chosen.size() == items.size();
        chosen.clear();
        if (!every) for (Media.Item i : items) chosen.add(i.id);
        if (chosen.isEmpty()) end(); else { refresh(); l.selection(chosen.size()); }
    }

    private void refresh() { for (int i = 0; i < getChildCount(); i++) getChildAt(i).invalidate(); }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (w != ow) post(this::layoutCols);
    }

    /** Lajur mengikut lebar: saiz petak yang sama dalam potret dan landskap. */
    private void layoutCols() {
        int w = getWidth() - getPaddingLeft() - getPaddingRight();
        if (w <= 0) return;
        int small = Math.min(getResources().getDisplayMetrics().widthPixels, getResources().getDisplayMetrics().heightPixels);
        int n = Math.max(base, Math.round((float) w * base / Math.max(1, small)));
        if (n == cols) return;
        int at = first();
        cols = n;
        build();
        if (at > 0) show(at);
    }

    private int first() {
        int r = getFirstVisiblePosition();
        return r < 0 || r >= rows.length ? 0 : rows[r] >= 0 ? rows[r] : -rows[r] - 1;
    }

    void show(int index) {
        for (int r = 0; r < rows.length; r++)
            if (rows[r] >= 0 && index >= rows[r] && index < rows[r] + cols) {
                if (r < getFirstVisiblePosition() || r > getLastVisiblePosition()) setSelectionFromTop(r, getHeight() / 3);
                return;
            }
    }

    private void build() {
        if (cols == 0) return;
        int[] r = new int[items.size() * 2 + 2];
        int n = 0;
        Calendar c = Calendar.getInstance();
        long day = Long.MIN_VALUE;
        for (int i = 0; i < items.size(); ) {
            int end = items.size();
            if (headers) {
                day = day(c, items.get(i).date);
                r[n++] = -i - 1;
                end = i + 1;
                while (end < items.size() && day(c, items.get(end).date) == day) end++;
            }
            for (; i < end; i += cols) r[n++] = i;
            i = end;
        }
        rows = java.util.Arrays.copyOf(r, n);
        ad.notifyDataSetChanged();
    }

    private static long day(Calendar c, long ms) {
        c.setTimeInMillis(ms);
        return c.get(Calendar.YEAR) * 400L + c.get(Calendar.DAY_OF_YEAR);
    }

    /** Bilangan item pada baris bermula `from` (berhenti di sempadan hari). */
    private int count(int row) {
        int from = rows[row];
        int next = row + 1 < rows.length ? rows[row + 1] : items.size();
        if (next < 0) next = -next - 1;
        return Math.min(cols, next - from);
    }

    private String title(long ms) {
        if (DateUtils.isToday(ms)) return u.c.getString(R.string.today);
        if (DateUtils.isToday(ms + DateUtils.DAY_IN_MILLIS)) return u.c.getString(R.string.yesterday);
        return DateUtils.formatDateTime(u.c, ms, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_WEEKDAY | DateUtils.FORMAT_ABBREV_WEEKDAY);
    }

    private final BaseAdapter ad = new BaseAdapter() {
        @Override public int getCount() { return rows.length; }
        @Override public Object getItem(int p) { return rows[p]; }
        @Override public long getItemId(int p) { return p; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int p) { return rows[p] < 0 ? 0 : 1; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int p) { return false; }

        @Override public View getView(int p, View v, ViewGroup g) {
            if (rows[p] < 0) {
                TextView t = v instanceof TextView ? (TextView) v : u.label("", 15, u.text, true);
                t.setPadding(u.dp(14), u.dp(18), u.dp(14), u.dp(8));
                t.setText(title(items.get(-rows[p] - 1).date));
                return t;
            }
            Row r = v instanceof Row && ((Row) v).getChildCount() == cols ? (Row) v : new Row();
            r.bind(rows[p], count(p));
            return r;
        }
    };

    private final class Row extends LinearLayout {
        Row() {
            super(u.c);
            for (int i = 0; i < cols; i++) addView(new Cell(), new LayoutParams(0, 0, 1));
        }

        void bind(int from, int n) {
            for (int i = 0; i < cols; i++) ((Cell) getChildAt(i)).bind(i < n ? from + i : -1);
        }

        @Override protected void onMeasure(int w, int h) {
            int gap = u.dp(3), width = MeasureSpec.getSize(w), pad = u.dp(4);
            int side = (width - 2 * pad - gap * (cols - 1)) / cols;
            for (int i = 0; i < cols; i++) getChildAt(i).measure(MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY));
            setMeasuredDimension(width, side + gap);
        }

        @Override protected void onLayout(boolean c, int l, int t, int r, int b) {
            int gap = u.dp(3), x = u.dp(4);
            for (int i = 0; i < cols; i++) {
                View v = getChildAt(i);
                v.layout(x, 0, x + v.getMeasuredWidth(), v.getMeasuredHeight());
                x += v.getMeasuredWidth() + gap;
            }
        }
    }

    final class Cell extends ImageView {
        int index = -1;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        Cell() {
            super(u.c);
            setScaleType(ScaleType.CENTER_CROP);
            setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), u.dp(8)); }
            });
            setClipToOutline(true);
            setBackgroundColor(u.dark ? 0x22FFFFFF : 0x18000000);
            setOnClickListener(v -> {
                if (index < 0) return;
                if (selecting) toggle(index); else l.open(index, this);
            });
            setOnLongClickListener(v -> {
                if (index < 0 || single) return false;
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                selecting = true;
                chosen.add(items.get(index).id);
                dragFrom = dragLast = index;
                dragBase = new LinkedHashSet<>(chosen);
                Grid.this.refresh();
                l.selection(chosen.size());
                return true;
            });
        }

        void bind(int i) {
            index = i;
            setVisibility(i < 0 ? INVISIBLE : VISIBLE);
            if (i < 0) { Thumbs.clear(this); setImageDrawable(null); return; }
            Media.Item it = items.get(i);
            setContentDescription(it.name);
            Thumbs.into(this, it);
        }

        @Override public void onDrawForeground(Canvas c) {
            super.onDrawForeground(c);
            if (index < 0 || index >= items.size()) return;
            Media.Item it = items.get(index);
            int w = getWidth(), h = getHeight(), m = u.dp(6);
            if (it.video) {
                String t = Media.time(it.dur);
                p.setTextSize(u.dp(11));
                p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                float tw = p.measureText(t);
                r.set(w - m - tw - u.dp(22), h - m - u.dp(18), w - m, h - m);
                p.setColor(0x99000000);
                c.drawRoundRect(r, u.dp(9), u.dp(9), p);
                p.setColor(0xFFFFFFFF);
                c.drawText(t, r.right - tw - u.dp(6), r.centerY() + u.dp(4), p);
                int s = u.dp(11), x = Math.round(r.left) + u.dp(4), y = Math.round(r.centerY() - s / 2f);
                play.setBounds(x, y, x + s, y + s);
                play.draw(c);
            }
            if (it.fav) {
                int s = u.dp(15);
                heart.setBounds(m, h - m - s, m + s, h - m);
                heart.draw(c);
            }
            if (selecting) {
                boolean on = chosen.contains(it.id);
                float q = u.dp(11), x = w - m - q, y = m + q;
                if (on) c.drawColor(u.dark ? 0x55000000 : 0x55FFFFFF);
                p.setColor(on ? u.accent : 0x66000000);
                c.drawCircle(x, y, q, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(u.dp(1.5f));
                p.setColor(0xFFFFFFFF);
                c.drawCircle(x, y, q, p);
                p.setStyle(Paint.Style.FILL);
                if (on) {
                    int s = u.dp(8);
                    tick.setBounds((int) x - s, (int) y - s, (int) x + s, (int) y + s);
                    tick.draw(c);
                }
            }
        }
    }

    private void toggle(int i) {
        long id = items.get(i).id;
        if (!chosen.remove(id)) chosen.add(id);
        if (chosen.isEmpty()) end(); else { refresh(); l.selection(chosen.size()); }
    }

    private int at(float x, float y) {
        int r = pointToPosition((int) x, (int) y);
        if (r < 0 || r >= rows.length || rows[r] < 0) return -1;
        int c = (int) ((x - getPaddingLeft()) * cols / Math.max(1, getWidth() - getPaddingLeft() - getPaddingRight()));
        return rows[r] + Math.max(0, Math.min(count(r) - 1, c));
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) { pinched = false; dragFrom = -1; }
        if (dragFrom >= 0) {   // tekan lama tadi: seret memilih julat
            if (a == MotionEvent.ACTION_MOVE) {
                int i = at(e.getX(), e.getY());
                if (i >= 0 && i != dragLast) {
                    dragLast = i;
                    chosen.clear();
                    chosen.addAll(dragBase);
                    for (int k = Math.min(dragFrom, i); k <= Math.max(dragFrom, i); k++) chosen.add(items.get(k).id);
                    refresh();
                    l.selection(chosen.size());
                }
                int edge = u.dp(72);
                if (e.getY() < getPaddingTop() + edge) scrollListBy(-u.dp(10));
                else if (e.getY() > getHeight() - getPaddingBottom() - edge) scrollListBy(u.dp(10));
                return true;
            }
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                dragFrom = -1;
                e.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(e);
                return true;
            }
        }
        if (e.getPointerCount() > 1 || pinched) {
            if (!pinched) {
                MotionEvent c = MotionEvent.obtain(e);
                c.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(c);
                c.recycle();
                pinched = true;
            }
            pinch.onTouchEvent(e);
            return true;
        }
        pinch.onTouchEvent(e);
        return super.dispatchTouchEvent(e);
    }
}
