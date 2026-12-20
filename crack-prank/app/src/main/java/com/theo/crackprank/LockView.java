package com.theo.crackprank;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.Random;

/**
 * A phone lock screen in the style of the ones in the crease-crack photos:
 * a big, tall clock with the date above it, sitting *behind* the scenery
 * (mountains overlap the bottom of the digits), flashlight and camera
 * buttons in the bottom corners, and a home bar.
 *
 * The wallpapers are drawn procedurally (original art, no image files).
 */
final class LockView extends View {

    static final int DUNES = 0, NIGHT = 1, TWILIGHT = 2, STYLES = 3;

    private int style = DUNES;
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
        datePaint.setTypeface(Typeface.create(Typeface.create("sans-serif", Typeface.NORMAL), 600, false));
        datePaint.setTextAlign(Paint.Align.CENTER);
    }

    void setStyle(int s) { style = s % STYLES; invalidate(); }
    int getStyle() { return style; }

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); onTick(); }
    @Override protected void onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow(); }

    private void onTick() {
        invalidate();
        long now = System.currentTimeMillis();
        postDelayed(tick, 60_000 - (now % 60_000) + 50);
    }

    // ---- drawing ---------------------------------------------------------------

    @Override
    protected void onDraw(Canvas c) {
        float W = getWidth(), H = getHeight();
        if (W == 0 || H == 0) return;
        Random r = new Random(1234 + style);

        switch (style) {
            case NIGHT:    drawNight(c, W, H, r); break;
            case TWILIGHT: drawTwilight(c, W, H, r); break;
            default:       drawDunes(c, W, H, r); break;
        }

        // gentle vignette
        p.setShader(new RadialGradient(W / 2, H / 2, (float) Math.hypot(W, H) * 0.6f,
                new int[]{0x00000000, 0x00000000, 0x55000000}, new float[]{0, 0.6f, 1}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        p.setShader(null);

        drawStatusBar(c, W);
        drawButtons(c, W, H);
    }

    private float clockBaseline(float H) { return H * 0.40f; }

    /** Date line + big clock. Called between the sky and the foreground scenery. */
    private void drawClock(Canvas c, float W, float H, int color, int alpha) {
        Date now = new Date();
        String time = new SimpleDateFormat("h:mm", Locale.getDefault()).format(now);
        String date = new SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(now);
        float m = Math.min(W, H);
        float size = m * 0.25f;
        float base = clockBaseline(H);

        clockPaint.setColor(color);
        clockPaint.setAlpha(alpha);
        clockPaint.setTextSize(size);
        clockPaint.setLetterSpacing(-0.03f);
        c.save();
        // tall, narrow numerals
        c.scale(0.92f, 1.42f, W / 2, base);
        c.drawText(time, W / 2, base, clockPaint);
        c.restore();

        datePaint.setColor(color);
        datePaint.setAlpha(Math.min(255, alpha + 20));
        datePaint.setTextSize(m * 0.032f);
        float dateY = base - size * 1.42f * 0.74f - m * 0.025f;
        c.drawText(date, W / 2, dateY, datePaint);
        drawPadlock(c, W / 2, dateY - m * 0.06f, color);
    }

    /** Small closed padlock above the date. */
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

    private void fillGradient(Canvas c, float top, float bottom, int c1, int c2) {
        p.setShader(new LinearGradient(0, top, 0, bottom, c1, c2, Shader.TileMode.CLAMP));
        c.drawPath(path, p);
        p.setShader(null);
    }

    /** Jagged ridge (midpoint displacement) closed down to the bottom of the screen. */
    private void ridge(float W, float H, float baseY, float amp, float rough, Random r) {
        int n = 129;
        float[] y = new float[n];
        y[0] = baseY + (r.nextFloat() - 0.5f) * amp;
        y[n - 1] = baseY + (r.nextFloat() - 0.5f) * amp;
        float a = amp;
        for (int step = n - 1; step > 1; step /= 2) {
            for (int i = step / 2; i < n; i += step) {
                y[i] = (y[i - step / 2] + y[Math.min(n - 1, i + step / 2)]) / 2 + (r.nextFloat() - 0.5f) * a;
            }
            a *= rough;
        }
        path.reset();
        path.moveTo(0, H);
        for (int i = 0; i < n; i++) path.lineTo(W * i / (n - 1), y[i]);
        path.lineTo(W, H);
        path.close();
    }

    /** Smooth dune / wave band closed down to the bottom. */
    private void dune(float W, float H, float y0, float y1, float bulge, float peakX) {
        path.reset();
        path.moveTo(0, H);
        path.lineTo(0, y0);
        path.cubicTo(W * peakX * 0.6f, y0 - bulge, W * peakX, y1 - bulge * 0.3f, W * (peakX + 0.25f), y1);
        path.cubicTo(W * (peakX + 0.45f), y1 + bulge * 0.4f, W * 0.9f, y1 - bulge * 0.2f, W, y1 + bulge * 0.1f);
        path.lineTo(W, H);
        path.close();
    }

    private void sky(Canvas c, float W, float H, int[] colors, float[] stops) {
        p.setShader(new LinearGradient(0, 0, 0, H, colors, stops, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        p.setShader(null);
    }

    private void drawDunes(Canvas c, float W, float H, Random r) {
        sky(c, W, H, new int[]{0xFF8F9DB3, 0xFFC9C0B4, 0xFFEBD3AE}, new float[]{0f, 0.35f, 0.55f});
        drawClock(c, W, H, Color.WHITE, 225);
        // hazy far range overlapping the clock, then nearer darker range
        ridge(W, H, H * 0.42f, H * 0.16f, 0.55f, r);
        fillGradient(c, H * 0.3f, H * 0.55f, 0xFF8A8890, 0xFFB7A595);
        ridge(W, H, H * 0.50f, H * 0.08f, 0.5f, r);
        fillGradient(c, H * 0.42f, H * 0.6f, 0xFF6B625E, 0xFF9C8873);
        dune(W, H, H * 0.60f, H * 0.56f, H * 0.05f, 0.30f);
        fillGradient(c, H * 0.52f, H, 0xFFE6D2B2, 0xFFB99C78);
        dune(W, H, H * 0.74f, H * 0.70f, H * 0.06f, 0.55f);
        fillGradient(c, H * 0.66f, H, 0xFFDCC4A0, 0xFFA98C68);
        dune(W, H, H * 0.88f, H * 0.84f, H * 0.04f, 0.15f);
        fillGradient(c, H * 0.8f, H, 0xFFD0B690, 0xFF9C7F5C);
    }

    private void drawNight(Canvas c, float W, float H, Random r) {
        sky(c, W, H, new int[]{0xFF0B0908, 0xFF1E140D, 0xFF3B2414}, new float[]{0f, 0.5f, 0.75f});
        // faint stars
        p.setColor(0x55FFFFFF);
        for (int i = 0; i < 70; i++) c.drawCircle(r.nextFloat() * W, r.nextFloat() * H * 0.45f, dp * (0.4f + r.nextFloat() * 0.6f), p);
        drawClock(c, W, H, 0xFFFF8E2B, 255);
        ridge(W, H, H * 0.40f, H * 0.14f, 0.55f, r);
        fillGradient(c, H * 0.30f, H, 0xFF241A13, 0xFF0E0A08);
        ridge(W, H, H * 0.62f, H * 0.10f, 0.6f, r);
        fillGradient(c, H * 0.5f, H, 0xFF120D0A, 0xFF050404);
    }

    private void drawTwilight(Canvas c, float W, float H, Random r) {
        sky(c, W, H, new int[]{0xFF22265E, 0xFF4B4A9A, 0xFF8B7CC9}, new float[]{0f, 0.45f, 1f});
        drawClock(c, W, H, 0xFFDCD6FF, 235);
        dune(W, H, H * 0.44f, H * 0.37f, H * 0.12f, 0.20f);
        fillGradient(c, H * 0.35f, H, 0xFF6A5FC0, 0xFF3A3580);
        dune(W, H, H * 0.66f, H * 0.60f, H * 0.10f, 0.50f);
        fillGradient(c, H * 0.5f, H, 0xFF5048A6, 0xFF26235E);
        dune(W, H, H * 0.82f, H * 0.78f, H * 0.08f, 0.30f);
        fillGradient(c, H * 0.7f, H, 0xFF3C3690, 0xFF1A1846);
    }

    private void drawStatusBar(Canvas c, float W) {
        float y = 22 * dp, right = W - 22 * dp;
        p.setColor(Color.WHITE);
        // battery
        float bw = 25 * dp, bh = 12 * dp;
        rf.set(right - bw, y - bh / 2, right, y + bh / 2);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.2f * dp);
        p.setAlpha(140);
        c.drawRoundRect(rf, 3.5f * dp, 3.5f * dp, p);
        p.setStyle(Paint.Style.FILL);
        p.setAlpha(140);
        c.drawRect(right + 1.5f * dp, y - 2 * dp, right + 3 * dp, y + 2 * dp, p);
        p.setAlpha(255);
        int level = Calendar.getInstance().get(Calendar.MINUTE) % 30 + 55; // plausible %
        rf.set(right - bw + 2 * dp, y - bh / 2 + 2 * dp, right - bw + 2 * dp + (bw - 4 * dp) * level / 100f, y + bh / 2 - 2 * dp);
        c.drawRoundRect(rf, 2 * dp, 2 * dp, p);
        // "5G"
        float x = right - bw - 8 * dp;
        datePaint.setTextAlign(Paint.Align.RIGHT);
        datePaint.setTextSize(13 * dp);
        datePaint.setColor(Color.WHITE);
        c.drawText("5G", x, y + 4.5f * dp, datePaint);
        datePaint.setTextAlign(Paint.Align.CENTER);
        // signal bars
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
        // flashlight: head + body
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
        p.setColor(0xFF000000);
        p.setAlpha(120);
        c.drawCircle(fx, cy + 2.5f * dp, 1.5f * dp, p);
        p.setColor(Color.WHITE);

        // camera: body + lens
        float cx = W - inset;
        rf.set(cx - 11 * dp, cy - 6.5f * dp, cx + 11 * dp, cy + 8.5f * dp);
        c.drawRoundRect(rf, 3 * dp, 3 * dp, p);
        rf.set(cx - 4.5f * dp, cy - 9.5f * dp, cx + 4.5f * dp, cy - 5 * dp);
        c.drawRoundRect(rf, 1.5f * dp, 1.5f * dp, p);
        p.setColor(0xFF2A2A2E);
        c.drawCircle(cx, cy + 1 * dp, 4.6f * dp, p);
        p.setColor(Color.WHITE);
        c.drawCircle(cx, cy + 1 * dp, 3 * dp, p);

        // home bar
        p.setColor(Color.WHITE);
        p.setAlpha(230);
        float bw = Math.min(140 * dp, W * 0.35f);
        rf.set(W / 2 - bw / 2, H - 10 * dp, W / 2 + bw / 2, H - 5 * dp);
        c.drawRoundRect(rf, 3 * dp, 3 * dp, p);
        p.setAlpha(255);
    }
}
