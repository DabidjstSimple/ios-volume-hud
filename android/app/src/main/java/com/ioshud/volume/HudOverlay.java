package com.ioshud.volume;

import android.content.Context;
import android.graphics.Insets;
import android.graphics.PixelFormat;
import android.os.Build;
import android.provider.Settings;
import android.view.Gravity;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;

/**
 * Adds / removes the HUD window. The view owns its own dismiss timeline and
 * calls back when it is done, so there are no timers here to get out of sync
 * with the animation.
 */
class HudOverlay {

    private final Context context;
    private final WindowManager wm;
    private final float density;

    private VolumeHudView view;
    private WindowManager.LayoutParams lp;

    /** Last failure reason, surfaced in the app so problems are visible. */
    String lastError;

    HudOverlay(Context context) {
        this.context = context.getApplicationContext();
        this.wm = (WindowManager) this.context.getSystemService(Context.WINDOW_SERVICE);
        this.density = this.context.getResources().getDisplayMetrics().density;
    }

    boolean canDraw() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                || Settings.canDrawOverlays(context);
    }

    /** @return true when the HUD is on screen. */
    boolean show(int step) {
        if (wm == null) {
            lastError = "WindowManager unavailable";
            return false;
        }
        if (!canDraw()) {
            lastError = "Overlay permission not granted";
            return false;
        }
        if (view == null && !add()) {
            return false;
        }
        view.show(step);
        lastError = null;
        return true;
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
            lastError = t.getClass().getSimpleName()
                    + (t.getMessage() == null ? "" : ": " + t.getMessage());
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
