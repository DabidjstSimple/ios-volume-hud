package com.ioshud.volume;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.database.ContentObserver;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;

/**
 * Watches the media volume and drives the HUD. Using a ContentObserver means
 * the app reacts to every source of volume change (hardware keys, apps,
 * Assistant, Bluetooth remotes) without needing an AccessibilityService.
 */
public class VolumeHudService extends Service {

    public static final String ACTION_START = "com.ioshud.volume.START";
    public static final String ACTION_STOP = "com.ioshud.volume.STOP";

    private static final String CHANNEL_ID = "hud";
    private static final int NOTIFICATION_ID = 42;
    private static final int STEPS = 16;

    private AudioManager audio;
    private HudOverlay overlay;
    private ContentObserver observer;
    private Vibrator vibrator;
    private int lastStep = -1;

    static boolean isRunning;

    @Override
    public void onCreate() {
        super.onCreate();
        audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        overlay = new HudOverlay(this);
        isRunning = true;

        createChannel();
        startForegroundCompat();
        registerVolumeObserver();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    private void registerVolumeObserver() {
        observer = new ContentObserver(new Handler(Looper.getMainLooper())) {
            @Override
            public void onChange(boolean selfChange) {
                handleVolumeChanged();
            }
        };
        try {
            getContentResolver().registerContentObserver(
                    Settings.System.getUriFor("volume_music"), false, observer);
        } catch (Throwable ignored) {
        }
    }

    private void handleVolumeChanged() {
        if (audio == null) return;
        int max = Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        int current = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        int step = Math.round(current * (float) STEPS / max);

        if (step == lastStep) return;
        boolean endpoint = lastStep != -1 && (step == 0 || step == STEPS);
        lastStep = step;

        overlay.show(step);
        if (endpoint) buzz(true);
        else buzz(false);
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

    private void startForegroundCompat() {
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
        b.addAction(new Notification.Action.Builder(null, "Stop", stopPi).build());

        Notification n = b.build();
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIFICATION_ID, n);
            }
        } catch (Throwable t) {
            // e.g. ForegroundServiceStartNotAllowedException on aggressive OEM builds
            isRunning = false;
            stopSelf();
        }
    }

    @Override
    public void onDestroy() {
        isRunning = false;
        if (observer != null) {
            try {
                getContentResolver().unregisterContentObserver(observer);
            } catch (Throwable ignored) {
            }
            observer = null;
        }
        if (overlay != null) overlay.destroy();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
