package com.theo.crackprank;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * Lock-screen furniture drawn over YOUR wallpaper (the window shows the real
 * phone wallpaper behind it): a big, tall clock with the date and a padlock
 * above it, status icons, flashlight and camera buttons and a home bar.
 *
 * Style CLOCK shows all of that; style PLAIN shows nothing but the wallpaper.
 */
final class LockView extends View {

    static final int CLOCK = 0, PLAIN = 1, STYLES = 2;

    private int style = CLOCK;
    private final float dp;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint clockPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint datePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rf = new RectF();
    private final Runnable tick = this::onTick;

    LockView(Context ctx) {
        super(ctx);
        dp = ctx.getResources().getDisplayMetrics().density;
        Typeface base = Typeface.create("sans-serif-condensed", Typeface.NORMAL);
        clockPaint.setTypeface(Typeface.create(base, 600, false));
        clockPaint.setTextAlign(Paint.Align.CENTER);
        clockPaint.setShadowLayer(6 * dp, 0, 0, 0x33000000);
        datePaint.setTypeface(Typeface.create(Typeface.create("sans-serif", Typeface.NORMAL), 600, false));
        datePaint.setTextAlign(Paint.Align.CENTER);
        datePaint.setShadowLayer(4 * dp, 0, 0, 0x33000000);
    }

    void setStyle(int s) { style = ((s % STYLES) + STYLES) % STYLES; invalidate(); }
    int getStyle() { return style; }

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); onTick(); }
    @Override protected void onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow(); }

    private void onTick() {
        invalidate();
        long now = System.currentTimeMillis();
        postDelayed(tick, 60_000 - (now % 60_000) + 50);
    }

    @Override
    protected void onDraw(Canvas c) {
        float W = getWidth(), H = getHeight();
        if (W == 0 || H == 0 || style == PLAIN) return;
        drawClock(c, W, H, Color.WHITE, 235);
        drawStatusBar(c, W);
        drawButtons(c, W, H);
    }

    private void drawClock(Canvas c, float W, float H, int color, int alpha) {
        Date now = new Date();
        String time = new SimpleDateFormat("h:mm", Locale.getDefault()).format(now);
        String date = new SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(now);
        float m = Math.min(W, H);
        float size = m * 0.25f;
        float base = H * 0.40f;

        clockPaint.setColor(color);
        clockPaint.setAlpha(alpha);
        clockPaint.setTextSize(size);
        clockPaint.setLetterSpacing(-0.03f);
        c.save();
        c.scale(0.92f, 1.42f, W / 2, base);      // tall, narrow numerals
        c.drawText(time, W / 2, base, clockPaint);
        c.restore();

        datePaint.setColor(color);
        datePaint.setAlpha(Math.min(255, alpha + 20));
        datePaint.setTextSize(m * 0.032f);
        float dateY = base - size * 1.42f * 0.74f - m * 0.025f;
        c.drawText(date, W / 2, dateY, datePaint);
        drawPadlock(c, W / 2, dateY - m * 0.06f, color);
    }

    private void drawPadlock(Canvas c, float cx, float cy, int color) {
        p.setColor(color);
        p.setAlpha(235);
        p.setStyle(Paint.Style.FILL);
        rf.set(cx - 7 * dp, cy - 2 * dp, cx + 7 * dp, cy + 9 * dp);
        c.drawRoundRect(rf, 2.5f * dp, 2.5f * dp, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2.2f * dp);
        rf.set(cx - 4.6f * dp, cy - 9.5f * dp, cx + 4.6f * dp, cy + 0.5f * dp);
        c.drawArc(rf, 180, 180, false, p);
        c.drawLine(cx - 4.6f * dp, cy - 4.5f * dp, cx - 4.6f * dp, cy - 1 * dp, p);
        c.drawLine(cx + 4.6f * dp, cy - 4.5f * dp, cx + 4.6f * dp, cy - 1 * dp, p);
        p.setStyle(Paint.Style.FILL);
        p.setAlpha(255);
    }

    private void drawStatusBar(Canvas c, float W) {
        float y = 22 * dp, right = W - 22 * dp;
        p.setColor(Color.WHITE);
        float bw = 25 * dp, bh = 12 * dp;
        rf.set(right - bw, y - bh / 2, right, y + bh / 2);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.2f * dp);
        p.setAlpha(140);
        c.drawRoundRect(rf, 3.5f * dp, 3.5f * dp, p);
        p.setStyle(Paint.Style.FILL);
        c.drawRect(right + 1.5f * dp, y - 2 * dp, right + 3 * dp, y + 2 * dp, p);
        p.setAlpha(255);
        int level = Calendar.getInstance().get(Calendar.MINUTE) % 30 + 55;
        rf.set(right - bw + 2 * dp, y - bh / 2 + 2 * dp, right - bw + 2 * dp + (bw - 4 * dp) * level / 100f, y + bh / 2 - 2 * dp);
        c.drawRoundRect(rf, 2 * dp, 2 * dp, p);
        float x = right - bw - 8 * dp;
        datePaint.setTextAlign(Paint.Align.RIGHT);
        datePaint.setTextSize(13 * dp);
        datePaint.setColor(Color.WHITE);
        c.drawText("5G", x, y + 4.5f * dp, datePaint);
        datePaint.setTextAlign(Paint.Align.CENTER);
        x -= datePaint.measureText("5G") + 8 * dp;
        for (int i = 3; i >= 0; i--) {
            float h = (4 + i * 2.6f) * dp;
            c.drawRoundRect(x - 3.2f * dp, y + 5 * dp - h, x, y + 5 * dp, 1 * dp, 1 * dp, p);
            x -= 4.8f * dp;
        }
    }

    private void drawButtons(Canvas c, float W, float H) {
        float rad = 25 * dp, inset = 48 * dp, cy = H - 52 * dp;
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x40000000);
        c.drawCircle(inset, cy, rad, p);
        c.drawCircle(W - inset, cy, rad, p);
        p.setColor(0x26FFFFFF);
        c.drawCircle(inset, cy, rad, p);
        c.drawCircle(W - inset, cy, rad, p);

        p.setColor(Color.WHITE);
        float fx = inset;
        path.reset();
        path.moveTo(fx - 6 * dp, cy - 10 * dp);
        path.lineTo(fx + 6 * dp, cy - 10 * dp);
        path.lineTo(fx + 6 * dp, cy - 6 * dp);
        path.lineTo(fx + 3.5f * dp, cy - 2 * dp);
        path.lineTo(fx + 3.5f * dp, cy + 11 * dp);
        path.lineTo(fx - 3.5f * dp, cy + 11 * dp);
        path.lineTo(fx - 3.5f * dp, cy - 2 * dp);
        path.lineTo(fx - 6 * dp, cy - 6 * dp);
        path.close();
        c.drawPath(path, p);

        float cx = W - inset;
        rf.set(cx - 11 * dp, cy - 6.5f * dp, cx + 11 * dp, cy + 8.5f * dp);
        c.drawRoundRect(rf, 3 * dp, 3 * dp, p);
        rf.set(cx - 4.5f * dp, cy - 9.5f * dp, cx + 4.5f * dp, cy - 5 * dp);
        c.drawRoundRect(rf, 1.5f * dp, 1.5f * dp, p);
        p.setColor(0xFF2A2A2E);
        c.drawCircle(cx, cy + 1 * dp, 4.6f * dp, p);
        p.setColor(Color.WHITE);
        c.drawCircle(cx, cy + 1 * dp, 3 * dp, p);

        p.setAlpha(230);
        float bw = Math.min(140 * dp, W * 0.35f);
        rf.set(W / 2 - bw / 2, H - 10 * dp, W / 2 + bw / 2, H - 5 * dp);
        c.drawRoundRect(rf, 3 * dp, 3 * dp, p);
        p.setAlpha(255);
    }
}
