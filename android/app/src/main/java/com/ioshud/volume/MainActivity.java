package com.ioshud.volume;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.SeekBar;
import android.widget.TextView;

public class MainActivity extends Activity {

    private static final int REQ_OVERLAY = 11;
    private static final int REQ_NOTIFICATIONS = 12;

    private TextView status;
    private Button toggle;
    private SeekBar seek;
    private TextView volumeLabel;
    private VolumeHudView preview;
    private AudioManager audio;
    private boolean bindingSeek;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        audio = (AudioManager) getSystemService(AUDIO_SERVICE);

        status = findViewById(R.id.status);
        toggle = findViewById(R.id.btnToggle);
        seek = findViewById(R.id.seek);
        volumeLabel = findViewById(R.id.volumeLabel);
        preview = findViewById(R.id.preview);

        findViewById(R.id.btnOverlay).setOnClickListener(v -> requestOverlay());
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
    }

    private void refresh() {
        boolean overlayOk = Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                || Settings.canDrawOverlays(this);
        boolean running = VolumeHudService.isRunning;

        status.setText(overlayOk
                ? (running ? "Overlay permission granted · HUD running" : "Overlay permission granted · HUD stopped")
                : "Overlay permission missing — tap below to grant it");

        toggle.setText(running ? "Stop the HUD" : "Start the HUD");

        bindingSeek = true;
        int current = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        seek.setProgress(current);
        bindingSeek = false;
        updateVolumeLabel(current);
        preview.show(stepOf(current));
    }

    private int stepOf(int value) {
        int max = Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        return Math.round(value * 16f / max);
    }

    private void updateVolumeLabel(int value) {
        int max = Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        volumeLabel.setText("Media volume  " + value + " / " + max);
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
        toggle.postDelayed(this::refresh, 350);
    }

    private void stopHud() {
        stopService(new Intent(this, VolumeHudService.class));
        toggle.postDelayed(this::refresh, 350);
    }
}
