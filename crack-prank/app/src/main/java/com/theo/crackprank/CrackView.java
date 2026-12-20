package com.theo.crackprank;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.hardware.display.DisplayManager;
import android.os.SystemClock;
import android.view.Display;
import android.view.Surface;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Foldable "crease failure": a faint line along the hinge and hard-edged lines
 * of stuck pixels running from the crease to the edge of the panel, like the
 * real thing looks in person (sharp pixel rows, no soft glow - the glow in
 * photos is camera bloom).
 *
 * The damage is pinned to the physical panel: it is drawn in the display's
 * natural orientation and rotated with the screen, so turning the phone does
 * not move it. With innerOnly set it only shows on a large (unfolded) screen,
 * so folding the phone shut "hides" it on the cover screen, like real damage
 * to the inner panel would.
 */
final class CrackView extends View implements DisplayManager.DisplayListener {

    private static final long FLICKER_MS = 380;
    private static final int BAR = 0, DEAD = 1;

    // Pixel-row patterns, top to bottom: {colour, rows}.
    private static final int[][] CYAN = {
            {Color.argb(120, 50, 120, 215), 1},
            {Color.argb(255, 120, 222, 255), 2},
            {Color.argb(255, 236, 250, 255), 2},
            {Color.argb(255, 135, 232, 255), 2},
            {Color.argb(110, 50, 115, 210), 1}};
    private static final int[][] WHITE = {
            {Color.argb(140, 190, 195, 255), 1},
            {Color.argb(255, 250, 250, 255), 2},
            {Color.argb(220, 205, 212, 255), 1}};
    private static final int[][] GREEN = {
            {Color.argb(130, 40, 170, 90), 1},
            {Color.argb(255, 140, 255, 175), 2},
            {Color.argb(120, 40, 170, 90), 1}};
    private static final int[][] MAGENTA = {
            {Color.argb(130, 170, 40, 160), 1},
            {Color.argb(255, 255, 130, 235), 2},
            {Color.argb(120, 170, 40, 160), 1}};
    private static final int[][] THIN = {
            {Color.argb(230, 200, 235, 255), 1}};
    private static final int[][][] RANDOM_PATTERNS = {CYAN, CYAN, WHITE, GREEN, MAGENTA, THIN};

    private static final class Event {
        int type;
        boolean right;
        float ny;
        int[][] rows;
        float reach = 1f;
        long seed;
        long start;
    }

    /** Only draw on the big inner screen (hide when folded). */
    boolean innerOnly;
    /** Show even on the small screen (used while the lock-screen mode is open). */
    boolean forceShow;

    private final List<Event> events = new ArrayList<>();
    private final Random random = new Random();
    private final Paint rect = new Paint();          // no AA: crisp pixel rows
    private final Paint blob = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float dp;
    private final int unit;
    private float creaseFrom = -1, creaseTo = -1;    // along the fold, 0..1
    private long creaseStart;

    CrackView(Context ctx) {
        super(ctx);
        dp = ctx.getResources().getDisplayMetrics().density;
        unit = Math.max(1, Math.round(dp / 2f));
        rect.setStyle(Paint.Style.FILL);
        blob.setStyle(Paint.Style.FILL);
    }

    boolean hasDamage() { return !events.isEmpty(); }

    /** One trigger. The damage escalates with each one. */
    void addCrack() {
        int n = events.size();
        Event e = new Event();
        e.start = SystemClock.uptimeMillis();
        e.seed = random.nextLong();
        e.type = BAR;
        if (n == 0) {
            e.right = random.nextFloat() < 0.8f;
            e.ny = 0.55f + random.nextFloat() * 0.17f;
            e.rows = CYAN;
            // crease line runs from the junction down to the edge
            creaseFrom = e.ny;
            creaseTo = 1f;
            creaseStart = e.start;
        } else if (n == 1) {
            creaseFrom = 0f;
            creaseTo = 1f;
            e.right = !events.get(0).right;
            e.ny = 0.25f + random.nextFloat() * 0.2f;
            e.rows = WHITE;
        } else if (n == 2) {
            e.type = DEAD;
            e.right = !events.get(0).right;
            e.reach = 0.55f + random.nextFloat() * 0.4f;
        } else {
            e.right = random.nextBoolean();
            e.ny = 0.06f + random.nextFloat() * 0.88f;
            e.rows = RANDOM_PATTERNS[random.nextInt(RANDOM_PATTERNS.length)];
            e.reach = random.nextFloat() < 0.8f ? 1f : 0.35f + random.nextFloat() * 0.5f;
        }
        events.add(e);
        invalidate();
    }

    void clear() {
        events.clear();
        creaseFrom = creaseTo = -1;
        invalidate();
    }

    // Redraw when the display rotates 180 degrees (no size change happens then).
    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getContext().getSystemService(DisplayManager.class).registerDisplayListener(this, null);
    }
    @Override protected void onDetachedFromWindow() {
        getContext().getSystemService(DisplayManager.class).unregisterDisplayListener(this);
        super.onDetachedFromWindow();
    }
    @Override public void onDisplayChanged(int id) { invalidate(); }
    @Override public void onDisplayAdded(int id) { }
    @Override public void onDisplayRemoved(int id) { }

    private static boolean visible(long now, long start) {
        long age = now - start;
        if (age >= FLICKER_MS) return true;
        return (age / 55) % 3 != 1; // a couple of quick drop-outs as it "fails"
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (events.isEmpty()) return;
        int vw = getWidth(), vh = getHeight();
        if (vw == 0 || vh == 0) return;
        if (innerOnly && !forceShow && Math.min(vw, vh) / dp < 600) return;

        // 1) undo the screen rotation, so we draw on the physical panel
        Display d = getDisplay();
        int rot = d == null ? Surface.ROTATION_0 : d.getRotation();
        boolean swapped = rot == Surface.ROTATION_90 || rot == Surface.ROTATION_270;
        float natW = swapped ? vh : vw, natH = swapped ? vw : vh;
        canvas.save();
        switch (rot) {
            case Surface.ROTATION_90:  canvas.translate(0, natW);    canvas.rotate(-90); break;
            case Surface.ROTATION_180: canvas.translate(natW, natH); canvas.rotate(180); break;
            case Surface.ROTATION_270: canvas.translate(natH, 0);    canvas.rotate(90);  break;
            default: break;
        }
        // 2) fold space: the hinge crosses the long side of the panel
        float W = natW, H = natH;
        if (natW < natH) {
            canvas.translate(natW, 0);
            canvas.rotate(90);
            W = natH; H = natW;
        }
        int fx = Math.round(W / 2f);
        long now = SystemClock.uptimeMillis();
        boolean animating = false;

        for (Event e : events) {
            if (e.type != DEAD) continue;
            if (now - e.start < FLICKER_MS) animating = true;
            if (visible(now, e.start)) drawDead(canvas, e, fx, W, H);
        }

        if (creaseTo > creaseFrom && visible(now, creaseStart)) {
            rect.setColor(Color.argb(205, 205, 225, 245));
            canvas.drawRect(fx, Math.round(creaseFrom * H), fx + unit, Math.round(creaseTo * H), rect);
        }

        for (Event e : events) {
            if (e.type != BAR) continue;
            if (now - e.start < FLICKER_MS) animating = true;
            if (visible(now, e.start)) drawBar(canvas, e, fx, W, H);
        }

        Event first = events.get(0);
        if (first.type == BAR && visible(now, first.start)) drawJunction(canvas, first, fx, H);

        canvas.restore();
        if (animating) postInvalidateOnAnimation();
    }

    private void drawBar(Canvas c, Event e, int fx, float W, float H) {
        int total = 0;
        for (int[] row : e.rows) total += row[1] * unit;
        int y = Math.round(e.ny * H - total / 2f);
        int half = Math.round(W / 2f);
        int x1, x2;
        if (e.right) {
            x1 = fx + unit;
            x2 = e.reach >= 1f ? Math.round(W) : fx + Math.round(half * e.reach);
        } else {
            x1 = e.reach >= 1f ? 0 : fx - Math.round(half * e.reach);
            x2 = fx;
        }
        for (int[] row : e.rows) {
            int h = row[1] * unit;
            rect.setColor(row[0]);
            c.drawRect(x1, y, x2, y + h, rect);
            y += h;
        }
    }

    private void drawJunction(Canvas c, Event e, int fx, float H) {
        Random r = new Random(e.seed);
        float cy = e.ny * H;
        float hw = (2f + r.nextFloat() * 1.5f) * dp;
        float hh = (5f + r.nextFloat() * 7f) * dp;
        path.reset();
        int pts = 10;
        for (int i = 0; i < pts; i++) {
            double a = i * Math.PI * 2 / pts;
            float k = 0.7f + r.nextFloat() * 0.3f;
            float px = fx + (float) Math.cos(a) * hw * k;
            float py = cy + (float) Math.sin(a) * hh * k;
            if (i == 0) path.moveTo(px, py); else path.lineTo(px, py);
        }
        path.close();
        blob.setColor(Color.argb(235, 6, 6, 10));
        c.drawPath(path, blob);
    }

    private void drawDead(Canvas c, Event e, int fx, float W, float H) {
        Random r = new Random(e.seed);
        float maxW = (W / 2f) * e.reach;
        float dir = e.right ? 1 : -1;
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
        blob.setColor(Color.BLACK);
        c.drawPath(path, blob);
    }
}
