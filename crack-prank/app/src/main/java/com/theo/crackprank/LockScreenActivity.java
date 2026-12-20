package com.theo.crackprank;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.GestureDetector;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;

/**
 * Full-screen Duo-style lock screen over your own wallpaper, with the crease damage on top.
 *
 * This is what the app opens to.
 * Tap        -> show / hide the clock (your wallpaper stays)
 * Double-tap -> repair
 * Long-press -> settings
 * Volume     -> break it more (handled by the overlay service if it's on,
 *               otherwise by this screen)
 */
public class LockScreenActivity extends Activity {

    private LockView lock;
    private CrackView crack;
    private CrackSound sound;
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setDecorFitsSystemWindows(false);
        prefs = getSharedPreferences(CrackService.PREFS, MODE_PRIVATE);
        sound = new CrackSound();

        FrameLayout root = new FrameLayout(this);
        lock = new LockView(this);
        lock.setStyle(prefs.getInt("lockStyle2", LockView.CLOCK));
        crack = new CrackView(this);
        root.addView(lock, new FrameLayout.LayoutParams(-1, -1));
        root.addView(crack, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        GestureDetector g = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                lock.setStyle(lock.getStyle() + 1);
                prefs.edit().putInt("lockStyle2", lock.getStyle()).apply();
                return true;
            }
            @Override public void onLongPress(MotionEvent e) {
                startActivity(new android.content.Intent(LockScreenActivity.this, SetupActivity.class));
            }
            @Override public boolean onDoubleTap(MotionEvent e) {
                crack.clear();
                Overlays.repair();
                return true;
            }
        });
        crack.setOnTouchListener((v, ev) -> g.onTouchEvent(ev));

        if (!prefs.getBoolean("lockHinted", false)) {
            prefs.edit().putBoolean("lockHinted", true).apply();
            android.widget.Toast.makeText(this,
                    "Press volume to break it. Tap = hide/show clock, double-tap = repair, long-press = settings.",
                    android.widget.Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideBars();
        // accessibility mode swallows the volume keys, so let its overlay show here even when folded
        CrackService a = CrackService.instance;
        if (a != null) a.setForceShow(true);
    }

    @Override
    protected void onPause() {
        CrackService a = CrackService.instance;
        if (a != null) a.setForceShow(false);
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideBars();
    }

    private void hideBars() {
        WindowInsetsController c = getWindow().getInsetsController();
        if (c != null) {
            c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    // Drawn by this screen at full brightness (only accessibility mode intercepts the keys first).
    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event.getRepeatCount() == 0) {
                crack.addCrack();
                if (prefs.getBoolean("sound", false)) sound.play();
            }
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) return true;
        return super.onKeyUp(keyCode, event);
    }

    @Override
    protected void onDestroy() {
        sound.release();
        super.onDestroy();
    }
}
