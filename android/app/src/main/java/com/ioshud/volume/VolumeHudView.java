package com.ioshud.volume;

import android.content.Context;
import android.content.res.Configuration;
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
 * The HUD: a vertical capsule on the left edge of the screen, fill rising from
 * the bottom, speaker at the bottom. Everything is drawn by hand so the
 * proportions and the icon inversion match the reference exactly and render the
 * same on every Android version.
 *
 * Lifecycle after the last volume change:
 *
 *   0 ms      -> 1000 ms   full capsule, holds
 *   1000 ms   -> 1300 ms   collapses into a thin line at the left edge
 *   1300 ms   -> 2200 ms   sits as a line
 *   2200 ms   -> 2560 ms   slides off the left edge and fades
 *   2560 ms                removed from the window
 *
 * The capsule also *opens* from a line on the way in, so entering and leaving
 * use the same gesture.
 */
public class VolumeHudView extends View {

    public interface Listener {
        void onHudHidden();

        /** The window needs repositioning (rotation / size change). */
        void onGeometryChanged();
    }

    /* --- the dismiss timeline, in milliseconds --- */
    private static final long HOLD_MS = 1000L;
    private static final long COLLAPSE_MS = 300L;
    private static final long LINE_HOLD_MS = 900L;
    private static final long EXIT_MS = 360L;

    /** Horizontal squeeze at rest (a line) and fully collapsed. */
    private static final float OPEN_LINE = 0.10f;
    private static final float COLLAPSED_LINE = 0.12f;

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
    private float hudW;      // capsule width
    private float hudH;      // capsule height
    private float radius;
    private float iconSize;
    private float iconBottom;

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
    float collapse;                  // 0 = full capsule, 1 = a line
    float exit;                      // 0 = in place, 1 = off the left edge

    public VolumeHudView(Context context) {
        this(context, null);
    }

    public VolumeHudView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public VolumeHudView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        pad = dp(6f);

        bgPaint.setStyle(Paint.Style.FILL);
        bgPaint.setColor(COLOR_MATERIAL);

        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(COLOR_FILL);

        glyphPaint.setStyle(Paint.Style.FILL);
        glyphPaint.setStrokeJoin(Paint.Join.ROUND);

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(Math.max(1f, getResources().getDisplayMetrics().density * 0.75f));
        strokePaint.setColor(0x33FFFFFF);

        computeMetrics();
        buildGlyph();
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    /**
     * Sized from the current screen so it stays proportionate in landscape and
     * on tablets. Called again whenever the configuration changes.
     */
    private void computeMetrics() {
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;

        hudW = Math.min(dp(60f), Math.max(dp(46f), sw * 0.155f));
        // never taller than 40% of the screen, so landscape still fits
        hudH = Math.min(hudW * 2.55f, sh * 0.40f);

        radius = hudW / 2f;
        iconSize = hudW * 0.44f;
        iconBottom = hudW * 0.24f;

        shinePaint.setShader(new LinearGradient(0f, 0f, hudW, 0f,
                0x22FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        computeMetrics();
        requestLayout();
        invalidate();
        if (listener != null) listener.onGeometryChanged();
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

    public boolean isShowing() {
        return visible;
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
        // opens out of a line at the left edge, and closes back into one
        float open = OPEN_LINE + (1f - OPEN_LINE) * a;
        float squeeze = 1f - (1f - COLLAPSED_LINE) * collapse;
        float sx = open * squeeze;

        // a small pop when you hit 0 % or 100 %
        float pulseScale = 1f + 0.035f * (float) Math.sin(
                Math.min(1f, Math.max(0f, pulse.value)) * Math.PI);

        float alpha = Math.max(0f, Math.min(1f, a * 1.45f)) * (1f - 0.85f * exit);
        if (alpha <= 0.002f) return;

        // contents vanish quickly so only the shell is seen collapsing
        float content = Math.max(0f, 1f - collapse * 3.2f)
                * Math.min(1f, a * 1.8f);
        float exitDx = -exit * (hudW + pad + dp(14f));

        // animate the real width so the ends stay round all the way down to a
        // line — scaling X would pinch them into a lens
        float w = Math.max(dp(2f), hudW * sx);
        float r = w / 2f;

        int save = canvas.save();
        canvas.translate(pad + exitDx, pad);
        canvas.scale(1f, pulseScale, 0f, hudH / 2f);

        // capsule
        pillPath.reset();
        tmp.set(0f, 0f, w, hudH);
        pillPath.addRoundRect(tmp, r, r, Path.Direction.CW);

        bgPaint.setColor(COLOR_MATERIAL);
        bgPaint.setAlpha((int) (Color.alpha(COLOR_MATERIAL) * alpha));
        canvas.drawPath(pillPath, bgPaint);

        // fill rises from the bottom
        float fh = hudH * Math.max(0f, Math.min(1f, fill.value));
        float splitY = hudH - fh;

        int c1 = canvas.save();
        canvas.clipPath(pillPath);

        if (content > 0.001f) {
            fillPaint.setColor(COLOR_FILL);
            fillPaint.setAlpha((int) (255 * alpha * content));
            tmp.set(0f, splitY, w, hudH);
            canvas.drawRect(tmp, fillPaint);

            // soft edge on the fill, like a liquid surface
            shinePaint.setAlpha((int) (255 * alpha * content));
            canvas.drawRect(0f, splitY, w, hudH, shinePaint);
        }

        strokePaint.setAlpha((int) (0x33 * alpha));
        canvas.drawPath(pillPath, strokePaint);

        if (content > 0.001f) {
            // glyph inverts exactly at the fill line: white above it, dark below
            canvas.save();
            canvas.clipRect(0f, 0f, w, splitY);
            drawGlyph(canvas, Color.WHITE, alpha * content, w);
            canvas.restore();

            canvas.save();
            canvas.clipRect(0f, splitY, w, hudH);
            drawGlyph(canvas, COLOR_GLYPH_DARK, alpha * content, w);
            canvas.restore();
        }

        canvas.restoreToCount(c1);
        canvas.restoreToCount(save);
    }

    private void drawGlyph(Canvas canvas, int color, float alpha, float w) {
        float s = iconSize / 24f;
        float s1 = Math.min(1f, icon.value / 0.55f);
        float s2 = Math.min(1f, Math.max(0f, (icon.value - 0.4f) / 0.6f));
        boolean muted = step == 0;

        int save = canvas.save();
        // centred horizontally, sitting near the bottom of the capsule
        canvas.translate((w - iconSize) / 2f, hudH - iconBottom - iconSize);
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
