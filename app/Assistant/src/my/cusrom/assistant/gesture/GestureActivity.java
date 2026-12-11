package my.cusrom.assistant.gesture;

import android.app.Activity;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.LinearLayout;
import my.cusrom.assistant.R;
import my.cusrom.assistant.helper.Features;
import my.cusrom.assistant.ui.Ui;

/** Settings › Sistem › Gerak isyarat (Assistant): screenshot 3 jari, angkat untuk bangunkan & mod poket. */
public class GestureActivity extends Activity {
    /** Dibaca oleh CusRomGestureService dalam system_server (services.jar). */
    public static final String KEY_3F = "cusrom_three_finger_screenshot";
    /** Ditulis oleh servis sistem semasa boot — tanda ROM menyokong gerak isyarat ini. */
    public static final String KEY_READY = "cusrom_gesture_service";
    /** Angkat untuk bangunkan (LiftWake dalam system_server). */
    public static final String KEY_LIFT = "cusrom_lift_wake";
    public static final String KEY_LIFT_SENSOR = "cusrom_lift_sensor";
    /** Ikon + nama di atas kad Recents (RecentsFlag dalam system_server). */
    public static final String KEY_RECENTS = "cusrom_recents_icons";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, getString(R.string.gesture_title), null);
        boolean ready = Settings.Secure.getInt(getContentResolver(), KEY_READY, 0) == 1;

        Ui.section(root, getString(R.string.gesture_sec_screenshot));
        LinearLayout g = Ui.group(root);
        Ui.toggle(g, R.drawable.ic_m_gesture, getString(R.string.gesture_3f_toggle),
                getString(ready ? R.string.gesture_3f_sub : R.string.needs_newer_build),
                Settings.Secure.getInt(getContentResolver(), KEY_3F, 1) == 1,
                on -> Settings.Secure.putInt(getContentResolver(), KEY_3F, on ? 1 : 0));

        // Ditulis servis sistem semasa boot: null = build lama, "" = tiada sensor sesuai.
        String lift = Settings.Global.getString(getContentResolver(), KEY_LIFT_SENSOR);
        Ui.section(root, getString(R.string.gesture_sec_wake));
        LinearLayout wg = Ui.group(root);
        Ui.toggle(wg, R.drawable.ic_m_phone, getString(R.string.lift_title),
                getString(lift == null ? R.string.needs_newer_build
                        : lift.isEmpty() ? R.string.lift_none : R.string.lift_sub),
                Settings.Secure.getInt(getContentResolver(), KEY_LIFT, 1) == 1,
                on -> Settings.Secure.putInt(getContentResolver(), KEY_LIFT, on ? 1 : 0));

        Ui.section(root, getString(R.string.gesture_sec_pocket));
        LinearLayout pg = Ui.group(root);
        Ui.toggle(pg, R.drawable.ic_m_phone, getString(R.string.pocket_title), getString(R.string.pocket_toggle_sub),
                Features.on(this, "pocket", false), on -> Features.put(this, "pocket", on));

        // Recents (percubaan): ditulis ke Global, servis sistem menetapkan flag launcher (berkesan selepas but semula).
        Ui.section(root, getString(R.string.recents_sec));
        LinearLayout rg = Ui.group(root);
        Ui.toggle(rg, R.drawable.ic_m_gesture, getString(R.string.recents_icons_title), getString(R.string.recents_icons_sub),
                Settings.Global.getInt(getContentResolver(), KEY_RECENTS, 1) == 1,
                on -> {
                    try { Settings.Global.putInt(getContentResolver(), KEY_RECENTS, on ? 1 : 0); }
                    catch (Exception e) { android.util.Log.w("CusRomRecents", "tetapan", e); }
                });

        Ui.note(root, getString(R.string.gesture_note));
    }
}
