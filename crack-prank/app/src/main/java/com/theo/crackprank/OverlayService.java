package com.theo.crackprank;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.IBinder;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.WindowManager;

/**
 * "Display over other apps" version (no accessibility needed).
 *
 * Puts the damage on a see-through layer above the home screen and every app.
 * Touches pass straight through. Pressing volume works normally (the volume
 * slider shows and the volume changes) and the screen breaks a bit more each time.
 */
public class OverlayService extends Service {

    static volatile OverlayService instance;

    private static final String CHANNEL = "overlay";
    private static final long DEBOUNCE_MS = 600;

    private WindowManager wm;
    private WindowManager.LayoutParams lp;
    private CrackView view;
    private CrackSound sound;
    private SharedPreferences prefs;
    private long lastTrigger;

    private final BroadcastReceiver volumeReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (CrackService.instance != null) return;      // accessibility mode handles keys itself
            if (!prefs.getBoolean("armed", true)) return;
            long now = SystemClock.uptimeMillis();
            if (now - lastTrigger < DEBOUNCE_MS) return;     // one press fires several broadcasts
            lastTrigger = now;
            crack();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        prefs = getSharedPreferences(CrackService.PREFS, MODE_PRIVATE);
        sound = new CrackSound();

        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Running", NotificationManager.IMPORTANCE_MIN);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("Crack")
                .setOngoing(true)
                .build();
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);

        wm = getSystemService(WindowManager.class);
        view = new CrackView(this);
        view.innerOnly = true;
        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.setFitInsetsTypes(0);
        // Android only lets touches pass through another app's overlay if it is at most 80% opaque.
        lp.alpha = 0.8f;
        lp.setTitle("CrackOverlay");
        sizeToScreen();
        wm.addView(view, lp);

        registerReceiver(volumeReceiver, new IntentFilter("android.media.VOLUME_CHANGED_ACTION"),
                Context.RECEIVER_EXPORTED);
    }

    /** Cover the whole display, under the status bar and navigation bar too. */
    private void sizeToScreen() {
        Rect b = wm.getMaximumWindowMetrics().getBounds();
        lp.width = b.width();
        lp.height = b.height();
        lp.x = 0;
        lp.y = 0;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (view != null) {
            sizeToScreen();
            wm.updateViewLayout(view, lp);
            view.invalidate();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    void crack() {
        if (view == null) return;
        view.addCrack();
        if (prefs.getBoolean("sound", false)) sound.play();
    }

    void repair() {
        if (view != null) view.clear();
    }

    void setForceShow(boolean on) {
        if (view != null) {
            view.forceShow = on;
            view.invalidate();
        }
    }

    @Override
    public void onDestroy() {
        instance = null;
        try { unregisterReceiver(volumeReceiver); } catch (Exception ignored) { }
        if (view != null) {
            try { wm.removeView(view); } catch (Exception ignored) { }
            view = null;
        }
        if (sound != null) sound.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
