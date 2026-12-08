package my.cusrom.assistant.pc.shell;

import android.accessibilityservice.AccessibilityService;
import android.app.NotificationManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.Intent;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import my.cusrom.assistant.R;

/**
 * Tetapan pantas (sentuh Wi-Fi / bunyi / bateri di dulang). Jubin yang boleh diubah terus oleh app
 * sistem diubah di sini; yang tidak (Bluetooth) membuka panel/tetapan sistem.
 */
final class QuickPanel {
    private static boolean sTorch;
    private static CameraManager.TorchCallback sTorchCb;

    private QuickPanel() { }

    static View build(Shell s) {
        Context c = s.svc;
        watchTorch(c);
        LinearLayout p = Look.col(c);
        int pad = Look.dp(c, 12);
        p.setPadding(pad, pad, pad, Look.dp(c, 10));

        GridLayout g = new GridLayout(c);
        g.setColumnCount(2);
        WifiManager wifi = c.getSystemService(WifiManager.class);
        boolean wOn = wifi.isWifiEnabled();
        g.addView(tile(c, R.drawable.ic_m_wifi, "Wi-Fi", c.getString(wOn ? R.string.state_on : R.string.state_off), wOn, () -> {
            boolean ok = false;
            try { ok = wifi.setWifiEnabled(!wifi.isWifiEnabled()); } catch (Exception e) { Log.w(Shell.TAG, "wifi", e); }
            if (ok) s.h.postDelayed(() -> refresh(s), 400);
            else s.startActivity(new Intent("android.settings.panel.action.WIFI"));
        }, () -> s.startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS))));

        boolean bOn = false;
        try {
            BluetoothAdapter ba = c.getSystemService(BluetoothManager.class).getAdapter();
            bOn = ba != null && ba.isEnabled();
        } catch (Exception ignored) { }
        g.addView(tile(c, R.drawable.ic_m_bluetooth, "Bluetooth", c.getString(bOn ? R.string.state_on : R.string.state_off), bOn,
                () -> s.startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)), null));

        NotificationManager nm = c.getSystemService(NotificationManager.class);
        boolean dnd = nm.getCurrentInterruptionFilter() > NotificationManager.INTERRUPTION_FILTER_ALL;
        g.addView(tile(c, R.drawable.ic_m_dnd, c.getString(R.string.pcs_dnd), c.getString(dnd ? R.string.state_on : R.string.state_off), dnd, () -> {
            if (nm.isNotificationPolicyAccessGranted()) {
                nm.setInterruptionFilter(dnd ? NotificationManager.INTERRUPTION_FILTER_ALL : NotificationManager.INTERRUPTION_FILTER_PRIORITY);
                s.h.postDelayed(() -> refresh(s), 250);
            } else {
                s.startActivity(new Intent(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS));
            }
        }, () -> s.startActivity(new Intent(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS))));

        String torchId = torchCamera(c);
        if (torchId != null) {
            g.addView(tile(c, R.drawable.ic_m_flashlight, c.getString(R.string.pcs_torch), c.getString(sTorch ? R.string.state_on : R.string.state_off), sTorch, () -> {
                try { c.getSystemService(CameraManager.class).setTorchMode(torchId, !sTorch); } catch (Exception e) { Log.w(Shell.TAG, "torch", e); }
                s.h.postDelayed(() -> refresh(s), 250);
            }, null));
        }

        boolean auto = Settings.System.getInt(c.getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, 1) == 1;
        g.addView(tile(c, R.drawable.ic_m_rotate, c.getString(R.string.pcs_rotate), c.getString(auto ? R.string.pcs_rotate_auto : R.string.pcs_rotate_locked), !auto, () -> {
            try { Settings.System.putInt(c.getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, auto ? 0 : 1); } catch (Exception e) { Log.w(Shell.TAG, "rotate", e); }
            refresh(s);
        }, null));

        g.addView(tile(c, R.drawable.ic_m_screenshot, c.getString(R.string.pcs_screenshot), "", false,
                () -> s.global(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT, 450), null));
        p.addView(g, new LinearLayout.LayoutParams(-1, -2));

        // kecerahan & kelantangan media
        int br = Settings.System.getInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
        p.addView(slider(c, R.drawable.ic_m_sun, 255, br, v -> {
            try { Settings.System.putInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, Math.max(1, v)); }
            catch (Exception e) { Log.w(Shell.TAG, "brightness", e); }
        }));
        AudioManager am = c.getSystemService(AudioManager.class);
        p.addView(slider(c, R.drawable.ic_m_volume, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
                am.getStreamVolume(AudioManager.STREAM_MUSIC), v -> {
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0);
                    s.syncVolume();
                }));

        View div = new View(c);
        div.setBackgroundColor(Look.BORDER);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, Math.max(1, Look.dp(c, 1)));
        dl.topMargin = Look.dp(c, 8);
        p.addView(div, dl);
        LinearLayout ft = Look.row(c);
        ft.setPadding(Look.dp(c, 4), Look.dp(c, 8), 0, 0);
        BatteryManager bm = c.getSystemService(BatteryManager.class);
        int pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        boolean chg = bm.isCharging();
        Look.Battery b = new Look.Battery(c);
        b.set(pct, chg);
        ft.addView(b, new LinearLayout.LayoutParams(Look.dp(c, 21), Look.dp(c, 10)));
        String info = pct + "%";
        if (chg) {
            long left = bm.computeChargeTimeRemaining();
            info += " · " + (left > 0 ? c.getString(R.string.pcs_full_in, dur(left)) : c.getString(R.string.pcs_charging));
        }
        TextView bt = Look.text(c, info, 12, Look.TEXT2, false);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, -2, 1);
        bl.leftMargin = Look.dp(c, 8);
        ft.addView(bt, bl);
        ImageView gear = Look.icon(c, R.drawable.ic_m_settings, Look.TEXT2, 18);
        gear.setPadding(Look.dp(c, 2), Look.dp(c, 2), Look.dp(c, 2), Look.dp(c, 2));
        gear.setBackground(Look.press(c, 0, 8));
        gear.setContentDescription(c.getString(R.string.pcs_settings));
        gear.setOnClickListener(v -> s.startActivity(new Intent(Settings.ACTION_SETTINGS)));
        ft.addView(gear, new LinearLayout.LayoutParams(Look.dp(c, 30), Look.dp(c, 30)));
        p.addView(ft);
        return p;
    }

    private static String dur(long ms) {
        long m = ms / 60000;
        return m >= 60 ? (m / 60) + " j " + (m % 60) + " m" : m + " m";
    }

    private static void refresh(Shell s) {
        // bina semula panel yang sedang dibuka
        s.h.post(() -> { if (s.bar != null) s.onQuickRefresh(); });
    }

    private static View tile(Context c, int icon, String title, String sub, boolean on, Runnable click, Runnable longClick) {
        LinearLayout t = Look.row(c);
        t.setPadding(Look.dp(c, 10), Look.dp(c, 8), Look.dp(c, 8), Look.dp(c, 8));
        t.setBackground(Look.press(c, on ? Look.TILE_ON : Look.TILE, 12));
        t.addView(Look.icon(c, icon, on ? Look.ON_TILE_ON : Look.TEXT2, 18));
        LinearLayout tx = Look.col(c);
        tx.setPadding(Look.dp(c, 9), 0, 0, 0);
        tx.addView(Look.text(c, title, 12, on ? Look.ON_TILE_ON : Look.TEXT, true));
        if (!sub.isEmpty()) {
            TextView st = Look.text(c, sub, 10, on ? Look.ON_TILE_ON : Look.TEXT3, false);
            st.setPadding(0, Look.dp(c, 2), 0, 0);
            tx.addView(st);
        }
        t.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
        t.setOnClickListener(v -> click.run());
        if (longClick != null) t.setOnLongClickListener(v -> { longClick.run(); return true; });
        GridLayout.LayoutParams gl = new GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED),
                GridLayout.spec(GridLayout.UNDEFINED, 1f));
        gl.width = 0;
        gl.height = Look.dp(c, 52);
        gl.setMargins(Look.dp(c, 3), Look.dp(c, 3), Look.dp(c, 3), Look.dp(c, 3));
        t.setLayoutParams(gl);
        return t;
    }

    interface IntSink { void put(int v); }

    private static View slider(Context c, int icon, int max, int val, IntSink sink) {
        LinearLayout r = Look.row(c);
        r.setPadding(Look.dp(c, 6), Look.dp(c, 10), 0, 0);
        r.addView(Look.icon(c, icon, Look.TEXT2, 18));
        SeekBar sb = new SeekBar(c);
        sb.setMax(max);
        sb.setProgress(val);
        sb.setProgressTintList(android.content.res.ColorStateList.valueOf(Look.ACCENT));
        sb.setThumbTintList(android.content.res.ColorStateList.valueOf(Look.ACCENT));
        sb.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Look.BORDER));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean user) { if (user) sink.put(v); }
            @Override public void onStartTrackingTouch(SeekBar b) { }
            @Override public void onStopTrackingTouch(SeekBar b) { }
        });
        r.addView(sb, new LinearLayout.LayoutParams(0, Look.dp(c, 32), 1));
        return r;
    }

    private static String torchCamera(Context c) {
        try {
            CameraManager cm = c.getSystemService(CameraManager.class);
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics ch = cm.getCameraCharacteristics(id);
                Boolean f = ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                Integer face = ch.get(CameraCharacteristics.LENS_FACING);
                if (Boolean.TRUE.equals(f) && face != null && face == CameraCharacteristics.LENS_FACING_BACK) return id;
            }
        } catch (Exception e) {
            Log.w(Shell.TAG, "camera", e);
        }
        return null;
    }

    private static void watchTorch(Context c) {
        if (sTorchCb != null) return;
        sTorchCb = new CameraManager.TorchCallback() {
            @Override public void onTorchModeChanged(String id, boolean on) { sTorch = on; }
        };
        try { c.getSystemService(CameraManager.class).registerTorchCallback(sTorchCb, null); } catch (Exception ignored) { }
    }
}
