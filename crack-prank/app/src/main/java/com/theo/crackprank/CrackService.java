package com.theo.crackprank;

import android.accessibilityservice.AccessibilityService;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Toast;

/**
 * Draws the damage on a see-through overlay above everything (home screen,
 * apps, status bar, lock screen). Touches pass straight through it, so the
 * phone keeps working normally with the "broken" lines on top.
 *
 * Volume keys (while armed):
 *   short press either key   -> the screen breaks a bit more
 *   hold volume down ~1.2 s  -> repair (clear everything)
 *   hold volume up   ~1.2 s  -> disarm (volume keys work normally again)
 */
public class CrackService extends AccessibilityService {

    static final String PREFS = "prank";
    static volatile CrackService instance;

    private static final long HOLD_MS = 1200;

    private WindowManager wm;
    private CrackView view;
    private CrackSound sound;
    private SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean longFired;

    private final Runnable repairRun = () -> {
        longFired = true;
        repair();
    };
    private final Runnable disarmRun = () -> {
        longFired = true;
        prefs.edit().putBoolean("armed", false).apply();
        Toast.makeText(this, "Crack disarmed", Toast.LENGTH_SHORT).show();
    };

    @Override
    protected void onServiceConnected() {
        instance = this;
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        sound = new CrackSound();
        wm = getSystemService(WindowManager.class);
        view = new CrackView(this);
        view.innerOnly = true;

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.setFitInsetsTypes(0);
        lp.setTitle("CrackOverlay");
        wm.addView(view, lp);
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) return false;
        if (prefs == null || !prefs.getBoolean("armed", true)) return false;

        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() == 0) {
                longFired = false;
                handler.postDelayed(code == KeyEvent.KEYCODE_VOLUME_DOWN ? repairRun : disarmRun, HOLD_MS);
            }
            return true; // swallow: no volume slider, no volume change
        }
        if (event.getAction() == KeyEvent.ACTION_UP) {
            handler.removeCallbacks(repairRun);
            handler.removeCallbacks(disarmRun);
            if (!longFired) crack();
            return true;
        }
        return true;
    }

    void crack() {
        if (view == null) return;
        view.addCrack();
        if (prefs.getBoolean("sound", false)) sound.play();
    }

    void setForceShow(boolean on) {
        if (view != null) {
            view.forceShow = on;
            view.invalidate();
        }
    }

    void repair() {
        if (view != null) view.clear();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
    @Override public void onInterrupt() { }

    @Override
    public void onDestroy() {
        instance = null;
        handler.removeCallbacksAndMessages(null);
        if (view != null) {
            try { wm.removeView(view); } catch (Exception ignored) { }
            view = null;
        }
        if (sound != null) sound.release();
        super.onDestroy();
    }
}
