package com.theo.crackprank;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.GestureDetector;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.Toast;

import java.util.Random;

/**
 * Looks like the home screen (shows the real wallpaper, or a screenshot of the
 * home screen you pick). Pressing a volume key "cracks" the screen.
 *
 * Long-press   -> pick a home-screen screenshot for the current screen
 *                 (folded and unfolded are remembered separately).
 * Double-tap   -> repair the screen (clear all cracks).
 * Back         -> exit.
 */
public class MainActivity extends Activity {

    private static final int REQ_PICK = 1;
    private static final String PREFS = "prank";

    private ImageView background;
    private CrackView crackView;
    private CrackSound sound;
    private Vibrator vibrator;
    private SharedPreferences prefs;
    private final Random random = new Random();
    private String pendingPickKey;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setDecorFitsSystemWindows(false);

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        vibrator = getSystemService(Vibrator.class);
        sound = new CrackSound();

        FrameLayout root = new FrameLayout(this);
        background = new ImageView(this);
        background.setScaleType(ImageView.ScaleType.CENTER_CROP);
        crackView = new CrackView(this);
        root.addView(background, new FrameLayout.LayoutParams(-1, -1));
        root.addView(crackView, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        GestureDetector gestures = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onDoubleTap(MotionEvent e) {
                crackView.clear();
                return true;
            }
            @Override public void onLongPress(MotionEvent e) { pickScreenshot(); }
        });
        crackView.setOnTouchListener((v, ev) -> gestures.onTouchEvent(ev));

        if (!prefs.getBoolean("hinted", false)) {
            prefs.edit().putBoolean("hinted", true).apply();
            Toast.makeText(this,
                    "Press volume to crack. Long-press to set a home-screen screenshot. Double-tap to repair.",
                    Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemBars();
        loadBackground();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // Folding / unfolding: swap to the screenshot for this screen.
        loadBackground();
        hideSystemBars();
    }

    private void hideSystemBars() {
        WindowInsetsController c = getWindow().getInsetsController();
        if (c != null) {
            c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    /** Separate screenshots for the outer (folded) and inner (unfolded) displays. */
    private String screenKey() {
        Configuration cfg = getResources().getConfiguration();
        String screen = cfg.smallestScreenWidthDp >= 600 ? "inner" : "outer";
        String orient = cfg.orientation == Configuration.ORIENTATION_LANDSCAPE ? "land" : "port";
        return "bg_" + screen + "_" + orient;
    }

    private void loadBackground() {
        String key = screenKey();
        String uri = prefs.getString(key, null);
        if (uri == null) {
            // Fall back to the same screen in the other orientation.
            String alt = key.endsWith("port") ? key.replace("port", "land") : key.replace("land", "port");
            uri = prefs.getString(alt, null);
        }
        if (uri == null) {
            background.setImageDrawable(null); // wallpaper shows through
            return;
        }
        try {
            ImageDecoder.Source src = ImageDecoder.createSource(getContentResolver(), Uri.parse(uri));
            Bitmap bmp = ImageDecoder.decodeBitmap(src, (decoder, info, s) -> {
                int maxDim = 3000;
                int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                if (Math.max(w, h) > maxDim) {
                    float scale = (float) maxDim / Math.max(w, h);
                    decoder.setTargetSize(Math.round(w * scale), Math.round(h * scale));
                }
            });
            background.setImageBitmap(bmp);
        } catch (Exception e) {
            prefs.edit().remove(key).apply();
            background.setImageDrawable(null);
        }
    }

    private void pickScreenshot() {
        pendingPickKey = screenKey();
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        Toast.makeText(this, "Pick a screenshot of your home screen (this screen)", Toast.LENGTH_SHORT).show();
        startActivityForResult(i, REQ_PICK);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) { }
        String key = pendingPickKey != null ? pendingPickKey : screenKey();
        prefs.edit().putString(key, uri.toString()).apply();
        loadBackground();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event.getRepeatCount() == 0) crack();
            return true; // swallow it so the volume slider never appears
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) return true;
        return super.onKeyUp(keyCode, event);
    }

    private void crack() {
        // Impact somewhere believable: away from the very edges.
        float nx = 0.15f + random.nextFloat() * 0.7f;
        float ny = 0.15f + random.nextFloat() * 0.7f;
        crackView.addCrack(nx, ny, random.nextLong());
        sound.play();
        if (vibrator != null && vibrator.hasVibrator()) {
            vibrator.vibrate(VibrationEffect.createWaveform(
                    new long[]{0, 35, 25, 60, 20, 25},
                    new int[]{0, 255, 0, 200, 0, 120}, -1));
        }
    }

    @Override
    protected void onDestroy() {
        sound.release();
        super.onDestroy();
    }
}
