package com.ioshud.volume;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;

/**
 * Watches the media volume and drives the HUD. Detection lives in
 * {@link VolumeWatcher} (observer + broadcast + poll) because no single channel
 * fires on every OEM skin.
 */
public class VolumeHudService extends Service {

    public static final String ACTION_START = "com.ioshud.volume.START";
    public static final String ACTION_STOP = "com.ioshud.volume.STOP";
    public static final String ACTION_PREVIEW = "com.ioshud.volume.PREVIEW";

    private static final String CHANNEL_ID = "hud";
    private static final int NOTIFICATION_ID = 42;

    /* --- diagnostics the activity reads to show what is going on --- */
    static volatile boolean isRunning;
    static volatile long lastEventMs;      // uptimeMillis of the last detected change
    static volatile int lastStepSeen = -1;
    static volatile boolean lastShowOk = true;
    static volatile String lastError;
    static volatile int eventsSeen;

    private VolumeWatcher watcher;
    private HudOverlay overlay;
    private Vibrator vibrator;

    @Override
    public void onCreate() {
        super.onCreate();
        vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        overlay = new HudOverlay(this);

        if (!startForegroundCompat()) return;
        isRunning = true;

        watcher = new VolumeWatcher(this, new VolumeWatcher.Callback() {
            @Override
            public void onStep(int step) {
                lastEventMs = SystemClock.uptimeMillis();
                lastStepSeen = step;
                eventsSeen++;
                boolean endpoint = step == 0 || step == VolumeWatcher.STEPS;
                show(step, endpoint);
            }
        });
        watcher.start();
    }

    private void show(int step, boolean endpoint) {
        if (overlay == null) return;
        lastShowOk = overlay.show(step);
        lastError = overlay.lastError;
        buzz(endpoint);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_PREVIEW.equals(action)) {
            // Lets the user prove the overlay path works without touching the keys.
            int step = watcher != null ? watcher.currentStep() : 8;
            lastEventMs = SystemClock.uptimeMillis();
            lastStepSeen = step;
            eventsSeen++;
            show(step, false);
        }
        return START_STICKY;
    }

    private void buzz(boolean endpoint) {
        if (vibrator == null || !vibrator.hasVibrator()) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (endpoint) {
                    vibrator.vibrate(VibrationEffect.createWaveform(
                            new long[]{0, 8, 26, 12}, -1));
                } else {
                    vibrator.vibrate(VibrationEffect.createOneShot(
                            6, VibrationEffect.DEFAULT_AMPLITUDE));
                }
            } else {
                vibrator.vibrate(endpoint ? 20 : 6);
            }
        } catch (Throwable ignored) {
        }
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "Volume HUD", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Keeps the volume overlay running");
        channel.setShowBadge(false);
        nm.createNotificationChannel(channel);
    }

    /** @return true when the service is allowed to stay in the foreground. */
    private boolean startForegroundCompat() {
        createChannel();

        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        b.setContentTitle("Volume HUD is on")
                .setContentText("Press a volume key to see it")
                .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
                .setOngoing(true);

        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        b.setContentIntent(pi);

        Intent stop = new Intent(this, VolumeHudService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        b.addAction(new Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(
                        this, android.R.drawable.ic_menu_close_clear_cancel),
                "Stop", stopPi).build());

        Notification n = b.build();
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIFICATION_ID, n);
            }
            return true;
        } catch (Throwable t) {
            // e.g. ForegroundServiceStartNotAllowedException on aggressive OEM builds.
            lastError = t.getClass().getSimpleName();
            isRunning = false;
            stopSelf();
            return false;
        }
    }

    @Override
    public void onDestroy() {
        isRunning = false;
        if (watcher != null) {
            watcher.stop();
            watcher = null;
        }
        if (overlay != null) {
            overlay.destroy();
            overlay = null;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
