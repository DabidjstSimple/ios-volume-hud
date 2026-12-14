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
 *
 * The window is anchored to the left edge and centred vertically by the window
 * manager itself, so rotation needs no manual maths — only the left inset has
 * to be re-read, because in landscape a cutout or the navigation bar can sit on
 * that side.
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

            @Override
            public void onGeometryChanged() {
                reposition();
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

        // START + CENTER_VERTICAL keeps it pinned to the left edge and centred,
        // in portrait and landscape alike.
        p.gravity = Gravity.START | Gravity.CENTER_VERTICAL;
        p.x = Math.round(14 * density) + leftInset();
        p.y = 0;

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

    /** Re-apply the position after a rotation or a size change. */
    private void reposition() {
        if (view == null || lp == null) return;
        lp.x = Math.round(14 * density) + leftInset();
        lp.y = 0;
        try {
            wm.updateViewLayout(view, lp);
        } catch (Throwable ignored) {
        }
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

    /** Cutout / navigation bar on the left side, in pixels. */
    private int leftInset() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                WindowMetrics metrics = wm.getCurrentWindowMetrics();
                WindowInsets insets = metrics.getWindowInsets();
                Insets i = insets.getInsets(
                        WindowInsets.Type.displayCutout() | WindowInsets.Type.navigationBars());
                return i.left;
            } catch (Throwable ignored) {
            }
        }
        return 0;
    }
}
