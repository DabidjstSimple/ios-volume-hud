package com.ioshud.volume;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;

/**
 * Watches the media volume through three independent channels, because no single
 * one is reliable across Android versions and OEM skins:
 *
 *   1. a ContentObserver on Settings.System — works on stock Android and most
 *      devices, but several OEMs never write the volume key back to Settings,
 *   2. the android.media.VOLUME_CHANGED_ACTION broadcast — delivered on most
 *      devices, suppressed on a few,
 *   3. a cheap poll of AudioManager as the guarantee. This is what makes the HUD
 *      actually appear on MIUI / One UI / ColorOS, where (1) and (2) both go quiet.
 *
 * All three funnel into {@link #sample()}, which de-duplicates by step, so a
 * single volume press produces exactly one HUD update no matter how many
 * channels fire.
 */
class VolumeWatcher {

    interface Callback {
        void onStep(int step);
    }

    static final int STEPS = 16;

    /** Poll cadence while the screen is on. One binder read of a cached int. */
    private static final long POLL_MS = 150L;
    /** Much slower while the screen is off — nothing can see the HUD anyway. */
    private static final long POLL_IDLE_MS = 900L;

    private final Context context;
    private final AudioManager audio;
    private final Callback callback;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final PowerManager power;

    private ContentObserver observer;
    private BroadcastReceiver receiver;
    private boolean started;
    private int lastStep = -1;

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (!started) return;
            boolean interactive = power == null || power.isInteractive();
            if (interactive) sample();
            handler.postDelayed(this, interactive ? POLL_MS : POLL_IDLE_MS);
        }
    };

    VolumeWatcher(Context context, Callback callback) {
        this.context = context.getApplicationContext();
        this.callback = callback;
        this.audio = (AudioManager) this.context.getSystemService(Context.AUDIO_SERVICE);
        this.power = (PowerManager) this.context.getSystemService(Context.POWER_SERVICE);
    }

    void start() {
        if (started) return;
        started = true;

        // Prime the baseline without firing, so starting the service doesn't
        // pop the HUD on its own.
        lastStep = currentStep();

        registerObserver();
        registerReceiver();
        handler.postDelayed(poll, POLL_MS);
    }

    void stop() {
        started = false;
        handler.removeCallbacks(poll);

        if (observer != null) {
            try {
                context.getContentResolver().unregisterContentObserver(observer);
            } catch (Throwable ignored) {
            }
            observer = null;
        }
        if (receiver != null) {
            try {
                context.unregisterReceiver(receiver);
            } catch (Throwable ignored) {
            }
            receiver = null;
        }
    }

    int currentStep() {
        if (audio == null) return 0;
        try {
            int max = Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
            int current = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
            if (current < 0) current = 0;
            int step = Math.round(current * (float) STEPS / max);
            return Math.max(0, Math.min(STEPS, step));
        } catch (Throwable t) {
            return 0;
        }
    }

    /** Read the volume; emit only when the step actually moved. */
    private void sample() {
        int step = currentStep();
        if (step == lastStep) return;
        lastStep = step;
        callback.onStep(step);
    }

    private void registerObserver() {
        observer = new ContentObserver(handler) {
            @Override
            public void onChange(boolean selfChange) {
                sample();
            }
        };
        try {
            context.getContentResolver().registerContentObserver(
                    Settings.System.CONTENT_URI, true, observer);
        } catch (Throwable ignored) {
            observer = null;
        }
    }

    private void registerReceiver() {
        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                if (intent == null) return;
                int stream = intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1);
                // -1 means the device didn't say which stream — assume media.
                if (stream == -1 || stream == AudioManager.STREAM_MUSIC) sample();
            }
        };

        IntentFilter filter = new IntentFilter();
        filter.addAction("android.media.VOLUME_CHANGED_ACTION");
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                context.registerReceiver(receiver, filter);
            }
        } catch (Throwable ignored) {
            receiver = null;
        }
    }
}
