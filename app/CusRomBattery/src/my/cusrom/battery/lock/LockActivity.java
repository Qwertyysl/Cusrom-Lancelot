package my.cusrom.battery.lock;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.view.Gravity;
import android.widget.Button;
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
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Color.BLACK);
        ImageView icon = new ImageView(this);
        TextView name = new TextView(this);
        name.setTextColor(Color.WHITE);
        name.setTextSize(20);
        name.setGravity(Gravity.CENTER);
        try {
            icon.setImageDrawable(pm.getApplicationIcon(pkg));
            name.setText(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)) + " dikunci");
        } catch (Exception e) { name.setText("App dikunci"); }
        int s = Math.round(72 * getResources().getDisplayMetrics().density);
        root.addView(icon, new LinearLayout.LayoutParams(s, s));
        root.addView(name);
        Button again = new Button(this);
        again.setText("Buka kunci");
        again.setAllCaps(false);
        again.setOnClickListener(v -> auth());
        root.addView(again);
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
