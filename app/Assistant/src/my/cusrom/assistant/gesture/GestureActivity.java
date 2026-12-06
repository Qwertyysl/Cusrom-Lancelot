package my.cusrom.assistant.gesture;

import android.app.Activity;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.TextView;
import my.cusrom.assistant.R;
import my.cusrom.assistant.helper.Features;
import my.cusrom.assistant.ui.Ui;

/** Settings › Sistem › Gerak isyarat (Assistant): screenshot 3 jari & mod poket. */
public class GestureActivity extends Activity {
    /** Dibaca oleh CusRomGestureService dalam system_server (services.jar). */
    public static final String KEY_3F = "cusrom_three_finger_screenshot";
    /** Ditulis oleh servis sistem semasa boot — tanda ROM menyokong gerak isyarat ini. */
    public static final String KEY_READY = "cusrom_gesture_service";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = Ui.page(this, "Gerak isyarat", null);
        boolean ready = Settings.Secure.getInt(getContentResolver(), KEY_READY, 0) == 1;

        Ui.section(root, "Screenshot");
        LinearLayout g = Ui.group(root);
        Ui.toggle(g, R.drawable.ic_m_gesture, "Leret 3 jari ke bawah",
                ready ? "Ambil screenshot dengan meleret tiga jari ke bawah"
                      : "Perlukan build CusRom yang lebih baharu",
                Settings.Secure.getInt(getContentResolver(), KEY_3F, 1) == 1,
                on -> Settings.Secure.putInt(getContentResolver(), KEY_3F, on ? 1 : 0));

        Ui.section(root, "Poket");
        LinearLayout pg = Ui.group(root);
        Ui.toggle(pg, R.drawable.ic_m_phone, "Mod poket", "Halang sentuhan bila sensor jarak tertutup",
                Features.on(this, "pocket", false), on -> Features.put(this, "pocket", on));

        TextView n = Ui.note(root, "Screenshot 3 jari dikesan terus oleh sistem (seperti MIUI), jadi "
                + "berfungsi dalam semua app. Ia dijeda sendiri semasa Game Space aktif supaya kawalan "
                + "3 jari dalam game tidak terganggu.\n\nMod poket: jika skrin hidup sendiri dalam poket/beg "
                + "dan sensor jarak tertutup, skrin hitam menghalang sentuhan sehingga phone dikeluarkan. "
                + "Tidak aktif semasa panggilan.");
    }
}
