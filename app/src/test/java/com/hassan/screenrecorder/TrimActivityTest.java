package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.net.Uri;
import android.os.Looper;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowAccessibilityManager;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class TrimActivityTest {
    private static void collect(View v, List<TextView> out) {
        if (v instanceof TextView) out.add((TextView) v);
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i), out);
        }
    }

    private static Button btn(Activity a, String text) {
        List<TextView> all = new ArrayList<>();
        collect(a.getWindow().getDecorView(), all);
        for (TextView t : all) if (t instanceof Button && String.valueOf(t.getText()).contains(text)) return (Button) t;
        throw new AssertionError("no button " + text);
    }

    private static String statusText(Activity a) {
        List<TextView> all = new ArrayList<>();
        collect(a.getWindow().getDecorView(), all);
        StringBuilder sb = new StringBuilder();
        for (TextView t : all) if (!(t instanceof Button) && !(t instanceof EditText)) sb.append(t.getText()).append('\n');
        return sb.toString();
    }

    private static EditText edit(Activity a) {
        List<TextView> all = new ArrayList<>();
        collect(a.getWindow().getDecorView(), all);
        for (TextView t : all) if (t instanceof EditText) return (EditText) t;
        throw new AssertionError("no edit");
    }

    private static void render(Activity a, String name) throws Exception {
        View root = a.getWindow().getDecorView();
        root.measure(View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.AT_MOST));
        int h = Math.max(1, root.getMeasuredHeight());
        root.layout(0, 0, 720, h);
        Bitmap bmp = Bitmap.createBitmap(720, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(0xFFFFFFFF);
        root.draw(c);
        File out = new File("build/outputs/ui"); out.mkdirs();
        try (FileOutputStream f = new FileOutputStream(new File(out, name))) { bmp.compress(Bitmap.CompressFormat.PNG, 100, f); }
    }

    private static Activity open(File f, long durMs) {
        OpState.resetForTest();
        Intent i = new Intent(androidx_ctx(), TrimActivity.class)
                .putExtra(TrimActivity.EXTRA_URI, Uri.fromFile(f).toString())
                .putExtra(TrimActivity.EXTRA_DURATION_MS, durMs)
                .putExtra(TrimActivity.EXTRA_LABEL, "تسجيل تجريبي");
        return Robolectric.buildActivity(TrimActivity.class, i).setup().get();
    }

    private static Context androidx_ctx() { return org.robolectric.RuntimeEnvironment.getApplication(); }

    private static File sample() throws Exception {
        File f = new File(Files.createTempDirectory("trimtest").toFile(), "orig.mp4");
        Files.write(f.toPath(), new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10});
        f.deleteOnExit();
        return f;
    }

    @Test public void rendersInputPreviewErrorAndFailedResultStates() throws Exception {
        File f = sample();
        byte[] before = Files.readAllBytes(f.toPath());
        Activity a = open(f, 180_000);
        render(a, "trim-1-input-0.3.7.png");
        assertTrue(statusText(a).contains("مدة التسجيل 3:00"));

        // bad range: spoken reason, no preview pending
        edit(a).setText("احذف من 2:00 إلى 1:00");
        btn(a, "اسمع المعاينة").performClick();
        assertTrue(statusText(a), statusText(a).contains("وقت النهاية لازم يكون بعد"));
        render(a, "trim-2-error-0.3.7.png");

        // confirm without a preview does nothing destructive and asks for the preview first
        btn(a, "تأكيد").performClick();
        assertTrue(statusText(a).contains("اسمع المعاينة أولًا"));
        assertFalse(OpState.busy());

        // good range: read-back says delete-middle, original stays
        edit(a).setText("احذف من 1:00 إلى 1:30");
        btn(a, "اسمع المعاينة").performClick();
        String rb = statusText(a);
        assertTrue(rb, rb.contains("سيُحذف من 1:00 إلى 1:30"));
        assertTrue(rb, rb.contains("مدة النسخة الجديدة 2:30 من 3:00"));
        assertTrue(rb.contains("يبقى الأصل دون تغيير"));
        render(a, "trim-3-preview-0.3.7.png");

        // editing the text after the preview invalidates it
        edit(a).setText("احذف من 1:00 إلى 1:40");
        btn(a, "تأكيد").performClick();
        assertTrue(statusText(a).contains("اسمع المعاينة أولًا"));
        assertFalse(OpState.busy());

        // keep mode read-back
        edit(a).setText("احتفظ من 0:10 إلى 0:40");
        btn(a, "اسمع المعاينة").performClick();
        assertTrue(statusText(a), statusText(a).contains("سيُحتفظ بالمدى من 0:10 إلى 0:40 فقط"));
        assertTrue(statusText(a).contains("مدة النسخة الجديدة 0:30 من 3:00"));

        // cancel path: leaving the screen does nothing to the file
        btn(a, "رجوع").performClick();
        assertArrayEquals(before, Files.readAllBytes(f.toPath()));
    }

    @Test public void failedTrimLeavesOriginalIntactAndCreatesNothing() throws Exception {
        File f = sample();
        byte[] before = Files.readAllBytes(f.toPath());
        File dir = f.getParentFile();
        int filesBefore = dir.list().length;
        Activity a = open(f, 180_000);
        edit(a).setText("احذف من 1:00 إلى 1:30");
        btn(a, "اسمع المعاينة").performClick();
        btn(a, "تأكيد").performClick();
        long end = System.currentTimeMillis() + 20_000;
        while (OpState.busy() && System.currentTimeMillis() < end) { Thread.sleep(50); shadowOf(Looper.getMainLooper()).idle(); }
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse("trim must finish", OpState.busy());
        String result = OpState.last();
        assertFalse(result, result.contains("تم إنشاء نسخة"));
        assertTrue(result, result.matches(".*[\\u0600-\\u06FF].*") && !result.contains("java."));
        assertArrayEquals(before, Files.readAllBytes(f.toPath()));
        assertEquals(filesBefore, dir.list().length);
        render(a, "trim-4-failed-result-0.3.7.png");
    }

    @Test public void countdownIsSpokenThroughAccessibilityWhenEnabledAndCancelsCleanly() throws Exception {
        android.app.Service s = Robolectric.buildService(RecorderService.class).create().get();
        RecorderService svc = (RecorderService) s;
        RecorderService.listener = null;
        AccessibilityManager am = (AccessibilityManager) svc.getSystemService(Context.ACCESSIBILITY_SERVICE);
        ShadowAccessibilityManager sam = shadowOf(am);
        sam.setEnabled(true);
        Thread t = new Thread(() -> svc.runCountdown(2));
        t.start();
        t.join(10_000);
        shadowOf(Looper.getMainLooper()).idle();
        List<String> said = new ArrayList<>();
        for (AccessibilityEvent e : sam.getSentAccessibilityEvents()) {
            assertEquals(AccessibilityEvent.TYPE_ANNOUNCEMENT, e.getEventType());
            said.add(String.valueOf(e.getText().get(0)));
        }
        assertEquals(java.util.Arrays.asList("يبدأ التسجيل بعد 2 ثوانٍ", "2", "1"), said);
        assertFalse(RecorderService.counting);

        // screen reader off: no announcements, still counts
        int sentBefore = sam.getSentAccessibilityEvents().size();
        sam.setEnabled(false);
        Thread t2 = new Thread(() -> svc.runCountdown(1));
        t2.start(); t2.join(10_000);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(sentBefore, sam.getSentAccessibilityEvents().size());
        RecorderService.sessionActive = false;   // runCountdown marks a session; do not leak it into other tests
        OpState.resetForTest();
    }
}
