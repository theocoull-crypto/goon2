package com.theo.crackprank;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.hardware.display.DisplayManager;
import android.os.SystemClock;
import android.view.Display;
import android.view.Surface;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Foldable "crease failure": stuck-pixel lines running from the hinge to the
 * edge of the panel, a line down the crease, an ink-like dark smudge where
 * they meet, and later a spreading dead (black) area.
 *
 * Lines are rendered as per-pixel textures so they look like real panel
 * damage: a hot white centre fading to colour at the edges, slight brightness
 * variation along the line, the odd off-colour subpixel, and a faint bloom.
 *
 * The damage is pinned to the physical panel (drawn in the display's natural
 * orientation, then rotated with the screen). With innerOnly it only shows on
 * the big inner screen, so folding the phone "hides" it.
 */
final class CrackView extends View implements DisplayManager.DisplayListener {

    private static final long FLICKER_MS = 380;
    private static final long DEAD_GROW_MS = 2600;
    private static final int BAR = 0, DEAD = 1;

    /** A line type: centre colour, edge colour, half-thickness in pixels. */
    private static final class Pattern {
        final int core, edge, half;
        Pattern(int core, int edge, int half) { this.core = core; this.edge = edge; this.half = half; }
    }

    private static final Pattern CYAN    = new Pattern(Color.rgb(245, 254, 255), Color.rgb(60, 200, 255), 7);
    private static final Pattern WHITE   = new Pattern(Color.rgb(253, 252, 255), Color.rgb(185, 165, 255), 5);
    private static final Pattern GREEN   = new Pattern(Color.rgb(232, 255, 240), Color.rgb(60, 225, 130), 4);
    private static final Pattern MAGENTA = new Pattern(Color.rgb(255, 232, 252), Color.rgb(225, 80, 210), 4);
    private static final Pattern THIN    = new Pattern(Color.rgb(236, 250, 255), Color.rgb(110, 205, 255), 2);
    private static final Pattern CREASE  = new Pattern(Color.rgb(228, 246, 255), Color.rgb(120, 200, 250), 1);
    private static final Pattern[] RANDOM_PATTERNS = {CYAN, CYAN, WHITE, GREEN, MAGENTA, THIN};

    private static final class Event {
        int type;
        boolean right;
        float ny;
        Pattern pattern;
        float reach = 1f;
        long seed;
        long start;
        Bitmap tex;   // cached line texture
        int texLen;
    }

    /** Only draw on the big inner screen (hide when folded). */
    boolean innerOnly;
    /** Show even on the small screen (used while a full-screen mode is open). */
    boolean forceShow;

    private final List<Event> events = new ArrayList<>();
    private final Random random = new Random();
    private final Paint plain = new Paint();                       // no filtering: crisp pixels
    private final Paint soft = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Path edgePath = new Path();
    private final float dp;
    private final int px;              // texture pixel size (1 on a Pixel Fold)
    private float creaseFrom = -1, creaseTo = -1;
    private long creaseStart, creaseSeed;
    private Bitmap creaseTex;
    private int creaseTexLen;

    CrackView(Context ctx) {
        super(ctx);
        dp = ctx.getResources().getDisplayMetrics().density;
        px = Math.max(1, Math.round(dp / 2.6f));
        plain.setFilterBitmap(false);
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
            e.pattern = CYAN;
            creaseFrom = e.ny;
            creaseTo = 1f;
            creaseStart = e.start;
            creaseSeed = random.nextLong();
            creaseTex = null;
        } else if (n == 1) {
            creaseFrom = 0f;
            creaseTo = 1f;
            creaseTex = null;
            e.right = !events.get(0).right;
            e.ny = 0.25f + random.nextFloat() * 0.2f;
            e.pattern = WHITE;
        } else if (n == 2) {
            e.type = DEAD;
            e.right = !events.get(0).right;
            e.reach = 0.55f + random.nextFloat() * 0.4f;
        } else {
            e.right = random.nextBoolean();
            e.ny = 0.06f + random.nextFloat() * 0.88f;
            e.pattern = RANDOM_PATTERNS[random.nextInt(RANDOM_PATTERNS.length)];
            e.reach = random.nextFloat() < 0.8f ? 1f : 0.35f + random.nextFloat() * 0.5f;
        }
        events.add(e);
        invalidate();
    }

    void clear() {
        events.clear();
        creaseFrom = creaseTo = -1;
        creaseTex = null;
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

    // ---- textures ----------------------------------------------------------------

    private static int lerp(int a, int b, float t) {
        return Color.rgb(
                Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    /**
     * A line texture `len` pixels long (along the line) and (2*half+1)*px thick.
     * If vertical, the bitmap is transposed (thickness = width).
     */
    private Bitmap lineTexture(Pattern p, int len, long seed, boolean vertical, float alphaScale) {
        Random r = new Random(seed);
        // brightness along the line: slow random walk + rare dim pixels
        float[] bright = new float[len];
        int[] tint = new int[len];
        float walk = 0.94f;
        for (int i = 0; i < len; i++) {
            walk += (r.nextFloat() - 0.5f) * 0.035f;
            walk = Math.max(0.80f, Math.min(1f, walk));
            float v = walk;
            if (r.nextInt(600) == 0) v *= 0.78f;
            bright[i] = v;
            if (r.nextInt(110) == 0) tint[i] = 1 + r.nextInt(3); // stray R/G/B subpixel
        }
        int rows = (2 * p.half + 1) * px;
        int[] rowColor = new int[rows];
        int[] rowAlpha = new int[rows];
        for (int row = 0; row < rows; row++) {
            int d = row / px - p.half;
            float t = p.half == 0 ? 0 : Math.abs(d) / (float) p.half;
            rowColor[row] = lerp(p.core, p.edge, (float) Math.pow(t, 1.6)); // wide white-hot centre
            float a = t < 0.6f ? 1f : (float) Math.pow(1 - (t - 0.6f) / 0.4f, 1.1);
            rowAlpha[row] = Math.max(22, Math.round(255 * a * alphaScale));
        }
        int w = vertical ? rows : len, h = vertical ? len : rows;
        int[] pixels = new int[w * h];
        for (int row = 0; row < rows; row++) {
            int c = rowColor[row];
            for (int i = 0; i < len; i++) {
                float v = bright[i];
                int rr = Math.round(Color.red(c) * v), gg = Math.round(Color.green(c) * v), bb = Math.round(Color.blue(c) * v);
                switch (tint[i]) {
                    case 1: rr = Math.min(255, rr + 70); gg = gg * 4 / 5; break;
                    case 2: gg = Math.min(255, gg + 50); bb = bb * 4 / 5; break;
                    case 3: bb = Math.min(255, bb + 60); rr = rr * 4 / 5; break;
                    default: break;
                }
                int argb = Color.argb(rowAlpha[row], rr, gg, bb);
                if (vertical) pixels[i * w + row] = argb; else pixels[row * w + i] = argb;
            }
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888);
    }

    // ---- drawing -----------------------------------------------------------------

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
            if (now - e.start < DEAD_GROW_MS) animating = true;
            if (visible(now, e.start)) drawDead(canvas, e, fx, W, H, now);
        }

        if (creaseTo > creaseFrom && visible(now, creaseStart)) drawCrease(canvas, fx, H);

        for (Event e : events) {
            if (e.type != BAR) continue;
            if (now - e.start < FLICKER_MS) animating = true;
            if (visible(now, e.start)) drawBar(canvas, e, fx, W, H);
        }

        Event first = events.get(0);
        if (first.type == BAR && visible(now, first.start)) drawSmudge(canvas, first, fx, H);

        canvas.restore();
        if (animating) postInvalidateOnAnimation();
    }

    private void drawCrease(Canvas c, int fx, float H) {
        int y0 = Math.round(creaseFrom * H), y1 = Math.round(creaseTo * H);
        int len = Math.max(1, y1 - y0);
        if (creaseTex == null || creaseTexLen != len) {
            creaseTex = lineTexture(CREASE, len, creaseSeed, true, 0.95f);
            creaseTexLen = len;
        }
        c.drawBitmap(creaseTex, fx - CREASE.half * px, y0, plain);
    }

    private void drawBar(Canvas c, Event e, int fx, float W, float H) {
        int half = Math.round(W / 2f);
        int x1, x2;
        if (e.right) {
            x1 = fx + (CREASE.half + 1) * px;
            x2 = e.reach >= 1f ? Math.round(W) : fx + Math.round(half * e.reach);
        } else {
            x1 = e.reach >= 1f ? 0 : fx - Math.round(half * e.reach);
            x2 = fx - CREASE.half * px;
        }
        int len = Math.max(1, x2 - x1);
        if (e.tex == null || e.texLen != len) {
            e.tex = lineTexture(e.pattern, len, e.seed, false, 1f);
            e.texLen = len;
        }
        int thick = e.tex.getHeight();
        int y = Math.round(e.ny * H) - thick / 2;

        // faint bloom around the line
        float bloom = 12 * dp;
        int edge = e.pattern.edge;
        int glow = Color.argb(60, Color.red(edge), Color.green(edge), Color.blue(edge));
        int halo = Color.argb(22, Color.red(edge), Color.green(edge), Color.blue(edge));
        soft.setShader(new LinearGradient(0, y - bloom, 0, y + thick + bloom,
                new int[]{0, halo, glow, glow, halo, 0}, new float[]{0, 0.25f, 0.45f, 0.55f, 0.75f, 1},
                Shader.TileMode.CLAMP));
        c.drawRect(x1, y - bloom, x2, y + thick + bloom, soft);
        soft.setShader(null);

        c.drawBitmap(e.tex, x1, y, plain);
    }

    /** Ink-like dark bleed where the first line meets the crease. */
    private void drawSmudge(Canvas c, Event e, int fx, float H) {
        Random r = new Random(e.seed ^ 0x5DEECE66DL);
        float cy = e.ny * H;
        for (int i = 0; i < 3; i++) {
            float ox = (r.nextFloat() - 0.5f) * 1.2f * dp;
            float oy = (r.nextFloat() - 0.5f) * 5 * dp;
            float rad = (1.8f + r.nextFloat() * 1.6f) * dp;
            float stretch = 1.6f + r.nextFloat() * 0.9f;
            int a = 150 + r.nextInt(60);
            c.save();
            c.translate(fx + ox, cy + oy);
            c.scale(1f, stretch);
            soft.setShader(new RadialGradient(0, 0, rad,
                    new int[]{Color.argb(a, 4, 4, 8), Color.argb(a * 4 / 5, 6, 6, 10), Color.argb(0, 8, 8, 12)},
                    new float[]{0, 0.5f, 1}, Shader.TileMode.CLAMP));
            c.drawCircle(0, 0, rad, soft);
            c.restore();
        }
        soft.setShader(null);
        // a few dead pixels scattered around it
        soft.setColor(Color.argb(220, 0, 0, 0));
        for (int i = 0; i < 8; i++) {
            float x = fx + (r.nextFloat() - 0.5f) * 8 * dp;
            float y = cy + (r.nextFloat() - 0.5f) * 16 * dp;
            c.drawRect(Math.round(x), Math.round(y), Math.round(x) + px, Math.round(y) + px, soft);
        }
    }

    private void drawDead(Canvas c, Event e, int fx, float W, float H, long now) {
        Random r = new Random(e.seed);
        float g = Math.min(1f, (now - e.start) / (float) DEAD_GROW_MS);
        g = 1 - (1 - g) * (1 - g);                       // spreads out, slowing down
        float maxW = (W / 2f) * e.reach * (0.15f + 0.85f * g);
        float dir = e.right ? 1 : -1;
        int steps = 9;
        float wobble = 0.08f + r.nextFloat() * 0.12f;
        float[] xs = new float[steps + 1];
        for (int i = 0; i <= steps; i++) {
            xs[i] = fx + dir * maxW * (1 - wobble + r.nextFloat() * wobble);
        }
        edgePath.reset();
        edgePath.moveTo(xs[0], 0);
        for (int i = 0; i < steps; i++) {
            float y0 = H * i / steps, y1 = H * (i + 1) / steps;
            edgePath.quadTo(xs[i], y0, (xs[i] + xs[i + 1]) / 2, (y0 + y1) / 2);
        }
        edgePath.lineTo(xs[steps], H);

        path.reset();
        path.moveTo(fx, 0);
        path.addPath(edgePath);
        path.lineTo(fx, H);
        path.close();
        soft.setStyle(Paint.Style.FILL);
        soft.setColor(Color.BLACK);
        c.drawPath(path, soft);

        // a faint lit fringe along the boundary, like the pixels at the edge of a dead zone
        soft.setStyle(Paint.Style.STROKE);
        soft.setStrokeWidth(1.4f * dp);
        soft.setColor(Color.argb(70, 120, 230, 170));
        c.drawPath(edgePath, soft);
        soft.setStyle(Paint.Style.FILL);
    }
}
