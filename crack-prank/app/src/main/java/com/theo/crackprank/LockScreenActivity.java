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
 * Full-screen Duo-style lock screen with the crease damage on top.
 *
 * Tap        -> next wallpaper style
 * Double-tap -> repair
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
        lock.setStyle(prefs.getInt("lockStyle", LockView.DUNES));
        crack = new CrackView(this);
        root.addView(lock, new FrameLayout.LayoutParams(-1, -1));
        root.addView(crack, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        GestureDetector g = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                lock.setStyle(lock.getStyle() + 1);
                prefs.edit().putInt("lockStyle", lock.getStyle()).apply();
                return true;
            }
            @Override public boolean onDoubleTap(MotionEvent e) {
                crack.clear();
                CrackService s = CrackService.instance;
                if (s != null) s.repair();
                return true;
            }
        });
        crack.setOnTouchListener((v, ev) -> g.onTouchEvent(ev));
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideBars();
        // let the overlay show on this screen even when folded
        CrackService s = CrackService.instance;
        if (s != null) s.setForceShow(true);
    }

    @Override
    protected void onPause() {
        CrackService s = CrackService.instance;
        if (s != null) s.setForceShow(false);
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

    // Only reached when the overlay service is off (it swallows the keys otherwise).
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
