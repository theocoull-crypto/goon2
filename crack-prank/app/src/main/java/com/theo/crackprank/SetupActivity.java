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
    private Switch armed;
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(CrackService.PREFS, MODE_PRIVATE);
        int pad = dp(20);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(pad, dp(48), pad, pad);

        TextView title = text("Crack", 30);
        title.setTextColor(Color.WHITE);
        col.addView(title);

        status = text("", 16);
        status.setPadding(0, dp(8), 0, dp(16));
        col.addView(status);

        col.addView(text("Setup (once)", 18));
        col.addView(text("1. Sideloaded apps can't use accessibility until you allow it: tap below, "
                + "then the ⋮ menu (top right) → \"Allow restricted settings\". "
                + "If you don't see that option, skip this step.", 14));
        col.addView(button("Open app info", v -> startActivity(new Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())))));
        col.addView(text("2. Turn on \"Crack\" under Accessibility → Downloaded apps.", 14));
        col.addView(button("Open accessibility settings", v ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))));

        col.addView(spacer());
        col.addView(text("Controls", 18));
        col.addView(text("• Tap volume up or down: the inner screen breaks a bit more each time "
                + "(crease line + stuck-pixel line → second line → dead black area → more lines).\n"
                + "• Hold volume down ~1 s: repair.\n"
                + "• Hold volume up ~1 s: disarm, so volume works normally again.\n"
                + "• The damage stays on top of everything and you can keep using the phone. "
                + "It only shows on the inner screen, so it disappears when folded and comes back when opened.", 14));

        armed = new Switch(this);
        armed.setText("Armed (volume keys break the screen)");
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

        col.addView(button("Repair now", v -> {
            CrackService s = CrackService.instance;
            if (s != null) s.repair();
        }));

        col.addView(spacer());
        col.addView(text("Lock-screen mode: a full-screen Duo-style lock screen (big clock, scenery "
                + "wallpaper) to break. Tap to change wallpaper, double-tap to repair.", 14));
        col.addView(button("Open Duo-style lock screen", v ->
                startActivity(new Intent(this, LockScreenActivity.class))));

        col.addView(spacer());
        col.addView(text("No setup? Fake home-screen mode works inside this app only "
                + "(shows your wallpaper or a screenshot; long-press to pick one).", 14));
        col.addView(button("Open fake home-screen mode", v ->
                startActivity(new Intent(this, MainActivity.class))));

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.rgb(16, 18, 24));
        scroll.addView(col);
        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean on = isServiceEnabled();
        status.setText(on ? "✅ Service is ON" : "⚠️ Service is OFF: do the setup below");
        armed.setChecked(prefs.getBoolean("armed", true));
    }

    private boolean isServiceEnabled() {
        if (CrackService.instance != null) return true;
        String enabled = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        String me = new ComponentName(this, CrackService.class).flattenToString();
        return enabled != null && enabled.contains(me);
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

    private View spacer() {
        View v = new View(this);
        v.setMinimumHeight(dp(20));
        return v;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
