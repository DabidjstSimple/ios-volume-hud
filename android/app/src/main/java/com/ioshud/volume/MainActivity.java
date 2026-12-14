package com.ioshud.volume;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.widget.Button;
import android.widget.SeekBar;
import android.widget.TextView;

public class MainActivity extends Activity {

    private static final int REQ_OVERLAY = 11;
    private static final int REQ_NOTIFICATIONS = 12;

    private TextView status;
    private TextView diag;
    private Button toggle;
    private SeekBar seek;
    private TextView volumeLabel;
    private VolumeHudView preview;
    private AudioManager audio;
    private boolean bindingSeek;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            updateStatus();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        audio = (AudioManager) getSystemService(AUDIO_SERVICE);

        status = findViewById(R.id.status);
        diag = findViewById(R.id.diag);
        toggle = findViewById(R.id.btnToggle);
        seek = findViewById(R.id.seek);
        volumeLabel = findViewById(R.id.volumeLabel);
        preview = findViewById(R.id.preview);
        preview.setPinned(true);

        findViewById(R.id.btnOverlay).setOnClickListener(v -> requestOverlay());
        findViewById(R.id.btnTest).setOnClickListener(v -> previewHud());
        toggle.setOnClickListener(v -> {
            if (VolumeHudService.isRunning) stopHud();
            else startHud();
        });

        seek.setMax(Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser || bindingSeek) return;
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0);
                updateVolumeLabel(progress);
                preview.show(stepOf(progress));
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
            }
        });

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFICATIONS);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(tick);
    }

    private void refresh() {
        updateStatus();

        bindingSeek = true;
        int current = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        seek.setProgress(current);
        bindingSeek = false;
        updateVolumeLabel(current);
        preview.show(stepOf(current));
    }

    private void updateStatus() {
        boolean overlayOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                || Settings.canDrawOverlays(this);
        boolean running = VolumeHudService.isRunning;

        toggle.setText(running ? "Stop the HUD" : "Start the HUD");

        if (!overlayOk) {
            status.setText("Step 1 of 2 — grant the overlay permission");
            diag.setText("Android only lets an app draw on top of others once you allow it. "
                    + "Tap \"Grant overlay permission\" below.");
            return;
        }
        if (!running) {
            status.setText("Overlay granted · HUD stopped");
            diag.setText("Tap \"Start the HUD\", then press a volume key anywhere.");
            return;
        }

        long last = VolumeHudService.lastEventMs;
        String seen = last == 0
                ? "no volume change detected yet"
                : "last change " + ((SystemClock.uptimeMillis() - last) / 1000) + "s ago"
                  + " · step " + VolumeHudService.lastStepSeen + "/16";

        status.setText("Overlay granted · HUD running");
        StringBuilder sb = new StringBuilder();
        sb.append("Detector: ").append(seen);
        if (!VolumeHudService.lastShowOk) {
            sb.append("\nWindow error: ").append(VolumeHudService.lastError);
        } else if (VolumeHudService.eventsSeen == 0) {
            sb.append("\n\nIf pressing the keys does nothing, Android is probably freezing the "
                    + "background service. Turn off battery optimisation for this app, then "
                    + "start the HUD again.");
        }
        diag.setText(sb.toString());
    }

    private int stepOf(int value) {
        int max = Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        return Math.round(value * 16f / max);
    }

    private void updateVolumeLabel(int value) {
        int max = Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        volumeLabel.setText("Media volume  " + value + " / " + max);
    }

    private void previewHud() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            requestOverlay();
            return;
        }
        if (!VolumeHudService.isRunning) {
            // Starting the service with the preview action also shows the HUD once.
            Intent i = new Intent(this, VolumeHudService.class)
                    .setAction(VolumeHudService.ACTION_PREVIEW);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i);
            else startService(i);
        } else {
            startService(new Intent(this, VolumeHudService.class)
                    .setAction(VolumeHudService.ACTION_PREVIEW));
        }
        toggle.postDelayed(this::updateStatus, 400);
    }

    private void requestOverlay() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return;
        Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName()));
        startActivityForResult(i, REQ_OVERLAY);
    }

    private void startHud() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            requestOverlay();
            return;
        }
        Intent i = new Intent(this, VolumeHudService.class).setAction(VolumeHudService.ACTION_START);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i);
        else startService(i);
        toggle.postDelayed(this::updateStatus, 400);
    }

    private void stopHud() {
        stopService(new Intent(this, VolumeHudService.class));
        toggle.postDelayed(this::updateStatus, 400);
    }
}
