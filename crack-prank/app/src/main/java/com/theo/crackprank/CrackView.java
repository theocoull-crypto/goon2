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

/** Draws procedurally generated shattered-glass cracks. */
final class CrackView extends View {

    private static final long GROW_MS = 220;

    private static final class Crack {
        final float nx, ny;
        final long seed;
        final long start;
        Path main, rings, fine, glints, dust;
        float cx, cy, reach;

        Crack(float nx, float ny, long seed, long start) {
            this.nx = nx; this.ny = ny; this.seed = seed; this.start = start;
        }
    }

    private final List<Crack> cracks = new ArrayList<>();
    private final Paint shadow = stroke(Color.argb(120, 0, 0, 0));
    private final Paint mainPaint = stroke(Color.argb(235, 255, 255, 255));
    private final Paint ringPaint = stroke(Color.argb(200, 240, 245, 255));
    private final Paint finePaint = stroke(Color.argb(170, 255, 255, 255));
    private final Paint glintPaint = stroke(Color.argb(255, 255, 255, 255));
    private final Paint dustPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final float dp;

    CrackView(Context ctx) {
        super(ctx);
        dp = ctx.getResources().getDisplayMetrics().density;
        dustPaint.setColor(Color.argb(150, 235, 240, 250));
        dustPaint.setStyle(Paint.Style.FILL);
    }

    private static Paint stroke(int color) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        return p;
    }

    void addCrack(float nx, float ny, long seed) {
        Crack c = new Crack(nx, ny, seed, SystemClock.uptimeMillis());
        if (getWidth() > 0) build(c, getWidth(), getHeight());
        cracks.add(c);
        invalidate();
    }

    void clear() {
        cracks.clear();
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        for (Crack c : cracks) build(c, w, h);
    }

    // ---- generation ----------------------------------------------------------

    private void build(Crack c, int w, int h) {
        Random r = new Random(c.seed);
        float cx = c.nx * w, cy = c.ny * h;
        float far = (float) Math.hypot(Math.max(cx, w - cx), Math.max(cy, h - cy));
        float maxR = far * (0.75f + r.nextFloat() * 0.45f);
        c.cx = cx; c.cy = cy; c.reach = far * 1.05f;
        c.main = new Path(); c.rings = new Path(); c.fine = new Path();
        c.glints = new Path(); c.dust = new Path();

        int spokes = 10 + r.nextInt(7);
        float base = r.nextFloat() * (float) (Math.PI * 2);
        List<float[]> radials = new ArrayList<>();
        for (int i = 0; i < spokes; i++) {
            float a = base + (float) (i * Math.PI * 2 / spokes) + (r.nextFloat() - 0.5f) * 0.35f;
            float len = maxR * (0.35f + r.nextFloat() * 0.75f);
            float[] pts = jagged(r, cx, cy, a, len, 0.16f);
            radials.add(pts);
            addPoly(c.main, pts);
            branches(r, c, pts, 0);
            if (r.nextFloat() < 0.5f) glint(r, c.glints, pts);
        }

        // Concentric "spider web" rings linking neighbouring spokes.
        float[] ringR = {0.04f, 0.09f, 0.16f, 0.25f, 0.37f, 0.52f};
        for (int k = 0; k < ringR.length; k++) {
            float rr = maxR * ringR[k] * (0.85f + r.nextFloat() * 0.3f);
            float chance = k < 3 ? 0.9f : 0.55f - k * 0.05f;
            for (int i = 0; i < spokes; i++) {
                if (r.nextFloat() > chance) continue;
                float[] p1 = pointAt(radials.get(i), cx, cy, rr * (0.9f + r.nextFloat() * 0.2f));
                float[] p2 = pointAt(radials.get((i + 1) % spokes), cx, cy, rr * (0.9f + r.nextFloat() * 0.2f));
                if (p1 == null || p2 == null) continue;
                // slightly bowed, jittery link
                float mx = (p1[0] + p2[0]) / 2, my = (p1[1] + p2[1]) / 2;
                float dx = mx - cx, dy = my - cy;
                float d = (float) Math.hypot(dx, dy);
                float bow = (r.nextFloat() * 0.12f) * d;
                mx += dx / d * bow + (r.nextFloat() - 0.5f) * 6 * dp;
                my += dy / d * bow + (r.nextFloat() - 0.5f) * 6 * dp;
                c.rings.moveTo(p1[0], p1[1]);
                c.rings.lineTo(mx, my);
                c.rings.lineTo(p2[0], p2[1]);
            }
        }

        // Pulverised glass right at the impact point.
        float core = (14 + r.nextFloat() * 14) * dp;
        for (int i = 0; i < 70; i++) {
            float a = r.nextFloat() * (float) (Math.PI * 2);
            float d0 = r.nextFloat() * core;
            float l = (3 + r.nextFloat() * 10) * dp;
            float a2 = a + (r.nextFloat() - 0.5f) * 1.6f;
            float x = cx + (float) Math.cos(a) * d0, y = cy + (float) Math.sin(a) * d0;
            c.fine.moveTo(x, y);
            c.fine.lineTo(x + (float) Math.cos(a2) * l, y + (float) Math.sin(a2) * l);
        }
        for (int i = 0; i < 6; i++) {
            float a = r.nextFloat() * (float) (Math.PI * 2);
            float d0 = r.nextFloat() * core * 0.6f;
            float x = cx + (float) Math.cos(a) * d0, y = cy + (float) Math.sin(a) * d0;
            float s = (2 + r.nextFloat() * 5) * dp;
            c.dust.moveTo(x, y - s);
            c.dust.lineTo(x + s * 0.8f, y + s * 0.3f);
            c.dust.lineTo(x - s * 0.4f, y + s * 0.7f);
            c.dust.close();
        }
    }

    /** A jagged polyline from (x,y) heading at angle a for roughly len pixels. */
    private float[] jagged(Random r, float x, float y, float a, float len, float wobble) {
        List<Float> pts = new ArrayList<>();
        pts.add(x); pts.add(y);
        float travelled = 0;
        while (travelled < len) {
            float step = (10 + r.nextFloat() * 28) * dp;
            a += (r.nextFloat() - 0.5f) * wobble * 2;
            x += (float) Math.cos(a) * step;
            y += (float) Math.sin(a) * step;
            travelled += step;
            pts.add(x); pts.add(y);
        }
        float[] out = new float[pts.size()];
        for (int i = 0; i < out.length; i++) out[i] = pts.get(i);
        return out;
    }

    private void branches(Random r, Crack c, float[] pts, int depth) {
        if (depth > 1) return;
        for (int i = 2; i < pts.length - 2; i += 2) {
            if (r.nextFloat() > (depth == 0 ? 0.13f : 0.07f)) continue;
            float px = pts[i], py = pts[i + 1];
            float a = (float) Math.atan2(pts[i + 3] - py, pts[i + 2] - px);
            a += (r.nextBoolean() ? 1 : -1) * (0.3f + r.nextFloat() * 0.6f);
            float len = (40 + r.nextFloat() * 160) * dp / (depth + 1);
            float[] b = jagged(r, px, py, a, len, 0.22f);
            addPoly(depth == 0 ? c.main : c.fine, b);
            branches(r, c, b, depth + 1);
        }
    }

    private void glint(Random r, Path p, float[] pts) {
        int segs = pts.length / 2 - 1;
        if (segs < 3) return;
        int s = 1 + r.nextInt(segs - 2);
        p.moveTo(pts[s * 2], pts[s * 2 + 1]);
        p.lineTo(pts[s * 2 + 2], pts[s * 2 + 3]);
    }

    private static void addPoly(Path p, float[] pts) {
        p.moveTo(pts[0], pts[1]);
        for (int i = 2; i < pts.length; i += 2) p.lineTo(pts[i], pts[i + 1]);
    }

    /** First vertex of a radial at least `rad` from the centre. */
    private static float[] pointAt(float[] pts, float cx, float cy, float rad) {
        for (int i = 0; i < pts.length; i += 2) {
            if (Math.hypot(pts[i] - cx, pts[i + 1] - cy) >= rad) return new float[]{pts[i], pts[i + 1]};
        }
        return null;
    }

    // ---- drawing -------------------------------------------------------------

    @Override
    protected void onDraw(Canvas canvas) {
        long now = SystemClock.uptimeMillis();
        boolean animating = false;
        for (Crack c : cracks) {
            if (c.main == null) build(c, getWidth(), getHeight());
            float t = Math.min(1f, (now - c.start) / (float) GROW_MS);
            if (t < 1f) animating = true;
            float eased = 1 - (1 - t) * (1 - t) * (1 - t);

            canvas.save();
            if (t < 1f) {
                clip.reset();
                clip.addCircle(c.cx, c.cy, c.reach * eased + 1, Path.Direction.CW);
                canvas.clipPath(clip);
            }
            // dark offset first, so lines read on light AND dark wallpapers
            canvas.save();
            canvas.translate(dp * 0.8f, dp * 0.8f);
            shadow.setStrokeWidth(2.6f * dp);
            canvas.drawPath(c.main, shadow);
            shadow.setStrokeWidth(2.0f * dp);
            canvas.drawPath(c.rings, shadow);
            shadow.setStrokeWidth(1.4f * dp);
            canvas.drawPath(c.fine, shadow);
            canvas.restore();

            mainPaint.setStrokeWidth(1.25f * dp);
            ringPaint.setStrokeWidth(0.95f * dp);
            finePaint.setStrokeWidth(0.7f * dp);
            glintPaint.setStrokeWidth(2.2f * dp);
            canvas.drawPath(c.main, mainPaint);
            canvas.drawPath(c.rings, ringPaint);
            canvas.drawPath(c.fine, finePaint);
            canvas.drawPath(c.glints, glintPaint);
            canvas.drawPath(c.dust, dustPaint);
            canvas.restore();
        }
        if (animating) postInvalidateOnAnimation();
    }
}
