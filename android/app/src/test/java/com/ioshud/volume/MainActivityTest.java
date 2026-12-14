package com.ioshud.volume;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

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
            assertNotNull(activity.findViewById(R.id.seek));

            View preview = activity.findViewById(R.id.preview);
            assertNotNull("custom view must inflate from XML", preview);
            assertTrue(preview instanceof VolumeHudView);
        }
    }

    @Test
    public void hudDrawsAtEveryVolumeStep() {
        VolumeHudView view = new VolumeHudView(
                org.robolectric.RuntimeEnvironment.getApplication(), null);

        for (int step = 0; step <= 16; step++) {
            view.show(step);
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
}
