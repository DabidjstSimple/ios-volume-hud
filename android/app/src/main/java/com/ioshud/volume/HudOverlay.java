package com.ioshud.volume;

import android.content.Context;
import android.graphics.Insets;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;

/**
 * Adds / removes the HUD window. The window is created once and reused, so
 * repeated volume presses only re-run the animation — exactly like iOS.
 */
class HudOverlay {

    private final Context context;
    private final WindowManager wm;
    private final float density;

    private static final long HOLD_MS = 1600L;

    private VolumeHudView view;
    private WindowManager.LayoutParams lp;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable dismiss = new Runnable() {
        @Override
        public void run() {
            if (view != null) view.hide();
        }
    };

    HudOverlay(Context context) {
        this.context = context.getApplicationContext();
        this.wm = (WindowManager) this.context.getSystemService(Context.WINDOW_SERVICE);
        this.density = this.context.getResources().getDisplayMetrics().density;
    }

    boolean canDraw() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                || Settings.canDrawOverlays(context);
    }

    void show(int step) {
        if (!canDraw()) return;
        if (view == null) {
            if (!add()) return;
        }
        view.show(step);
        handler.removeCallbacks(dismiss);
        handler.postDelayed(dismiss, HOLD_MS);
    }

    private boolean add() {
        VolumeHudView v = new VolumeHudView(context);
        v.setListener(new VolumeHudView.Listener() {
            @Override
            public void onHudHidden() {
                remove();
            }
        });

        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);

        p.gravity = Gravity.TOP | Gravity.START;
        // the view carries a few dp of padding for its entry animation
        p.x = Math.round(16 * density - 6 * density);
        p.y = topInset() + Math.round(6 * density);

        try {
            wm.addView(v, p);
        } catch (Throwable t) {
            return false;
        }
        view = v;
        lp = p;
        return true;
    }

    void remove() {
        if (view != null) {
            try {
                wm.removeViewImmediate(view);
            } catch (Throwable ignored) {
            }
            view = null;
        }
    }

    void destroy() {
        handler.removeCallbacks(dismiss);
        remove();
    }

    /** Status bar height plus any display cutout — the HUD sits just below it. */
    private int topInset() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                WindowMetrics metrics = wm.getCurrentWindowMetrics();
                WindowInsets insets = metrics.getWindowInsets();
                Insets i = insets.getInsets(
                        WindowInsets.Type.statusBars() | WindowInsets.Type.displayCutout());
                return i.top;
            } catch (Throwable ignored) {
            }
        }
        int id = context.getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (id > 0) {
            return context.getResources().getDimensionPixelSize(id);
        }
        return Math.round(24 * density);
    }
}
