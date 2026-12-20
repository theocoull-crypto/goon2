package com.theo.crackprank;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/** Launcher screen: setup steps and controls. */
public class SetupActivity extends Activity {

    private TextView status;
    private Button overlayPermBtn, startStopBtn;
    private Switch armed;
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(CrackService.PREFS, MODE_PRIVATE);
        int pad = dp(20);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(pad, dp(48), pad, dp(40));

        TextView title = text("Crack", 30);
        title.setTextColor(Color.WHITE);
        col.addView(title);

        col.addView(text("The app opens straight to the Duo-style lock screen: press volume there to break it. "
                + "Long-press it to come back to these settings.", 14));

        status = text("", 16);
        status.setPadding(0, dp(8), 0, dp(12));
        col.addView(status);

        // --- main mode: display over other apps ---
        col.addView(heading("On your real home screen"));
        col.addView(text("Puts the damage on top of your real home screen and apps. "
                + "Press volume like normal: the volume slider shows and the screen breaks a bit more each time. "
                + "It only shows on the inner screen; fold it and it's gone, open it and it's back.", 14));
        overlayPermBtn = button("", v -> startActivity(new Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))));
        col.addView(overlayPermBtn);
        startStopBtn = button("", v -> {
            if (OverlayService.instance != null) {
                stopService(new Intent(this, OverlayService.class));
            } else if (Settings.canDrawOverlays(this)) {
                startForegroundService(new Intent(this, OverlayService.class));
            }
            v.postDelayed(this::refresh, 300);
        });
        col.addView(startStopBtn);

        armed = new Switch(this);
        armed.setText("Armed (volume presses break the screen)");
        armed.setTextColor(Color.WHITE);
        armed.setPadding(0, dp(12), 0, dp(4));
        armed.setOnCheckedChangeListener((b, on) -> prefs.edit().putBoolean("armed", on).apply());
        col.addView(armed);

        CheckBox snd = new CheckBox(this);
        snd.setText("Faint snap sound when it breaks");
        snd.setTextColor(Color.WHITE);
        snd.setChecked(prefs.getBoolean("sound", false));
        snd.setOnCheckedChangeListener((b, on) -> prefs.edit().putBoolean("sound", on).apply());
        col.addView(snd);

        col.addView(button("Repair now", v -> Overlays.repair()));

        // --- full-screen modes ---
        col.addView(heading("Full-screen modes (no permissions)"));
        col.addView(text("Duo-style lock screen: big clock over your own wallpaper. Tap to hide/show the clock, "
                + "double-tap to repair.", 14));
        col.addView(button("Open Duo-style lock screen", v ->
                startActivity(new Intent(this, LockScreenActivity.class))));
        col.addView(text("Fake home screen: shows your wallpaper only. Long-press to pick a screenshot "
                + "of your home screen so your apps show too.", 14));
        col.addView(button("Open fake home screen", v ->
                startActivity(new Intent(this, MainActivity.class))));

        // --- accessibility mode ---
        col.addView(heading("Optional: accessibility mode"));
        col.addView(text("Hides the volume slider and also works on the lock screen, but some phones block it "
                + "for apps installed from a file. To try: tap Crack under Accessibility once (it will say "
                + "denied), then App info → ⋮ → Allow restricted settings, then turn it on. "
                + "Hold volume down = repair, hold volume up = disarm.", 14));
        col.addView(button("Open app info", v -> startActivity(new Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())))));
        col.addView(button("Open accessibility settings", v ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))));

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.rgb(16, 18, 24));
        scroll.addView(col);
        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        boolean canOverlay = Settings.canDrawOverlays(this);
        boolean overlayOn = OverlayService.instance != null;
        boolean a11yOn = isAccessibilityEnabled();
        overlayPermBtn.setText(canOverlay ? "1. Display over other apps: allowed ✓" : "1. Allow \"Display over other apps\"");
        overlayPermBtn.setEnabled(!canOverlay);
        startStopBtn.setText(overlayOn ? "2. Stop" : "2. Start");
        startStopBtn.setEnabled(canOverlay || overlayOn);
        armed.setChecked(prefs.getBoolean("armed", true));
        if (a11yOn) status.setText("✅ Running (accessibility mode)");
        else if (overlayOn) status.setText("✅ Running: go to your home screen and press volume");
        else status.setText("Not running: do steps 1 and 2 below");
    }

    private boolean isAccessibilityEnabled() {
        if (CrackService.instance != null) return true;
        String enabled = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        String me = new ComponentName(this, CrackService.class).flattenToString();
        return enabled != null && enabled.contains(me);
    }

    private TextView heading(String s) {
        TextView t = text(s, 18);
        t.setTextColor(Color.WHITE);
        t.setPadding(0, dp(24), 0, dp(4));
        return t;
    }

    private TextView text(String s, int sp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(Color.rgb(205, 210, 220));
        t.setPadding(0, dp(6), 0, dp(6));
        return t;
    }

    private Button button(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        b.setGravity(Gravity.CENTER);
        return b;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
