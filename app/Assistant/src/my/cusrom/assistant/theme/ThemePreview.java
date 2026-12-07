package my.cusrom.assistant.theme;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.view.View;
import java.util.ArrayList;
import java.util.List;
import my.cusrom.assistant.R;
import my.cusrom.assistant.ui.Ui;

/**
 * Pratonton fon + bentuk ikon SEBELUM digunakan: jam, 8 ikon app sebenar dipotong ikut topeng
 * bentuk terpilih, dan teks contoh dalam 3 saiz. Dilukis sendiri — tiada overlay dihidupkan.
 */
final class ThemePreview extends View {
    /** Topeng lalai AOSP (bulat), viewport 100x100. */
    static final String CIRCLE = "M50,0A50,50,0,1,1,50,100A50,50,0,1,1,50,0Z";

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final List<Bitmap> icons = new ArrayList<>();
    private final List<String> labels = new ArrayList<>();
    private final Ui.Pal pal;
    private Typeface face = Typeface.DEFAULT;
    private Path mask;
    private String sampleTitle, sampleBody;

    ThemePreview(Context c) {
        super(c);
        pal = Ui.pal(c);
        sampleTitle = c.getString(R.string.theme_prev_title);
        sampleBody = c.getString(R.string.theme_prev_body);
        // Senarai app dimuat di latar (boleh lambat bila banyak app); lukis semula bila siap
        new Thread(() -> {
            List<Bitmap> ic = new ArrayList<>();
            List<String> lb = new ArrayList<>();
            loadApps(c, ic, lb);
            post(() -> { icons.addAll(ic); labels.addAll(lb); invalidate(); });
        }, "theme-preview").start();
        setShape(null);
        setMinimumHeight(Ui.dp(c, 360));
    }

    void setFont(Typeface t) {
        face = t == null ? Typeface.DEFAULT : t;
        invalidate();
    }

    /** pathData viewport 100x100; null = bulat lalai. */
    void setShape(String pathData) {
        mask = parse(pathData == null ? CIRCLE : pathData);
        invalidate();
    }

    private static Path parse(String d) {
        try {
            return (Path) Class.forName("android.util.PathParser")
                    .getMethod("createPathFromPathData", String.class).invoke(null, d);
        } catch (Throwable t) {
            Path p = new Path();
            p.addRoundRect(new RectF(0, 0, 100, 100), 24, 24, Path.Direction.CW);
            return p;
        }
    }

    /** 8 app pelancar pertama (ikut label), lapisan ikon adaptif dilukis tanpa topeng sistem. */
    private void loadApps(Context c, List<Bitmap> icons, List<String> labels) {
        PackageManager pm = c.getPackageManager();
        List<ResolveInfo> ri = pm.queryIntentActivities(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
        int px = Ui.dp(c, 48);
        for (ResolveInfo r : ri) {
            if (icons.size() >= 8) break;
            Drawable d = r.loadIcon(pm);
            Bitmap bm = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(bm);
            if (d instanceof AdaptiveIconDrawable) {
                // Lapisan 108 unit, 72 kelihatan -> kembangkan 25% setiap sisi
                int pad = px / 4;
                AdaptiveIconDrawable a = (AdaptiveIconDrawable) d;
                for (Drawable l : new Drawable[]{a.getBackground(), a.getForeground()}) {
                    if (l == null) continue;
                    l.setBounds(-pad, -pad, px + pad, px + pad);
                    l.draw(cv);
                }
            } else {
                cv.drawColor(pal.surfaceHi);
                int in = px / 8;
                d.setBounds(in, in, px - in, px - in);
                d.draw(cv);
            }
            icons.add(bm);
            labels.add(String.valueOf(r.loadLabel(pm)));
        }
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), Ui.dp(getContext(), 360));
    }

    @Override
    protected void onDraw(Canvas c) {
        Context ctx = getContext();
        float W = getWidth(), pad = Ui.dp(ctx, 20);
        paint.setColor(pal.surfaceHi);
        c.drawRoundRect(new RectF(0, 0, W, getHeight()), Ui.dp(ctx, 28), Ui.dp(ctx, 28), paint);

        paint.setTypeface(face);
        paint.setColor(pal.onSurface);
        paint.setTextSize(Ui.dp(ctx, 44));
        float y = pad + Ui.dp(ctx, 44);
        c.drawText("12:40", pad, y, paint);

        // Grid 4x2 ikon
        float cell = (W - pad * 2) / 4f, ic = Ui.dp(ctx, 48);
        y += Ui.dp(ctx, 20);
        paint.setTextSize(Ui.dp(ctx, 11));
        paint.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < icons.size(); i++) {
            float cx = pad + cell * (i % 4) + cell / 2, top = y + (i / 4) * (ic + Ui.dp(ctx, 30));
            c.save();
            c.translate(cx - ic / 2, top);
            Path m = new Path(mask);
            Matrix mx = new Matrix();
            mx.setScale(ic / 100f, ic / 100f);
            m.transform(mx);
            c.clipPath(m);
            c.drawBitmap(icons.get(i), 0, 0, null);
            c.restore();
            paint.setColor(pal.onSurfaceVar);
            String l = TextUtils.ellipsize(labels.get(i), new android.text.TextPaint(paint), cell - Ui.dp(ctx, 4),
                    TextUtils.TruncateAt.END).toString();
            c.drawText(l, cx, top + ic + Ui.dp(ctx, 16), paint);
        }
        paint.setTextAlign(Paint.Align.LEFT);
        y += (ic + Ui.dp(ctx, 30)) * 2 + Ui.dp(ctx, 18);

        paint.setColor(pal.onSurface);
        paint.setTextSize(Ui.dp(ctx, 22));
        c.drawText(sampleTitle, pad, y, paint);
        y += Ui.dp(ctx, 26);
        paint.setColor(pal.onSurfaceVar);
        paint.setTextSize(Ui.dp(ctx, 15));
        c.drawText(TextUtils.ellipsize(sampleBody, new android.text.TextPaint(paint), W - pad * 2,
                TextUtils.TruncateAt.END).toString(), pad, y, paint);
        y += Ui.dp(ctx, 22);
        paint.setTextSize(Ui.dp(ctx, 12));
        c.drawText("0123456789 · AaBbCc", pad, y, paint);
    }
}
