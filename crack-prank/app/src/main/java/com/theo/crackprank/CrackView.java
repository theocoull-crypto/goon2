package com.theo.crackprank;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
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
 * Foldable "crease failure", rendered to look like the photos rather than drawn shapes:
 *
 *  - lines are emitted light: every pixel's brightness is computed from a
 *    white-hot core, a glow and a long soft halo, with brightness, width and
 *    glow drifting along the line (noise), a blue-ish top edge and a
 *    cyan-green bottom edge, and the brightest part burning out to white;
 *  - where the first line meets the crease there's an irregular dark mark
 *    with soft edges;
 *  - the dead area has a ragged, feathered edge.
 *
 * The damage is pinned to the physical panel (drawn in the display's natural
 * orientation, then rotated with the screen). With innerOnly it only shows on
 * the big inner screen, so folding the phone "hides" it.
 */
final class CrackView extends View implements DisplayManager.DisplayListener {

    private static final long FLICKER_MS = 380;
    private static final long DEAD_GROW_MS = 2600;
    private static final int BAR = 0, DEAD = 1;

    /** Line look: edge colour, core half-width and halo size (in px at 420 dpi), brightness. */
    private static final class Pattern {
        final int edge;
        final float core, bloom, gain;
        Pattern(int edge, float core, float bloom, float gain) {
            this.edge = edge; this.core = core; this.bloom = bloom; this.gain = gain;
        }
    }

    private static final Pattern CYAN     = new Pattern(Color.rgb(60, 200, 255), 3.4f, 9f, 1.05f);
    private static final Pattern LAVENDER = new Pattern(Color.rgb(175, 150, 255), 2.4f, 7f, 1f);
    private static final Pattern GREEN    = new Pattern(Color.rgb(70, 230, 140), 2.2f, 6f, 1f);
    private static final Pattern MAGENTA  = new Pattern(Color.rgb(230, 90, 215), 2.2f, 6f, 1f);
    private static final Pattern THIN     = new Pattern(Color.rgb(120, 205, 255), 1.2f, 5f, 0.95f);
    private static final Pattern CREASE   = new Pattern(Color.rgb(150, 205, 250), 0.9f, 4f, 0.72f);
    private static final Pattern[] RANDOM_PATTERNS = {CYAN, CYAN, LAVENDER, GREEN, MAGENTA, THIN};

    private static final class Event {
        int type;
        boolean right;
        float ny;
        Pattern pattern;
        float reach = 1f;
        long seed;
        long start;
        Bitmap tex;   // cached rendered line
        int texLen;
        int texRadius;
    }

    /** Only draw on the big inner screen (hide when folded). */
    boolean innerOnly;
    /** Show even on the small screen (used while a full-screen mode is open). */
    boolean forceShow;

    private final List<Event> events = new ArrayList<>();
    private final Random random = new Random();
    private final Paint plain = new Paint();
    private final Paint soft = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Path edgePath = new Path();
    private final float dp;
    private final float s;             // size scale relative to a 420 dpi screen
    private float creaseFrom = -1, creaseTo = -1;
    private long creaseStart, creaseSeed;
    private Bitmap creaseTex;
    private int creaseTexLen, creaseRadius;

    CrackView(Context ctx) {
        super(ctx);
        dp = ctx.getResources().getDisplayMetrics().density;
        s = Math.max(0.6f, dp / 2.625f);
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
            e.pattern = LAVENDER;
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

    // ---- noise -------------------------------------------------------------------

    private static float hash(long seed, int i) {
        long h = seed + i * 0x9E3779B97F4A7C15L;
        h ^= h >>> 33; h *= 0xff51afd7ed558ccdL;
        h ^= h >>> 33; h *= 0xc4ceb9fe1a85ec53L;
        h ^= h >>> 33;
        return (h & 0xFFFFFF) / (float) 0xFFFFFF;
    }

    private static float vnoise(long seed, float x) {
        int i = (int) Math.floor(x);
        float f = x - i, u = f * f * (3 - 2 * f);
        return hash(seed, i) * (1 - u) + hash(seed, i + 1) * u;
    }

    /** Smooth fractal noise in 0..1. */
    private static float fbm(long seed, float x) {
        float v = 0, a = 0.5f, fr = 1;
        for (int o = 0; o < 4; o++) {
            v += a * vnoise(seed + o * 131L, x * fr);
            fr *= 2;
            a *= 0.5f;
        }
        return v / 0.9375f;
    }

    private static float smooth(float e0, float e1, float x) {
        float t = Math.max(0, Math.min(1, (x - e0) / (e1 - e0)));
        return t * t * (3 - 2 * t);
    }

    private static int mix(int a, int b, float t) {
        return Color.rgb(
                Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    // ---- light-emitting line -------------------------------------------------------

    private int radiusFor(Pattern p) {
        return (int) Math.ceil((p.core + 9f * p.bloom) * s);
    }

    /**
     * Renders a glowing line `len` px long. The bitmap is (2R+1) px thick with the
     * line's centre on row R (column R if vertical).
     */
    private Bitmap renderLine(Pattern p, int len, long seed, boolean vertical) {
        int R = radiusFor(p);
        int th = 2 * R + 1;
        float w0 = p.core * s, h1 = w0 + 6f * s, h2 = p.bloom * 1.6f * s;
        int above = mix(p.edge, Color.rgb(105, 145, 255), 0.35f);  // blue-ish one side
        int below = mix(p.edge, Color.rgb(80, 240, 225), 0.35f);   // cyan-green other side
        int w = vertical ? th : len, h = vertical ? len : th;
        int[] pixels = new int[w * h];
        float[] profileI = new float[th];
        for (int x = 0; x < len; x++) {
            float m = (0.80f + 0.20f * fbm(seed, x / (45f * s))) * p.gain;      // brightness drift
            float b = 0.75f + 0.55f * fbm(seed + 7, x / (140f * s));            // glow width drift
            float coreW = w0 * (0.88f + 0.24f * fbm(seed + 3, x / (80f * s)));  // thickness drift
            for (int k = 0; k < th; k++) {
                float ad = Math.abs(k - R);
                float core = 1 - smooth(coreW - 0.8f * s, coreW + 1.0f * s, ad);
                float g1 = h1 * b, g2 = h2 * b;
                float I = (core + 0.55f * (float) Math.exp(-(ad / g1) * (ad / g1))
                        + 0.28f * (float) Math.exp(-ad / g2)) * m;
                profileI[k] = I;
            }
            for (int k = 0; k < th; k++) {
                float I = profileI[k];
                float a = Math.min(1f, I);
                if (a < 0.008f) continue;
                int base = k < R ? above : below;
                float white = smooth(0.85f, 1.3f, I);                          // only the core burns out to white
                int c = mix(base, Color.WHITE, white);
                int argb = Color.argb(Math.round(a * 255), Color.red(c), Color.green(c), Color.blue(c));
                if (vertical) pixels[x * w + k] = argb; else pixels[k * w + x] = argb;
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
        if (first.type == BAR && visible(now, first.start)) drawDamageMark(canvas, first, fx, H);

        canvas.restore();
        if (animating) postInvalidateOnAnimation();
    }

    private void drawCrease(Canvas c, int fx, float H) {
        int y0 = Math.round(creaseFrom * H), y1 = Math.round(creaseTo * H);
        int len = Math.max(1, y1 - y0);
        if (creaseTex == null || creaseTexLen != len) {
            creaseTex = renderLine(CREASE, len, creaseSeed, true);
            creaseTexLen = len;
            creaseRadius = radiusFor(CREASE);
        }
        c.drawBitmap(creaseTex, fx - creaseRadius, y0, plain);
    }

    private void drawBar(Canvas c, Event e, int fx, float W, float H) {
        int half = Math.round(W / 2f);
        int gap = Math.round(1.5f * s);
        int x1, x2;
        if (e.right) {
            x1 = fx + gap;
            x2 = e.reach >= 1f ? Math.round(W) : fx + Math.round(half * e.reach);
        } else {
            x1 = e.reach >= 1f ? 0 : fx - Math.round(half * e.reach);
            x2 = fx - gap;
        }
        int len = Math.max(1, x2 - x1);
        if (e.tex == null || e.texLen != len) {
            e.tex = renderLine(e.pattern, len, e.seed, false);
            e.texLen = len;
            e.texRadius = radiusFor(e.pattern);
        }
        c.drawBitmap(e.tex, x1, Math.round(e.ny * H) - e.texRadius, plain);
    }

    /**
     * The damage where the first line meets the crease: an irregular dark mark,
     * longer upward like a flame, soft at the edges.
     */
    private void drawDamageMark(Canvas c, Event e, int fx, float H) {
        long seed = e.seed ^ 0x5DEECE66DL;
        Random r = new Random(seed);
        float cx = fx, cy = e.ny * H - 2 * dp;

        // faint dark halo
        soft.setMaskFilter(null);
        soft.setShader(new RadialGradient(cx, cy, 16 * dp,
                new int[]{Color.argb(70, 0, 0, 0), Color.argb(0, 0, 0, 0)}, null, Shader.TileMode.CLAMP));
        c.save();
        c.scale(0.7f, 1.4f, cx, cy);
        c.drawCircle(cx, cy, 16 * dp, soft);
        c.restore();
        soft.setShader(null);

        // irregular blob
        float rx = (3.0f + r.nextFloat() * 1.5f) * dp, ry = (7f + r.nextFloat() * 4f) * dp;
        path.reset();
        int n = 56;
        for (int i = 0; i < n; i++) {
            double t = i * Math.PI * 2 / n;
            float k = 0.55f + 0.8f * fbm(seed, (float) (i * 6.0 / n)) + 0.15f * hash(seed + 99, i);
            float sy = (float) Math.sin(t);
            float yr = sy < 0 ? ry * 1.45f : ry;                // taller upward, like a flame
            float x = cx + (float) Math.cos(t) * rx * k;
            float y = cy + sy * yr * k;
            if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
        }
        path.close();
        soft.setStyle(Paint.Style.FILL);
        soft.setMaskFilter(new BlurMaskFilter(1.6f * dp, BlurMaskFilter.Blur.NORMAL));
        soft.setColor(Color.argb(240, 4, 4, 7));
        c.drawPath(path, soft);
        soft.setMaskFilter(null);

        soft.setStyle(Paint.Style.FILL);
    }

    private void drawDead(Canvas c, Event e, int fx, float W, float H, long now) {
        float g = Math.min(1f, (now - e.start) / (float) DEAD_GROW_MS);
        g = 1 - (1 - g) * (1 - g);                       // spreads out, slowing down
        float maxW = (W / 2f) * e.reach * (0.15f + 0.85f * g);
        float dir = e.right ? 1 : -1;
        int steps = 90;
        edgePath.reset();
        for (int i = 0; i <= steps; i++) {
            float t = i / (float) steps, y = H * t;
            float wob = 0.80f + 0.14f * fbm(e.seed, t * 5f) + 0.06f * fbm(e.seed + 5, t * 40f);
            float x = fx + dir * maxW * wob;
            if (i == 0) edgePath.moveTo(x, y); else edgePath.lineTo(x, y);
        }
        path.reset();
        path.moveTo(fx, 0);
        path.addPath(edgePath);
        path.lineTo(fx, H);
        path.close();
        soft.setStyle(Paint.Style.FILL);
        soft.setMaskFilter(new BlurMaskFilter(4 * dp, BlurMaskFilter.Blur.NORMAL));   // ragged, soft edge
        soft.setColor(Color.BLACK);
        c.drawPath(path, soft);
        soft.setMaskFilter(null);
        // solid core so the middle is fully black
        c.save();
        c.clipRect(dir > 0 ? fx : fx - maxW * 0.78f, 0, dir > 0 ? fx + maxW * 0.78f : fx, H);
        c.drawPath(path, soft);
        c.restore();

        // faint lit pixels along the boundary
        soft.setStyle(Paint.Style.STROKE);
        soft.setStrokeWidth(2f * dp);
        soft.setMaskFilter(new BlurMaskFilter(2f * dp, BlurMaskFilter.Blur.NORMAL));
        soft.setColor(Color.argb(55, 120, 230, 190));
        c.drawPath(edgePath, soft);
        soft.setMaskFilter(null);
        soft.setStyle(Paint.Style.FILL);
    }
}
