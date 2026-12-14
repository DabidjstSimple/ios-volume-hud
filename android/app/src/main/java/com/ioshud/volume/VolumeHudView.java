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
 */
public class VolumeHudView extends View {

    public interface Listener {
        void onHudHidden();
    }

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
        setStep(volumeStep, wasHidden);
        start();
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

    public void hide() {
        if (!visible) return;
        visible = false;
        appear.k = 300f;
        appear.c = 34f;
        appear.target = 0f;
        start();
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

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            long now = SystemClock.uptimeMillis();
            float dt = lastMs == 0 ? 0.016f : Math.min(0.05f, (now - lastMs) / 1000f);
            lastMs = now;

            appear.step(dt);
            fill.step(dt);
            icon.step(dt);
            pulse.step(dt);
            invalidate();

            if (!appear.settled() || !fill.settled() || !icon.settled() || !pulse.settled()) {
                postOnAnimation(this);
            } else {
                animating = false;
                lastMs = 0;
                if (!visible && listener != null) listener.onHudHidden();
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
        float alpha = Math.max(0f, Math.min(1f, a * 1.45f));
        if (alpha <= 0.001f) return;

        int save = canvas.save();
        canvas.translate(pad, pad + hudH / 2f);
        canvas.scale(scale, scale);
        canvas.translate(0f, -hudH / 2f + ty);

        // pill
        pillPath.reset();
        tmp.set(0f, 0f, hudW, hudH);
        pillPath.addRoundRect(tmp, radius, radius, Path.Direction.CW);

        bgPaint.setColor(COLOR_MATERIAL);
        bgPaint.setAlpha((int) (Color.alpha(COLOR_MATERIAL) * alpha));
        canvas.drawPath(pillPath, bgPaint);

        // fill + glyphs are clipped to the pill
        float fw = hudW * Math.max(0f, Math.min(1f, fill.value));
        int c1 = canvas.save();
        canvas.clipPath(pillPath);

        fillPaint.setColor(COLOR_FILL);
        fillPaint.setAlpha((int) (255 * alpha));
        tmp.set(0f, 0f, fw, hudH);
        canvas.drawRect(tmp, fillPaint);

        // hairline inner border
        strokePaint.setAlpha((int) (0x33 * alpha));
        canvas.drawPath(pillPath, strokePaint);

        // subtle top shine
        shinePaint.setAlpha((int) (255 * alpha));
        canvas.drawRect(0f, 0f, hudW, hudH, shinePaint);

        // glyph: white part right of the fill edge, dark part left of it
        canvas.save();
        canvas.clipRect(fw, 0f, hudW, hudH);
        drawGlyph(canvas, Color.WHITE, alpha);
        canvas.restore();

        canvas.save();
        canvas.clipRect(0f, 0f, fw, hudH);
        drawGlyph(canvas, COLOR_GLYPH_DARK, alpha);
        canvas.restore();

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
