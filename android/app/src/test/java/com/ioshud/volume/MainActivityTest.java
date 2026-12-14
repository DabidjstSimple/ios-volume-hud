package com.ioshud.volume;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.media.AudioManager;
import android.view.View;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class MainActivityTest {

    @Test
    public void activityInflatesWithoutCrashing() {
        try (ActivityController<MainActivity> controller =
                     Robolectric.buildActivity(MainActivity.class)) {
            MainActivity activity = controller.setup().get();

            assertNotNull(activity.findViewById(R.id.btnToggle));
            assertNotNull(activity.findViewById(R.id.btnOverlay));
            assertNotNull(activity.findViewById(R.id.btnTest));
            assertNotNull(activity.findViewById(R.id.diag));
            assertNotNull(activity.findViewById(R.id.seek));

            View preview = activity.findViewById(R.id.preview);
            assertNotNull("custom view must inflate from XML", preview);
            assertTrue(preview instanceof VolumeHudView);
        }
    }

    @Test
    public void hudDrawsAtEveryVolumeStep() {
        VolumeHudView view = new VolumeHudView(
                RuntimeEnvironment.getApplication(), null);

        for (int step = 0; step <= 16; step++) {
            view.show(step);
            view.snapSprings();
            draw(view);
        }
    }

    /**
     * The collapse / slide-out sequence must be monotonic and must actually
     * finish — an animation that never ends would leave the window on screen
     * forever, which is the failure mode that makes an overlay feel stuck.
     */
    @Test
    public void timelineHoldsThenCollapsesThenSlidesOut() {
        VolumeHudView.Phase early = VolumeHudView.phaseAt(0);
        assertEquals(0f, early.collapse, 0.001f);
        assertEquals(0f, early.exit, 0.001f);
        assertFalse(early.done);

        // still a full pill after half a second
        assertEquals(0f, VolumeHudView.phaseAt(500).collapse, 0.001f);

        // mid-collapse: shrinking, not yet a line, not yet sliding
        VolumeHudView.Phase mid = VolumeHudView.phaseAt(1150);
        assertTrue("should be shrinking at 1150ms", mid.collapse > 0f && mid.collapse < 1f);
        assertEquals(0f, mid.exit, 0.001f);
        assertFalse(mid.done);

        // fully collapsed, sitting as a line
        VolumeHudView.Phase line = VolumeHudView.phaseAt(1800);
        assertEquals(1f, line.collapse, 0.001f);
        assertEquals(0f, line.exit, 0.001f);
        assertFalse("the line must stay for a moment", line.done);

        // sliding away
        VolumeHudView.Phase leaving = VolumeHudView.phaseAt(2350);
        assertEquals(1f, leaving.collapse, 0.001f);
        assertTrue("should be sliding at 2350ms", leaving.exit > 0f && leaving.exit < 1f);
        assertFalse(leaving.done);

        // gone
        VolumeHudView.Phase gone = VolumeHudView.phaseAt(2600);
        assertTrue("must finish, otherwise the window leaks", gone.done);
    }

    /** Drawing must survive every point of the animation, not just the rest state. */
    @Test
    public void drawsAtEveryPointOfTheAnimation() {
        VolumeHudView view = new VolumeHudView(RuntimeEnvironment.getApplication(), null);
        view.show(8);
        view.snapSprings();

        for (int t = 0; t <= 2700; t += 100) {
            VolumeHudView.Phase p = VolumeHudView.phaseAt(t);
            view.collapse = p.collapse;
            view.exit = p.exit;
            draw(view);
        }
    }

    /**
     * The original bug: the HUD never appeared because nothing fired on a volume
     * change. This drives the real AudioManager and asserts the watcher reacts
     * even when no broadcast or Settings write happens (the poll fallback).
     */
    @Test
    public void volumeWatcherDetectsChangesWithoutBroadcasts() {
        Context app = RuntimeEnvironment.getApplication();
        AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
        assertNotNull(am);

        int max = Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        am.setStreamVolume(AudioManager.STREAM_MUSIC, max, 0);

        List<Integer> seen = new ArrayList<>();
        VolumeWatcher watcher = new VolumeWatcher(app, seen::add);
        watcher.start();

        ShadowLooper.idleMainLooper(400, TimeUnit.MILLISECONDS);
        assertTrue("starting the watcher must not pop the HUD", seen.isEmpty());

        int target = Math.max(1, max / 3);
        am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);

        ShadowLooper.idleMainLooper(400, TimeUnit.MILLISECONDS);

        assertFalse("a volume change must reach the HUD", seen.isEmpty());
        int expected = Math.round(target * 16f / max);
        assertEquals(expected, (int) seen.get(seen.size() - 1));

        watcher.stop();
    }

    /** A second identical change must not re-fire (the watcher de-duplicates). */
    @Test
    public void repeatedReadsOfTheSameVolumeDoNotRefire() {
        Context app = RuntimeEnvironment.getApplication();
        AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);

        int max = Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);

        List<Integer> seen = new ArrayList<>();
        VolumeWatcher watcher = new VolumeWatcher(app, seen::add);
        watcher.start();

        int target = Math.max(1, max / 2);
        am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
        ShadowLooper.idleMainLooper(600, TimeUnit.MILLISECONDS);

        int afterFirst = seen.size();
        assertTrue(afterFirst >= 1);

        // nothing changes, but the poll keeps running
        ShadowLooper.idleMainLooper(900, TimeUnit.MILLISECONDS);
        assertEquals("polling an unchanged volume must stay silent", afterFirst, seen.size());

        watcher.stop();
    }

    /** The capsule must stay proportionate and fit on screen in landscape. */
    @Test
    @Config(qualifiers = "w844dp-h390dp-land")
    public void hudFitsAndStaysProportionateInLandscape() {
        Context app = RuntimeEnvironment.getApplication();
        VolumeHudView view = new VolumeHudView(app, null);
        view.measure(
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));

        float density = app.getResources().getDisplayMetrics().density;
        int screenH = app.getResources().getDisplayMetrics().heightPixels;
        float pad = 6f * density;

        float capsuleH = view.getMeasuredHeight() - pad * 2f;
        float capsuleW = view.getMeasuredWidth() - pad * 2f;

        assertTrue("capsule must not exceed 40% of the screen height",
                capsuleH <= screenH * 0.40f + 1f);
        assertTrue("capsule must stay a tall capsule, not a blob",
                capsuleH > capsuleW * 1.5f);
    }

    /** Portrait keeps the reference proportions: ~15.5% of the screen width. */
    @Test
    @Config(qualifiers = "w393dp-h852dp-port")
    public void hudUsesReferenceProportionsInPortrait() {
        Context app = RuntimeEnvironment.getApplication();
        VolumeHudView view = new VolumeHudView(app, null);
        view.measure(
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));

        float density = app.getResources().getDisplayMetrics().density;
        int screenW = app.getResources().getDisplayMetrics().widthPixels;
        float capsuleW = view.getMeasuredWidth() - 12f * density;

        assertTrue("width should be ~15.5% of the screen", capsuleW / screenW > 0.13f
                && capsuleW / screenW < 0.18f);
    }

    private static void draw(View view) {
        view.measure(
                View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.AT_MOST));
        view.layout(0, 0, view.getMeasuredWidth(), view.getMeasuredHeight());

        Bitmap bitmap = Bitmap.createBitmap(
                Math.max(1, view.getMeasuredWidth()),
                Math.max(1, view.getMeasuredHeight()),
                Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(bitmap));
    }
}
