package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;
import android.widget.Button;
import java.io.File;
import java.io.FileOutputStream;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.GraphicsMode;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class CleanupRenderTest {
    private static void render(View root, int w, int h, String name) throws Exception {
        File out = new File("build/outputs/ui"); out.mkdirs();
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.AT_MOST));
        int ht = Math.max(1, Math.min(h, root.getMeasuredHeight()));
        root.layout(0, 0, w, ht);
        Bitmap bmp = Bitmap.createBitmap(w, ht, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp); c.drawColor(0xFFFFFFFF); root.draw(c);
        try (FileOutputStream f = new FileOutputStream(new File(out, name))) { bmp.compress(Bitmap.CompressFormat.PNG, 100, f); }
    }

    private static Button find(View v, String text) {
        if (v instanceof Button && String.valueOf(((Button) v).getText()).contains(text)) return (Button) v;
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) { Button b = find(g.getChildAt(i), text); if (b != null) return b; }
        }
        return null;
    }

    @Test public void settingsAndPickerScreens_render() throws Exception {
        Activity a = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        View root = ((android.view.ViewGroup) a.findViewById(android.R.id.content)).getChildAt(0);
        render(root, 720, 2200, "settings-final.png");
        assertNotNull(find(root, "إزالة الصمت من تسجيل محفوظ"));
        assertNotNull(find(root, "تقليل الضوضاء من تسجيل محفوظ"));
        assertNotNull(find(root, "نقل تسجيل محفوظ إلى السلة"));
        RecordingStore.Entry e = new RecordingStore.Entry();
        e.uri = "content://media/external/video/media/9"; e.name = "x"; e.durationMs = 30_000; e.createdMs = 1_795_622_400_000L;
        RecordingStore.add(a, e);
        android.content.Intent i = new android.content.Intent(a, PickRecordingActivity.class).putExtra("mode", "denoise");
        Activity p = Robolectric.buildActivity(PickRecordingActivity.class, i).setup().get();
        View pr = ((android.view.ViewGroup) p.findViewById(android.R.id.content)).getChildAt(0);
        render(pr, 720, 1000, "pick-denoise.png");
        assertNotNull(find(pr, "المدة 0:30"));
    }

    @Test public void deletePicker_confirmNamesRecordingAndDeletesNothingBeforeConfirm() throws Exception {
        Activity base = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        for (int i = 0; i < 2; i++) {
            RecordingStore.Entry e = new RecordingStore.Entry();
            e.uri = "content://media/external/video/media/" + i; e.name = "x"; e.durationMs = i == 1 ? 11_130_000L : 90_000; e.createdMs = 1_795_622_400_000L + i * 60_000L;
            RecordingStore.add(base, e);
        }
        android.content.Intent in = new android.content.Intent(base, PickRecordingActivity.class).putExtra("mode", "delete");
        Activity a = Robolectric.buildActivity(PickRecordingActivity.class, in).setup().get();
        View root = ((android.view.ViewGroup) a.findViewById(android.R.id.content)).getChildAt(0);
        render(root, 720, 1400, "delete-picker.png");
        Button first = find(root, "المدة 1:30");
        assertNotNull(first);
        first.performClick();
        AlertDialog d = (AlertDialog) org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull(d);
        render(d.getWindow().getDecorView(), 720, 900, "delete-dialog.png");
        String msg = Shadows.shadowOf(d).getMessage().toString();
        assertTrue(msg.contains("1:30"));
        assertEquals(2, RecordingStore.list(a).size());
        d.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        assertEquals(2, RecordingStore.list(a).size());
    }
}
