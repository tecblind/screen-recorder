package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.GraphicsMode;

/** Renders the real activity layouts to PNG with native graphics (real pixels, real text shaping). */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class UiRenderTest {
    private static final File OUT = new File("build/outputs/ui");

    private static void render(View root, int w, int h, String name) throws Exception {
        render(root, w, h, name, true);
    }

    private static void render(View root, int w, int h, String name, boolean fullWidth) throws Exception {
        OUT.mkdirs();
        root.measure(
                View.MeasureSpec.makeMeasureSpec(w, fullWidth ? View.MeasureSpec.EXACTLY : View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.AT_MOST));
        int height = Math.min(h, root.getMeasuredHeight());
        int width = Math.min(w, Math.max(root.getMeasuredWidth(), 1));
        root.layout(0, 0, width, Math.max(height, 1));
        Bitmap bmp = Bitmap.createBitmap(width, Math.max(height, 1), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(0xFFFFFFFF);
        root.draw(c);
        try (FileOutputStream fos = new FileOutputStream(new File(OUT, name))) {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
        }
    }

    private static String allText(View v) {
        StringBuilder sb = new StringBuilder();
        collect(v, sb);
        return sb.toString();
    }

    private static void collect(View v, StringBuilder sb) {
        if (v instanceof TextView) sb.append(((TextView) v).getText()).append('|');
        else if (v.getContentDescription() != null) sb.append(v.getContentDescription()).append('|');
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i), sb);
        }
    }

    @Test
    public void mainActivity_rendersAndHasAllControls() throws Exception {
        RecorderService.sessionActive = false;
        Activity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        View root = ((android.view.ViewGroup) a.findViewById(android.R.id.content)).getChildAt(0);
        render(root, 720, 1280, "main-044.png");
        String text = allText(root);
        assertFalse(text.contains("Screen Recorder"));
        assertFalse(text.contains("مصدر الصوت"));
        assertTrue(text.contains("بدء التسجيل"));
        assertFalse(text.contains("إيقاف التسجيل"));
        assertTrue(text.contains("الإعدادات"));
    }

    @Test
    public void modeSelection_updatesSpokenLabels() throws Exception {
        Activity a = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        findButton(a, "المصدر ونوع الميكروفون").performClick();
        android.app.AlertDialog section = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
        java.util.ArrayDeque<View> todo = new java.util.ArrayDeque<>();todo.add(section.getWindow().getDecorView());
        while (!todo.isEmpty()) { View v=todo.remove();if(v instanceof Button && ((Button)v).getText().toString().startsWith("مصدر الصوت:")){v.performClick();break;}if(v instanceof android.view.ViewGroup){android.view.ViewGroup g=(android.view.ViewGroup)v;for(int k=0;k<g.getChildCount();k++)todo.add(g.getChildAt(k));}}
        android.app.AlertDialog d = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
        render(d.getWindow().getDecorView(), 720, 900, "source-044.png");
        assertEquals(3, d.getListView().getAdapter().getCount());
    }

    @Test
    public void autostartWithoutOverlayPermission_setsArabicStatus() {
        org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().clear().commit();
        Activity a = Robolectric.buildActivity(MainActivity.class, new android.content.Intent().putExtra(MainActivity.EXTRA_AUTOSTART, true)).setup().get();
        assertTrue(allText(a.findViewById(android.R.id.content)).contains("الظهور فوق التطبيقات"));
    }

    @Test
    public void floatingControls_renderCompactWithAccessibleIcons() throws Exception {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        FloatingControls fc = new FloatingControls(a);
        View bar = fc.buildView();
        render(bar, 720, 300, "floating.png", false);
        String text = allText(bar);
        assertTrue(text.contains("إيقاف مؤقت للتسجيل"));
        assertTrue(text.contains("إيقاف التسجيل وحفظه"));
    }

    @Test
    public void mainActivity_afterSourceChosen_rendersWithoutChooser() throws Exception {
        org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putInt("audio_source", 3).commit();
        Activity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        assertNull(findButton(a, "الميكروفون فقط"));
        assertNotNull(findButton(a, "الإعدادات"));
    }

    @Test
    public void settingsActivity_hasFloatingToggle() throws Exception {
        Activity a = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        View root = ((android.view.ViewGroup) a.findViewById(android.R.id.content)).getChildAt(0);
        render(root, 720, 4200, "settings.png");
        String text = allText(root);
        assertTrue(text.contains("الإعدادات"));
        assertTrue(text.contains("الأزرار العائمة"));
        assertTrue(text.contains("محدد"));
    }

    @Test
    public void recordingActivity_rendersAllActions() throws Exception {
        android.content.Intent i = new android.content.Intent(
                org.robolectric.RuntimeEnvironment.getApplication(), RecordingActivity.class);
        i.putExtra("uri", "content://media/external/video/media/1");
        Activity a = Robolectric.buildActivity(RecordingActivity.class, i).setup().get();
        View root = ((android.view.ViewGroup) a.findViewById(android.R.id.content)).getChildAt(0);
        render(root, 720, 1600, "recording.png");
        String text = allText(root);
        assertTrue(text.contains("تشغيل"));
        assertTrue(text.contains("إزالة الصمت"));
        assertTrue(text.contains("تقليل الضوضاء"));
        assertTrue(text.contains("مشاركة"));
        assertTrue(text.contains("حذف"));
    }

    @Test
    public void recordingsList_showsShareButtonPerRecording() throws Exception {
        android.content.Context app = org.robolectric.RuntimeEnvironment.getApplication();
        RecordingStore.Entry e = new RecordingStore.Entry();
        e.uri = "content://media/external/video/media/1";
        e.name = "تسجيل شاشة";
        e.durationMs = 90_000;
        e.createdMs = 1;
        RecordingStore.add(app, e);
        Activity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        View root = ((android.view.ViewGroup) a.findViewById(android.R.id.content)).getChildAt(0);
        render(root, 720, 2200, "main_with_recording.png");
        String text = allText(root);
        assertTrue(text.contains("مشاركة التسجيل"));
        assertTrue(text.contains("1:30"));
        Button share = findButton(a, "مشاركة التسجيل");
        assertNotNull(share);
        // the spoken label names WHICH recording, so identical buttons stay distinguishable
        assertTrue(String.valueOf(share.getContentDescription()).contains("مشاركة التسجيل: "));
        assertTrue(String.valueOf(share.getContentDescription()).contains("تم تسجيل هذا الفيديو"));
        RecordingStore.remove(app, e.uri);
    }

    private static Button findButton(Activity a, String textPrefix) {
        return findButtonIn((android.view.ViewGroup) a.findViewById(android.R.id.content), textPrefix);
    }

    private static Button findButtonIn(android.view.ViewGroup g, String textPrefix) {
        for (int i = 0; i < g.getChildCount(); i++) {
            View v = g.getChildAt(i);
            if (v instanceof Button && String.valueOf(((Button) v).getText()).startsWith(textPrefix)) {
                return (Button) v;
            }
            if (v instanceof android.view.ViewGroup) {
                Button b = findButtonIn((android.view.ViewGroup) v, textPrefix);
                if (b != null) return b;
            }
        }
        return null;
    }

    @Test public void settingsDialogsAndRecordingToggle_render044() throws Exception {
        Activity s = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        findButton(s, "مستوى الصوت").performClick();
        android.app.AlertDialog d = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
        render(d.getWindow().getDecorView(), 720, 1400, "volume-044.png");
        d.dismiss(); findButton(s, "جودة الفيديو:").performClick();
        d = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
        render(d.getWindow().getDecorView(), 720, 900, "quality-044.png"); d.dismiss();
        RecorderService.sessionActive = true;
        MainActivity m = Robolectric.buildActivity(MainActivity.class).setup().get();
        View root = ((android.view.ViewGroup)m.findViewById(android.R.id.content)).getChildAt(0);
        render(root, 720, 1280, "recording-main-044.png");
        assertNotNull(findButton(m, "إيقاف التسجيل"));
        RecorderService.sessionActive = false;
        m.onState(RecorderService.STATE_STOPPED, "تم حفظ التسجيل");
        assertNotNull(findButton(m, "بدء التسجيل"));
        render(root, 720, 1280, "saved-main-044.png");
    }

    @Test
    public void channelButton_opensChannelOnlyOnTap_andSurvivesNoHandler() throws Exception {
        Activity a = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        org.robolectric.shadows.ShadowActivity sa = org.robolectric.Shadows.shadowOf(a);
        assertNull("must not open on launch", sa.getNextStartedActivity());
        findButton(a, "قناتنا على تليجرام").performClick();
        android.content.Intent i = sa.getNextStartedActivity();
        assertEquals(android.content.Intent.ACTION_VIEW, i.getAction());
        assertEquals("https://t.me/tecblind", i.getDataString());
        assertNull(i.getComponent());
    }

    @Test
    public void deleteAllScreen_rendersCountButton() throws Exception {
        android.content.Context app = org.robolectric.RuntimeEnvironment.getApplication();
        RecordingStore.Entry e = new RecordingStore.Entry();
        e.uri = "content://media/external/video/media/888"; e.name = "x"; e.durationMs = 90000; e.createdMs = System.currentTimeMillis();
        RecordingStore.add(app, e);
        android.content.Intent in = new android.content.Intent(app, PickRecordingActivity.class).putExtra(PickRecordingActivity.EXTRA_MODE, "deleteall");
        Activity a = Robolectric.buildActivity(PickRecordingActivity.class, in).setup().get();
        View root = ((android.view.ViewGroup) a.findViewById(android.R.id.content)).getChildAt(0);
        render(root, 720, 700, "delete_all.png");
        assertTrue(allText(root).contains("نقل جميع التسجيلات إلى السلة"));
        RecordingStore.remove(app, e.uri);
    }
}
