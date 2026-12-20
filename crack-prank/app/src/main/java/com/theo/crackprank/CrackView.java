package com.theo.crackprank;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.SystemClock;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Foldable "crease failure" effect: a thin line appears down the fold, and
 * glowing lines of dead pixels shoot out from the crease to the screen edge.
 * Later presses add more lines, then a black dead-pixel patch spreading from
 * the crease.
 *
 * Everything is drawn in "fold space": x runs across the fold (the long side),
 * y runs along it. In portrait the canvas is rotated so the fold stays across
 * the long side, which is where the hinge is on a book-style foldable.
 */
final class CrackView extends View {

    private static final long GROW_MS = 110;
    private static final long FLICKER_MS = 420;

    private static final int[] BAR_COLORS = {
            Color.rgb(90, 230, 255),   // cyan, the classic one
            Color.rgb(235, 245, 255),  // white
            Color.rgb(120, 255, 170),  // green
            Color.rgb(255, 110, 230),  // magenta
    };

    private static final int BAR = 0, DEAD = 1;

    private static final class Event {
        int type;
        boolean right;      // which side of the crease
        float ny;           // position along the fold, 0..1
        float thickness;    // dp
        int color;
        boolean doubled;    // faint second line beside the main one
        float reach;        // 0..1 of the half-width (1 = to the edge)
        long seed;
        long start;
    }

    private final List<Event> events = new ArrayList<>();
    private final Random random = new Random();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float dp;

    CrackView(Context ctx) {
        super(ctx);
        dp = ctx.getResources().getDisplayMetrics().density;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.BUTT);
        fill.setStyle(Paint.Style.FILL);
    }

    /** One volume press. The damage escalates with each press. */
    void addCrack() {
        int n = events.size();
        Event e = new Event();
        e.start = SystemClock.uptimeMillis();
        e.seed = random.nextLong();
        e.type = BAR;
        e.reach = 1f;
        if (n == 0) {
            e.right = true;
            e.ny = 0.55f + random.nextFloat() * 0.15f;
            e.color = BAR_COLORS[0];
            e.thickness = 3.2f;
            e.doubled = false;
        } else if (n == 1) {
            e.right = false;
            e.ny = 0.25f + random.nextFloat() * 0.2f;
            e.color = BAR_COLORS[random.nextBoolean() ? 0 : 1];
            e.thickness = 2.6f;
            e.doubled = true;
        } else if (n == 2) {
            e.type = DEAD;
            e.right = !events.get(0).right;
            e.reach = 0.55f + random.nextFloat() * 0.4f;
        } else {
            e.right = random.nextBoolean();
            e.ny = 0.08f + random.nextFloat() * 0.84f;
            e.color = BAR_COLORS[random.nextInt(BAR_COLORS.length)];
            e.thickness = 1.6f + random.nextFloat() * 2.4f;
            e.doubled = random.nextFloat() < 0.35f;
            e.reach = random.nextFloat() < 0.75f ? 1f : 0.4f + random.nextFloat() * 0.5f;
        }
        events.add(e);
        invalidate();
    }

    void clear() {
        events.clear();
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (events.isEmpty()) return;
        int vw = getWidth(), vh = getHeight();
        canvas.save();
        float W, H;
        if (vw >= vh) {
            W = vw; H = vh;
        } else {
            // portrait: rotate so the fold crosses the long side
            canvas.translate(vw, 0);
            canvas.rotate(90);
            W = vh; H = vw;
        }
        float fx = W / 2f;
        long now = SystemClock.uptimeMillis();

        // Dead-pixel patches go underneath the lines.
        for (Event e : events) {
            if (e.type == DEAD) drawDead(canvas, e, fx, W, H, now);
        }

        drawCrease(canvas, fx, H, now);

        for (Event e : events) {
            if (e.type == BAR) drawBar(canvas, e, fx, W, H, now);
        }

        // A small dark damage spot where the first line meets the crease.
        Event first = events.get(0);
        if (first.type == BAR) {
            float y = first.ny * H;
            Random r = new Random(first.seed);
            fill.setColor(Color.argb(200, 5, 5, 10));
            canvas.drawOval(fx - 2.5f * dp, y - (4 + r.nextFloat() * 5) * dp,
                    fx + 2.5f * dp, y + (4 + r.nextFloat() * 5) * dp, fill);
        }

        canvas.restore();

        // Keep the lines subtly shimmering, like a real failing panel.
        postInvalidateDelayed(45);
    }

    private float flicker(long now, long start, long seed) {
        long age = now - start;
        Random r = new Random(seed ^ (now / 35));
        if (age < FLICKER_MS) return r.nextFloat() < 0.35f ? 0.15f : 0.6f + r.nextFloat() * 0.4f;
        return 0.88f + r.nextFloat() * 0.12f;
    }

    private void drawCrease(Canvas c, float fx, float H, long now) {
        long start = events.get(0).start;
        float a = flicker(now, start, 99);
        // faint dark shadow, then a thin light line, exactly on the hinge
        paint.setStrokeWidth(2.2f * dp);
        paint.setColor(Color.argb((int) (90 * a), 0, 0, 0));
        c.drawLine(fx + 1.2f * dp, 0, fx + 1.2f * dp, H, paint);
        paint.setStrokeWidth(1.1f * dp);
        paint.setColor(Color.argb((int) (190 * a), 225, 228, 235));
        c.drawLine(fx, 0, fx, H, paint);
    }

    private void drawBar(Canvas c, Event e, float fx, float W, float H, long now) {
        long age = now - e.start;
        float grow = Math.min(1f, age / (float) GROW_MS);
        float a = flicker(now, e.start, e.seed);
        float y = e.ny * H;
        float len = (W / 2f) * e.reach * grow;
        float x2 = e.right ? fx + len : fx - len;
        int r = Color.red(e.color), g = Color.green(e.color), b = Color.blue(e.color);
        float t = e.thickness * dp;

        // glow layers, widest and faintest first
        float[] widths = {t * 5.5f, t * 3.2f, t * 1.8f};
        int[] alphas = {22, 45, 110};
        for (int i = 0; i < widths.length; i++) {
            paint.setStrokeWidth(widths[i]);
            paint.setColor(Color.argb((int) (alphas[i] * a), r, g, b));
            c.drawLine(fx, y, x2, y, paint);
        }
        // hot, nearly white core
        paint.setStrokeWidth(t * 0.75f);
        paint.setColor(Color.argb((int) (255 * a),
                (r + 255 * 2) / 3, (g + 255 * 2) / 3, (b + 255 * 2) / 3));
        c.drawLine(fx, y, x2, y, paint);

        if (e.doubled) {
            float off = t * 2.4f;
            paint.setStrokeWidth(Math.max(1f, t * 0.35f));
            paint.setColor(Color.argb((int) (150 * a), r, g, b));
            c.drawLine(fx, y + off, x2, y + off, paint);
        }
    }

    private void drawDead(Canvas c, Event e, float fx, float W, float H, long now) {
        long age = now - e.start;
        float grow = Math.min(1f, age / 900f); // spreads out slowly
        grow = 1 - (1 - grow) * (1 - grow);
        float a = age < FLICKER_MS ? flicker(now, e.start, e.seed) : 1f;
        Random r = new Random(e.seed);
        float maxW = (W / 2f) * e.reach * grow;
        float dir = e.right ? 1 : -1;

        // soft, wavy outer edge running the full length of the fold
        path.reset();
        path.moveTo(fx, 0);
        int steps = 9;
        float wobble = 0.08f + r.nextFloat() * 0.12f;
        float[] xs = new float[steps + 1];
        for (int i = 0; i <= steps; i++) {
            xs[i] = fx + dir * maxW * (1 - wobble + r.nextFloat() * wobble);
        }
        path.lineTo(xs[0], 0);
        for (int i = 0; i < steps; i++) {
            float y0 = H * i / steps, y1 = H * (i + 1) / steps;
            path.quadTo(xs[i], y0, (xs[i] + xs[i + 1]) / 2, (y0 + y1) / 2);
        }
        path.lineTo(xs[steps], H);
        path.lineTo(fx, H);
        path.close();
        fill.setColor(Color.argb((int) (250 * a), 2, 2, 4));
        c.drawPath(path, fill);
    }
}
