package com.theo.crackprank;

import android.content.Context;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Gainmap;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.SystemClock;
import android.view.Display;
import android.view.Surface;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Foldable "crease failure", modelled on close-ups of the real thing:
 *
 *  - the line is a thick band of flat-coloured stripes with sharp edges
 *    (e.g. cyan / white / cyan, or lavender / white / light-cyan / blue),
 *    about 2% of the screen thick, from the crease to the edge;
 *  - where it meets the crease there's a big black teardrop-shaped mark,
 *    several times taller than the band is thick;
 *  - a thin bright cyan line runs down the crease below the mark (sometimes
 *    doubled) and a thin dark line runs up the crease above it;
 *  - later a black dead area spreads from the crease.
 *
 * The damage is pinned to the physical panel (drawn in the display's natural
 * orientation, then rotated with the screen). With innerOnly it only shows on
 * the big inner screen, so folding the phone "hides" it.
 */
final class CrackView extends View implements DisplayManager.DisplayListener {

    private static final long FLICKER_MS = 380;
    private static final long DEAD_GROW_MS = 2600;
    private static final int BAR = 0, DEAD = 1;

    /** Upper limit for the HDR boost; the display uses as much of it as it can. */
    private static final float HDR_BOOST = 8f;

    /** A band: stripes top to bottom, each {colour (ARGB), height in dp x 10}. */
    private static final int[][] GUARDIAN = {
            {0xFF5CF4FF, 32}, {0x7846969F, 7}, {0xFFFFFFFF, 55}, {0x7846969F, 7}, {0xFF55F2FF, 36}};
    private static final int[][] REDDIT = {
            {0xFFDCA8FF, 24}, {0xFFEDE0FF, 12}, {0xFFFFFFFF, 30}, {0xFFA8EEFF, 26}, {0xFF78B4FF, 16}};
    private static final int[][] WHITE_PURPLE = {
            {0xFFFFFFFF, 28}, {0x00000000, 10}, {0xFFBC80FF, 14}};
    private static final int[][] FLAT_CYAN = {
            {0xFF7CF3FF, 110}};
    private static final int[][] BLUE_WHITE = {
            {0xFF96AAFF, 25}, {0xFFFFFFFF, 50}, {0xFF96AAFF, 25}};
    private static final int[][][] RANDOM_BANDS = {GUARDIAN, REDDIT, WHITE_PURPLE, FLAT_CYAN, BLUE_WHITE};

    private static final class Event {
        int type;
        boolean right;
        float ny;
        int[][] band;
        float reach = 1f;
        long seed;
        long start;
        Bitmap tex;
        int texLen;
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
    private float junctionY = -1;      // 0..1 along the fold, where the first band starts
    private long creaseStart, creaseSeed;
    private final RectF rect = new RectF();
    private final Bitmap creaseLine, creaseLine2, creaseGlow;

    CrackView(Context ctx) {
        super(ctx);
        dp = ctx.getResources().getDisplayMetrics().density;
        plain.setFilterBitmap(false);
        creaseLine = solid(0xFF6CF4FF);
        creaseLine2 = solid(0x9AB4F6FF);
        creaseGlow = solid(0x2268F0FF);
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
            e.ny = 0.52f + random.nextFloat() * 0.16f;
            e.band = GUARDIAN;
            junctionY = e.ny;
            creaseStart = e.start;
            creaseSeed = random.nextLong();
        } else if (n == 1) {
            e.right = !events.get(0).right;
            e.ny = 0.25f + random.nextFloat() * 0.18f;
            e.band = REDDIT;
        } else if (n == 2) {
            e.type = DEAD;
            e.right = !events.get(0).right;
            e.reach = 0.55f + random.nextFloat() * 0.4f;
        } else {
            e.right = random.nextBoolean();
            e.ny = 0.06f + random.nextFloat() * 0.88f;
            e.band = RANDOM_BANDS[random.nextInt(RANDOM_BANDS.length)];
            e.reach = random.nextFloat() < 0.8f ? 1f : 0.35f + random.nextFloat() * 0.5f;
        }
        events.add(e);
        updateHdrMode();
        invalidate();
    }

    void clear() {
        events.clear();
        junctionY = -1;
        updateHdrMode();
        invalidate();
    }

    // ---- brightness --------------------------------------------------------------

    /**
     * Marks a bitmap as brighter than normal white (Android 14+). On an HDR
     * screen only these pixels are driven harder; everything else on screen
     * keeps its brightness. Elsewhere the bitmap just draws normally.
     */
    private static Bitmap hdr(Bitmap b) {
        if (Build.VERSION.SDK_INT >= 34) {
            Bitmap full = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
            full.eraseColor(Color.WHITE);
            Gainmap g = new Gainmap(full);
            g.setRatioMin(1f, 1f, 1f);
            g.setRatioMax(HDR_BOOST, HDR_BOOST, HDR_BOOST);
            g.setEpsilonSdr(0f, 0f, 0f);
            g.setEpsilonHdr(0f, 0f, 0f);
            g.setMinDisplayRatioForHdrTransition(1f);
            g.setDisplayRatioForFullHdr(HDR_BOOST);
            b.setGainmap(g);
        }
        return b;
    }

    private static Bitmap solid(int color) {
        Bitmap b = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
        b.eraseColor(color);
        return hdr(b);
    }

    /** Our window asks for HDR headroom only while there's damage to show. */
    private void updateHdrMode() {
        if (Build.VERSION.SDK_INT < 34 || !isAttachedToWindow()) return;
        View root = getRootView();
        ViewGroup.LayoutParams p = root.getLayoutParams();
        if (!(p instanceof WindowManager.LayoutParams)) return;
        WindowManager.LayoutParams lp = (WindowManager.LayoutParams) p;
        int mode = events.isEmpty() ? ActivityInfo.COLOR_MODE_DEFAULT : ActivityInfo.COLOR_MODE_HDR;
        if (lp.getColorMode() == mode) return;
        lp.setColorMode(mode);
        getContext().getSystemService(WindowManager.class).updateViewLayout(root, lp);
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

    // ---- band texture --------------------------------------------------------------

    private int bandThickness(int[][] band) {
        float t = 0;
        for (int[] st : band) t += st[1] / 10f * dp;
        return Math.max(2, Math.round(t));
    }

    /**
     * Stripes with crisp edges (1 px soft transition), very slight brightness
     * drift along the length, and a faint glow just outside the band.
     */
    private Bitmap renderBand(int[][] band, int len, long seed) {
        int thick = bandThickness(band);
        int glow = Math.round(4 * dp);
        int h = thick + 2 * glow;
        // stripe colour per row (exact edges, with half-alpha boundary rows)
        int[] rowColor = new int[thick];
        float y = 0;
        int idx = 0;
        float[] bounds = new float[band.length + 1];
        for (int i = 0; i < band.length; i++) { bounds[i] = y; y += band[i][1] / 10f * dp; }
        bounds[band.length] = y;
        float scale = thick / y;
        for (int r = 0; r < thick; r++) {
            float c = (r + 0.5f) / scale;
            while (idx < band.length - 1 && c >= bounds[idx + 1]) idx++;
            rowColor[r] = band[idx][0];
        }
        int topC = band[0][0], botC = band[band.length - 1][0];
        int[] pixels = new int[len * h];
        for (int x = 0; x < len; x++) {
            float v = 0.97f + 0.03f * fbm(seed, x / (60f * dp));
            for (int r = 0; r < h; r++) {
                int argb;
                if (r < glow || r >= glow + thick) {
                    // faint glow fading away from the band
                    int d = r < glow ? glow - r : r - (glow + thick) + 1;
                    int base = r < glow ? topC : botC;
                    float f = Math.max(0f, 1 - d / (float) (glow + 1));
                    float a = 0.4f * f * f;
                    argb = Color.argb(Math.round(a * 255 * v), Color.red(base), Color.green(base), Color.blue(base));
                } else {
                    int c = rowColor[r - glow];
                    argb = Color.argb(Color.alpha(c),
                            Math.min(255, Math.round(Color.red(c) * v)),
                            Math.min(255, Math.round(Color.green(c) * v)),
                            Math.min(255, Math.round(Color.blue(c) * v)));
                }
                pixels[r * len + x] = argb;
            }
        }
        return hdr(Bitmap.createBitmap(pixels, len, h, Bitmap.Config.ARGB_8888));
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

        if (junctionY >= 0 && visible(now, creaseStart)) drawCrease(canvas, fx, H);

        for (Event e : events) {
            if (e.type != BAR) continue;
            if (now - e.start < FLICKER_MS) animating = true;
            if (visible(now, e.start)) drawBar(canvas, e, fx, W, H);
        }

        Event first = events.get(0);
        if (first.type == BAR && visible(now, first.start)) drawMark(canvas, first, fx, H);

        canvas.restore();
        if (animating) postInvalidateOnAnimation();
    }

    /** Thin bright cyan line below the junction (doubled), thin dark line above it. */
    private void drawCrease(Canvas c, int fx, float H) {
        float jy = junctionY * H;
        // dark dead column above, slightly uneven
        soft.setStyle(Paint.Style.FILL);
        int segs = 40;
        for (int i = 0; i < segs; i++) {
            float y0 = jy * i / segs, y1 = jy * (i + 1) / segs;
            int a = Math.round(70 + 60 * fbm(creaseSeed, i / 6f));
            soft.setColor(Color.argb(a, 0, 0, 0));
            c.drawRect(fx - 0.7f * dp, y0, fx + 0.7f * dp, y1, soft);
        }
        // bright line below
        rect.set(fx - 0.8f * dp, jy, fx + 0.8f * dp, H);
        c.drawBitmap(creaseLine, null, rect, plain);
        rect.set(fx + 1.6f * dp, jy + 6 * dp, fx + 2.3f * dp, H);
        c.drawBitmap(creaseLine2, null, rect, plain);
        // faint glow either side
        rect.set(fx - 2.6f * dp, jy, fx + 3.4f * dp, H);
        c.drawBitmap(creaseGlow, null, rect, plain);
    }

    private void drawBar(Canvas c, Event e, int fx, float W, float H) {
        int half = Math.round(W / 2f);
        int x1, x2;
        if (e.right) {
            x1 = fx;
            x2 = e.reach >= 1f ? Math.round(W) : fx + Math.round(half * e.reach);
        } else {
            x1 = e.reach >= 1f ? 0 : fx - Math.round(half * e.reach);
            x2 = fx;
        }
        int len = Math.max(1, x2 - x1);
        if (e.tex == null || e.texLen != len) {
            e.tex = renderBand(e.band, len, e.seed);
            e.texLen = len;
        }
        int glow = Math.round(4 * dp);
        int thick = bandThickness(e.band);
        c.drawBitmap(e.tex, x1, Math.round(e.ny * H - thick / 2f) - glow, plain);
    }

    /**
     * The big black mark where the first band meets the crease: a flame shape
     * about 6x as tall as the band is thick, a thin spike on top, bulging to
     * one side at band level, with a tail running down into the crease line.
     */
    private void drawMark(Canvas c, Event e, int fx, float H) {
        long seed = e.seed ^ 0x5DEECE66DL;
        Random r = new Random(seed);
        float bt = bandThickness(e.band);
        float jy = e.ny * H;
        float height = bt * (5.6f + r.nextFloat() * 1.2f);
        float maxHW = bt * (1.05f + r.nextFloat() * 0.25f);
        float top = jy - height * 0.6f;
        // bulges away from the band (the band side is covered by the band start)
        float side = e.right ? -1 : 1;
        float cx = fx + side * 0.05f * maxHW;
        int n = 64;
        float[] ax = new float[n + 1], bx = new float[n + 1], ys = new float[n + 1];
        for (int i = 0; i <= n; i++) {
            float t = i / (float) n;
            float sh = (float) Math.pow(Math.sin(Math.PI * Math.pow(t, 1.3)), 1.1);
            float dl = (t - 0.78f) / 0.07f;
            sh *= 1 - 0.35f * (float) Math.exp(-dl * dl);
            float wOut = maxHW * sh * (0.72f + 0.5f * fbm(seed, t * 6f));
            float wIn = maxHW * 0.5f * sh * (0.75f + 0.45f * fbm(seed + 17, t * 6f));
            ys[i] = top + t * height;
            ax[i] = cx + side * wOut;
            bx[i] = cx - side * wIn;
        }
        path.reset();
        path.moveTo(ax[0], ys[0]);
        for (int i = 1; i <= n; i++) path.lineTo(ax[i], ys[i]);
        for (int i = n; i >= 0; i--) path.lineTo(bx[i], ys[i]);
        path.close();
        soft.setStyle(Paint.Style.FILL);
        soft.setMaskFilter(new BlurMaskFilter(1.2f * dp, BlurMaskFilter.Blur.NORMAL));
        soft.setColor(Color.argb(250, 2, 2, 5));
        c.drawPath(path, soft);
        soft.setMaskFilter(null);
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
        soft.setMaskFilter(new BlurMaskFilter(3 * dp, BlurMaskFilter.Blur.NORMAL));
        soft.setColor(Color.BLACK);
        c.drawPath(path, soft);
        soft.setMaskFilter(null);
        c.save();
        c.clipRect(dir > 0 ? fx : fx - maxW * 0.78f, 0, dir > 0 ? fx + maxW * 0.78f : fx, H);
        c.drawPath(path, soft);
        c.restore();
    }
}
