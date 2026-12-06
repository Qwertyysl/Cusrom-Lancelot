package my.cusrom.assistant.lock;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import my.cusrom.assistant.R;
import my.cusrom.assistant.ui.Ui;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Skrin kunci app: menutup app dengan latar penuh dan meminta pengesahan sistem. */
public class LockActivity extends Activity {
    private String pkg;
    private CancellationSignal cancel;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        pkg = getIntent().getStringExtra("pkg");
        PackageManager pm = getPackageManager();
        Ui.Pal p = Ui.pal(this);
        getWindow().setDecorFitsSystemWindows(false);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(p.bg);
        int pad = Ui.dp(this, 32);
        root.setPadding(pad, pad, pad, pad);
        ImageView lockIc = Ui.icon(this, R.drawable.ic_m_lock, p.primary, 28);
        LinearLayout.LayoutParams llp = (LinearLayout.LayoutParams) lockIc.getLayoutParams();
        llp.bottomMargin = Ui.dp(this, 24);
        root.addView(lockIc, llp);
        ImageView icon = new ImageView(this);
        TextView name = Ui.text(this, "App dikunci", 24, p.onSurface, false);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, Ui.dp(this, 16), 0, Ui.dp(this, 4));
        TextView sub = Ui.text(this, "Sahkan dengan cap jari atau PIN untuk membuka", 14, p.onSurfaceVar, false);
        sub.setGravity(Gravity.CENTER);
        try {
            icon.setImageDrawable(pm.getApplicationIcon(pkg));
            name.setText(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (Exception ignored) { }
        int s = Ui.dp(this, 88);
        root.addView(icon, new LinearLayout.LayoutParams(s, s));
        root.addView(name);
        root.addView(sub);
        TextView again = Ui.button(root, "Buka kunci", Ui.BTN_FILLED, this::auth);
        ((LinearLayout.LayoutParams) again.getLayoutParams()).topMargin = Ui.dp(this, 32);
        again.getLayoutParams().width = -2;
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        auth();
    }

    private void auth() {
        if (cancel != null) return;
        cancel = new CancellationSignal();
        BiometricPrompt p = new BiometricPrompt.Builder(this)
                .setTitle("Buka kunci app")
                .setSubtitle(getTitleFor(pkg))
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK
                        | BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                .build();
        p.authenticate(cancel, getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
            @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) {
                AppLock.markUnlocked(pkg);
                cancel = null;
                finish();
                overridePendingTransition(0, 0);
            }
            @Override public void onAuthenticationError(int code, CharSequence msg) { cancel = null; }
        });
    }

    private String getTitleFor(String p) {
        try {
            PackageManager pm = getPackageManager();
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(p, 0)));
        } catch (Exception e) { return p; }
    }

    @Override
    public void onBackPressed() {
        // Batal = kembali ke skrin utama, bukan ke app terkunci
        startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        finish();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (cancel != null && isFinishing()) { cancel.cancel(); cancel = null; }
    }
}
