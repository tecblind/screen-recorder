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
public class NewScreensRenderTest {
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

    private static Activity open(Class<? extends Activity> c, java.io.File f, long durMs) {
        OpState.resetForTest();
        Intent i = new Intent(org.robolectric.RuntimeEnvironment.getApplication(), c)
                .putExtra("uri", Uri.fromFile(f).toString()).putExtra("dur", durMs).putExtra("label", "تسجيل تجريبي");
        return Robolectric.buildActivity(c, i).setup().get();
    }

    @Test public void speedScreenStates() throws Exception {
        File f = new File(Files.createTempDirectory("sp").toFile(), "o.mp4");
        Files.write(f.toPath(), new byte[]{1, 2, 3});
        Activity a = open(SpeedActivity.class, f, 120_000);
        render(a, "speed-1-input-0.4.0.png");
        edit(a).setText("1.5");
        btn(a, "اسمع المعاينة").performClick();
        String t = statusText(a);
        assertTrue(t, t.contains("×1.5") && t.contains("1:20 من 2:00") && t.contains("طبقة الصوت دون تغيير"));
        render(a, "speed-2-preview-0.4.0.png");
        edit(a).setText("5");
        btn(a, "اسمع المعاينة").performClick();
        assertTrue(statusText(a).contains("من 0.5 إلى 3"));
        edit(a).setText("1.5");
        btn(a, "تأكيد").performClick();                    // text changed after the last preview: no job
        assertFalse(OpState.busy());
        assertTrue(statusText(a).contains("اسمع المعاينة أولًا"));
    }

    @Test public void compressScreenStates() throws Exception {
        File f = new File(Files.createTempDirectory("cp").toFile(), "o.mp4");
        try (java.io.RandomAccessFile r = new java.io.RandomAccessFile(f, "rw")) { r.setLength(30L * 1024 * 1024); }
        Activity a = open(CompressActivity.class, f, 60_000);
        render(a, "compress-1-input-0.4.0.png");
        edit(a).setText("1.5");
        btn(a, "اسمع المعاينة").performClick();
        String t = statusText(a);
        assertTrue(t, t.contains("1.5 ميجابت") && t.contains("30.0 ميجابايت") && t.contains("يُنسخ الصوت دون تغيير"));
        render(a, "compress-2-preview-0.4.0.png");
        edit(a).setText("9");
        btn(a, "اسمع المعاينة").performClick();
        assertTrue(statusText(a), statusText(a).contains("أصغر"));
        assertFalse(OpState.busy());
    }

    @Test public void pictureScreenStates() throws Exception {
        File d = Files.createTempDirectory("pc").toFile();
        File f = new File(d, "o.mp4");
        Files.write(f.toPath(), new byte[]{1, 2, 3});
        File png = new File(d, "p.png");
        Bitmap b = Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888);
        try (FileOutputStream o = new FileOutputStream(png)) { b.compress(Bitmap.CompressFormat.PNG, 100, o); }
        Activity a = open(PictureActivity.class, f, 120_000);
        render(a, "picture-1-input-0.4.2.png");
        btn(a, "تأكيد").performClick();
        assertTrue(statusText(a), statusText(a).contains("اسمع المعاينة أولًا"));
        ((PictureActivity) a).setImage(Uri.fromFile(png));
        btn(a, "اسمع المعاينة").performClick();
        // the dummy file has no video track, so the recording size is unknown: the screen must say so, not guess
        assertTrue(statusText(a), statusText(a).contains("غير معروف"));
        render(a, "picture-2-image-chosen-0.4.2.png");
        assertFalse(OpState.busy());
    }

    @Test public void settingsRender043() throws Exception {
        org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).edit().clear().commit();
        org.robolectric.android.controller.ActivityController<SettingsActivity> ctl = Robolectric.buildActivity(SettingsActivity.class).setup();
        render(ctl.get(), "settings-0.4.3.png");
        ctl.pause().stop().destroy();
    }

    @Test public void mainRender043() throws Exception {
        org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).edit().clear().commit();
        org.robolectric.android.controller.ActivityController<MainActivity> ctl = Robolectric.buildActivity(MainActivity.class).setup();
        render(ctl.get(), "main-0.4.3.png");
        ctl.pause().stop().destroy();
    }
}
