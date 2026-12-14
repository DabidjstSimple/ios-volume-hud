package com.ioshud.volume;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

/**
 * The HUD itself. Everything is drawn by hand so the proportions, the material
 * and the icon inversion match iOS exactly, and so it renders identically on
 * every Android version (no OEM widget styling involved).
 *
 * Lifecycle after the last volume change:
 *
 *   0 ms      -> 1000 ms   full pill, holds
 *   1000 ms   -> 1300 ms   collapses into a thin line
 *   1300 ms   -> 2200 ms   sits as a line
 *   2200 ms   -> 2560 ms   slides off the left edge and fades
 *   2560 ms                removed from the window
 *
 * Any new volume change restarts the clock at 0 ms and re-expands the pill.
 */
public class VolumeHudView extends View {

    public interface Listener {
        void onHudHidden();
    }

    /* --- the dismiss timeline, in milliseconds --- */
    private static final long HOLD_MS = 1000L;
    private static final long COLLAPSE_MS = 300L;
    private static final long LINE_HOLD_MS = 900L;
    private static final long EXIT_MS = 360L;

    /** How far the pill shrinks on each axis when it collapses to a line. */
    private static final float COLLAPSE_X = 0.62f;
    private static final float COLLAPSE_Y = 0.90f;

    private static final float STEPS = 16f;
    private static final int COLOR_MATERIAL = 0xB32B2B2F;   // translucent dark material
    private static final int COLOR_FILL = 0xFFFFFFFF;
    private static final int COLOR_GLYPH_DARK = 0xFF111114;

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glyphPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path pillPath = new Path();
    private final Path bodyPath = new Path();
    private final Path slashPath = new Path();
    private final RectF tmp = new RectF();

    private final float pad;
    private final float hudW;
    private final float hudH;
    private final float radius;
    private final float iconSize;
    private final float iconLeft;
    private final float rise;

    private final Spring appear = new Spring(0f);
    private final Spring fill = new Spring(0.5f);
    private final Spring icon = new Spring(0.55f);
    private final Spring pulse = new Spring(1f);

    private int step = 8;
    private boolean visible;
    private boolean animating;
    private long lastMs;
    private Listener listener;

    /* timeline state */
    private long shownAt;
    private boolean timelineActive;
    private boolean pinned;          // in-app preview: never auto-dismiss
    float collapse;                  // 0 = full pill, 1 = a line (package-private for tests)
    float exit;                      // 0 = in place, 1 = off the left edge

    public VolumeHudView(Context context) {
        this(context, null);
    }

    public VolumeHudView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public VolumeHudView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        float d = getResources().getDisplayMetrics().density;
        float sw = getResources().getDisplayMetrics().widthPixels;

        hudW = Math.min(dp(192f), Math.max(dp(158f), sw * 0.46f));
        hudH = hudW * 0.2778f;
        radius = hudH / 2f;
        iconSize = hudH * 0.52f;
        iconLeft = hudW * 0.0778f;
        pad = dp(6f);
        rise = dp(14f);

        bgPaint.setStyle(Paint.Style.FILL);
        bgPaint.setColor(COLOR_MATERIAL);

        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(COLOR_FILL);

        glyphPaint.setStyle(Paint.Style.FILL);
        glyphPaint.setStrokeJoin(Paint.Join.ROUND);

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(Math.max(1f, d * 0.75f));
        strokePaint.setColor(0x33FFFFFF);

        shinePaint.setShader(new LinearGradient(0f, 0f, 0f, hudH,
                0x26FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));

        buildGlyph();
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    /** Pinned views (the in-app preview) stay on screen and never auto-dismiss. */
    public void setPinned(boolean value) {
        pinned = value;
        if (value) {
            timelineActive = false;
            collapse = 0f;
            exit = 0f;
            invalidate();
        }
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    /* ------------------------------------------------------------------
       Glyph geometry, authored in a 24 x 24 space like an SF Symbol.
       ------------------------------------------------------------------ */
    private void buildGlyph() {
        // speaker body
        bodyPath.reset();
        bodyPath.moveTo(3.35f, 9.30f);
        bodyPath.lineTo(6.20f, 9.30f);
        bodyPath.lineTo(10.55f, 5.55f);
        bodyPath.lineTo(10.55f, 18.45f);
        bodyPath.lineTo(6.20f, 14.70f);
        bodyPath.lineTo(3.35f, 14.70f);
        bodyPath.close();

        // mute slash
        slashPath.reset();
        slashPath.moveTo(12.60f, 20.55f);
        slashPath.lineTo(21.55f, 10.35f);
    }

    /* ------------------------------------------------------------------
       Public API
       ------------------------------------------------------------------ */
    public void show(int volumeStep) {
        boolean wasHidden = !visible;
        visible = true;
        if (wasHidden) {
            appear.value = 0f;
            appear.velocity = 0f;
            appear.k = 430f;
            appear.c = 27f;
        }
        appear.target = 1f;

        // restart the dismiss clock and un-collapse if it was already shrinking
        collapse = 0f;
        exit = 0f;
        shownAt = SystemClock.uptimeMillis();
        timelineActive = !pinned;

        setStep(volumeStep, wasHidden);
        start();
        invalidate();
    }

    public void setStep(int v, boolean initial) {
        v = Math.max(0, Math.min(16, v));
        boolean changed = v != step;
        int jump = Math.abs(v - step);
        step = v;

        fill.target = v / STEPS;
        if (!initial && changed) {
            fill.k = jump > 2 ? 250f : 330f;
            fill.c = jump > 2 ? 23f : 27f;
        }
        icon.target = v == 0 ? 0f : (v > 9 ? 1f : 0.55f);

        if (!initial && changed && (v == 0 || v == 16)) {
            pulse.value = 0f;
            pulse.velocity = 0f;
            pulse.target = 1f;
        }
        if (!initial) start();
    }

    /** Remove immediately. The exit animation has already played by now. */
    public void hide() {
        if (!visible) return;
        visible = false;
        timelineActive = false;
        animating = false;
        lastMs = 0;
        collapse = 0f;
        exit = 0f;
        invalidate();
        if (listener != null) listener.onHudHidden();
    }

    /** Test hook: jump every spring to its target so one frame can be drawn. */
    void snapSprings() {
        appear.value = appear.target;
        appear.velocity = 0f;
        fill.value = fill.target;
        fill.velocity = 0f;
        icon.value = icon.target;
        icon.velocity = 0f;
        pulse.value = 1f;
        pulse.velocity = 0f;
    }

    public boolean isShowing() {
        return visible;
    }

    private void start() {
        if (!animating) {
            animating = true;
            lastMs = 0;
            postOnAnimation(ticker);
        }
    }

    /* ------------------------------------------------------------------
       Timeline
       ------------------------------------------------------------------ */
    /** Snapshot of the dismiss sequence at a point in time. */
    static final class Phase {
        final float collapse;
        final float exit;
        final boolean done;

        Phase(float collapse, float exit, boolean done) {
            this.collapse = collapse;
            this.exit = exit;
            this.done = done;
        }
    }

    /**
     * Pure timing function: given the milliseconds since the last volume change,
     * where is the pill? Kept static and clock-free so it can be unit-tested.
     */
    static Phase phaseAt(long t) {
        long collapseAt = HOLD_MS;
        long lineAt = collapseAt + COLLAPSE_MS;
        long exitAt = lineAt + LINE_HOLD_MS;
        long doneAt = exitAt + EXIT_MS;

        if (t < collapseAt) return new Phase(0f, 0f, false);
        if (t < lineAt) {
            return new Phase(easeOut((t - collapseAt) / (float) COLLAPSE_MS), 0f, false);
        }
        if (t < exitAt) return new Phase(1f, 0f, false);
        if (t < doneAt) {
            return new Phase(1f, easeIn((t - exitAt) / (float) EXIT_MS), false);
        }
        return new Phase(1f, 1f, true);
    }

    /** @return true when the whole sequence has finished and the view can go. */
    private boolean advanceTimeline(long now) {
        if (!timelineActive) return false;
        Phase p = phaseAt(now - shownAt);
        collapse = p.collapse;
        exit = p.exit;
        return p.done;
    }

    private static float easeOut(float x) {
        x = Math.max(0f, Math.min(1f, x));
        float inv = 1f - x;
        return 1f - inv * inv * inv;
    }

    private static float easeIn(float x) {
        x = Math.max(0f, Math.min(1f, x));
        return x * x;
    }

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            long now = SystemClock.uptimeMillis();
            float dt = lastMs == 0 ? 0.016f : Math.min(0.05f, (now - lastMs) / 1000f);
            lastMs = now;

            boolean finished = advanceTimeline(now);

            appear.step(dt);
            fill.step(dt);
            icon.step(dt);
            pulse.step(dt);
            invalidate();

            if (finished) {
                animating = false;
                lastMs = 0;
                visible = false;
                timelineActive = false;
                collapse = 0f;
                exit = 0f;
                if (listener != null) listener.onHudHidden();
                return;
            }

            if (timelineActive
                    || !appear.settled() || !fill.settled()
                    || !icon.settled() || !pulse.settled()) {
                postOnAnimation(this);
            } else {
                animating = false;
                lastMs = 0;
            }
        }
    };

    /* ------------------------------------------------------------------
       Measurement / drawing
       ------------------------------------------------------------------ */
    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(
                Math.round(hudW + pad * 2),
                Math.round(hudH + pad * 2));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float a = Math.max(0f, Math.min(1.06f, appear.value));
        float scale = (0.88f + 0.12f * a) * (1f + 0.035f * (float) Math.sin(
                Math.min(1f, Math.max(0f, pulse.value)) * Math.PI));
        float ty = -rise * (1f - Math.min(1f, a));
        float alpha = Math.max(0f, Math.min(1f, a * 1.45f)) * (1f - 0.85f * exit);
        if (alpha <= 0.002f) return;

        // collapsed box, centred on the full pill
        float cw = hudW * (1f - COLLAPSE_X * collapse);
        float ch = hudH * (1f - COLLAPSE_Y * collapse);
        float ox = (hudW - cw) * 0.5f;
        float oy = (hudH - ch) * 0.5f;
        float r = ch * 0.5f;

        // the contents vanish quickly; only the shell shrinks
        float content = Math.max(0f, 1f - collapse * 3.2f);
        // travel just far enough for the collapsed line to clear the left edge of
        // the window; the window itself sits ~10dp inside the screen edge
        float exitDx = -exit * (pad + hudW * (1f - COLLAPSE_X) + dp(14f));

        int save = canvas.save();
        canvas.translate(pad, pad + hudH / 2f);
        canvas.scale(scale, scale);
        canvas.translate(0f, -hudH / 2f + ty);
        canvas.translate(exitDx, 0f);

        // pill
        pillPath.reset();
        tmp.set(ox, oy, ox + cw, oy + ch);
        pillPath.addRoundRect(tmp, r, r, Path.Direction.CW);

        bgPaint.setColor(COLOR_MATERIAL);
        bgPaint.setAlpha((int) (Color.alpha(COLOR_MATERIAL) * alpha));
        canvas.drawPath(pillPath, bgPaint);

        // fill + glyphs are clipped to the pill
        float fw = cw * Math.max(0f, Math.min(1f, fill.value));
        int c1 = canvas.save();
        canvas.clipPath(pillPath);

        if (content > 0.001f) {
            fillPaint.setColor(COLOR_FILL);
            fillPaint.setAlpha((int) (255 * alpha * content));
            tmp.set(ox, oy, ox + fw, oy + ch);
            canvas.drawRect(tmp, fillPaint);

            // subtle top shine
            shinePaint.setAlpha((int) (255 * alpha * content));
            canvas.drawRect(ox, oy, ox + cw, oy + ch, shinePaint);
        }

        // hairline inner border
        strokePaint.setAlpha((int) (0x33 * alpha));
        canvas.drawPath(pillPath, strokePaint);

        if (content > 0.001f) {
            // glyph: white part right of the fill edge, dark part left of it
            canvas.save();
            canvas.clipRect(fw, 0f, hudW, hudH);
            drawGlyph(canvas, Color.WHITE, alpha * content);
            canvas.restore();

            canvas.save();
            canvas.clipRect(0f, 0f, fw, hudH);
            drawGlyph(canvas, COLOR_GLYPH_DARK, alpha * content);
            canvas.restore();
        }

        canvas.restoreToCount(c1);
        canvas.restoreToCount(save);
    }

    private void drawGlyph(Canvas canvas, int color, float alpha) {
        float s = iconSize / 24f;
        float s1 = Math.min(1f, icon.value / 0.55f);
        float s2 = Math.min(1f, Math.max(0f, (icon.value - 0.4f) / 0.6f));
        boolean muted = step == 0;

        int save = canvas.save();
        canvas.translate(iconLeft, hudH / 2f - iconSize / 2f);
        canvas.scale(s, s);

        int a = (int) (Color.alpha(color) * alpha);

        glyphPaint.setStyle(Paint.Style.FILL);
        glyphPaint.setColor(color);
        glyphPaint.setAlpha(a);
        glyphPaint.setStrokeJoin(Paint.Join.ROUND);
        glyphPaint.setStrokeWidth(0.55f);
        canvas.drawPath(bodyPath, glyphPaint);

        glyphPaint.setStyle(Paint.Style.STROKE);
        glyphPaint.setStrokeCap(Paint.Cap.ROUND);
        glyphPaint.setStrokeWidth(2.05f);

        if (muted) {
            canvas.drawPath(slashPath, glyphPaint);
        } else {
            if (s1 > 0.01f) {
                tmp.set(10.9f - 4.6f, 12f - 4.6f, 10.9f + 4.6f, 12f + 4.6f);
                glyphPaint.setAlpha((int) (a * s1));
                canvas.drawArc(tmp, -60f, 120f, false, glyphPaint);
            }
            if (s2 > 0.01f) {
                tmp.set(10.9f - 7.6f, 12f - 7.6f, 10.9f + 7.6f, 12f + 7.6f);
                glyphPaint.setAlpha((int) (a * s2));
                canvas.drawArc(tmp, -60f, 120f, false, glyphPaint);
            }
        }
        glyphPaint.setStyle(Paint.Style.FILL);
        canvas.restoreToCount(save);
    }

    /* ------------------------------------------------------------------
       Spring — same integrator as the web version
       ------------------------------------------------------------------ */
    static class Spring {
        float value;
        float velocity;
        float target;
        float k = 380f;
        float c = 30f;

        Spring(float v) {
            value = v;
            target = v;
        }

        void step(float dt) {
            int n = Math.max(1, (int) Math.ceil(dt / 0.004f));
            float h = dt / n;
            for (int i = 0; i < n; i++) {
                float accel = (-k * (value - target) - c * velocity);
                velocity += accel * h;
                value += velocity * h;
            }
        }

        boolean settled() {
            return Math.abs(velocity) < 0.02f && Math.abs(value - target) < 0.0015f;
        }
    }
}
