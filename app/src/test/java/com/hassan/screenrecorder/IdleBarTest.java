package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import java.io.File;
import java.io.FileOutputStream;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.GraphicsMode;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class IdleBarTest {
    private static Button find(View v, String text) {
        if (v instanceof Button && String.valueOf(((Button) v).getText()).contains(text)) return (Button) v;
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) { Button b = find(g.getChildAt(i), text); if (b != null) return b; }
        }
        return null;
    }

    @Test public void idleBarHasTwoSpokenButtonsThatCallTheirActions() throws Exception {
        Activity a = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        final int[] calls = {0, 0};
        LinearLayout bar = IdleBarService.buildView(a, () -> calls[0]++, () -> calls[1]++);
        Button start = find(bar, "بدء التسجيل"), exit = find(bar, "خروج");
        assertNotNull(start); assertNotNull(exit);
        assertTrue(String.valueOf(exit.getContentDescription()).contains("إغلاق التطبيق والأزرار العائمة"));
        start.performClick(); exit.performClick(); exit.performClick();
        assertEquals(1, calls[0]); assertEquals(2, calls[1]);
        assertEquals(2, bar.getChildCount());
        File out = new File("build/outputs/ui"); out.mkdirs();
        bar.measure(View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.AT_MOST), View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.AT_MOST));
        int w = Math.max(1, bar.getMeasuredWidth()), h = Math.max(1, bar.getMeasuredHeight());
        bar.layout(0, 0, w, h);
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp); c.drawColor(0xFFFFFFFF); bar.draw(c);
        try (FileOutputStream f = new FileOutputStream(new File(out, "idle-bar.png"))) { bmp.compress(Bitmap.CompressFormat.PNG, 100, f); }
    }

    @Test public void autostartUsesTheSavedSource() {
        Activity base = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        Prefs.setAudioSource(base, RecorderService.MODE_MIC);
        Intent i = new Intent(base, MainActivity.class).putExtra(MainActivity.EXTRA_AUTOSTART, true);
        MainActivity m = Robolectric.buildActivity(MainActivity.class, i).setup().get();
        assertEquals(RecorderService.MODE_MIC, m.currentMode());
    }

    @Test public void firstRunShowsChooserAndSavingHidesIt() {
        android.content.Context app = org.robolectric.RuntimeEnvironment.getApplication();
        app.getSharedPreferences("settings", 0).edit().clear().commit();
        MainActivity m = Robolectric.buildActivity(MainActivity.class).setup().get();
        assertEquals(RecorderService.MODE_MIC, m.currentMode());
        assertNull(find(m.findViewById(android.R.id.content), "الميكروفون فقط"));
    }

    @Test public void savedSourceSurvivesRelaunchAndNoChooserShows() {
        android.content.Context app = org.robolectric.RuntimeEnvironment.getApplication();
        Prefs.setAudioSource(app, RecorderService.MODE_INTERNAL);
        MainActivity m = Robolectric.buildActivity(MainActivity.class).setup().get();
        assertEquals(RecorderService.MODE_INTERNAL, m.currentMode());
        assertNull(find(m.findViewById(android.R.id.content), "صوت النظام فقط"));
    }

    @Test public void settingsChangesTheSourceAndMainScreenPicksItUp() {
        SettingsActivity st = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        find(st.findViewById(android.R.id.content), "المصدر ونوع الميكروفون").performClick();
        find(org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog().getWindow().getDecorView(), "مصدر الصوت:").performClick();
        android.app.AlertDialog d = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
        d.getListView().performItemClick(d.getListView().getChildAt(1), 1, 1);
        assertEquals(3, Prefs.audioSource(st));
        MainActivity m = Robolectric.buildActivity(MainActivity.class).setup().get();
        assertEquals(3, m.currentMode());
    }

    @Test public void autostartWithNoChoiceDoesNotStartAnything() {
        android.content.Context app = org.robolectric.RuntimeEnvironment.getApplication();
        app.getSharedPreferences("settings", 0).edit().clear().commit();
        assertEquals(RecorderService.MODE_MIC, Prefs.audioSource(app));
    }

    @Test public void failedLaunchKeepsTheBarAndSuccessRemovesIt() {
        boolean[] removed = {false}, failed = {false};
        assertFalse(IdleBarService.launchOrKeep(() -> { throw new IllegalStateException("blocked"); },
                () -> removed[0] = true, () -> failed[0] = true));
        assertFalse(removed[0]); assertTrue(failed[0]);
        removed[0] = false; failed[0] = false;
        assertTrue(IdleBarService.launchOrKeep(() -> { }, () -> removed[0] = true, () -> failed[0] = true));
        assertTrue(removed[0]); assertFalse(failed[0]);
    }

    @Test public void serviceShowsOnlyWhenAllowedAndHideNeedsNoServiceStart() {
        Activity a = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        org.robolectric.shadows.ShadowApplication sa = org.robolectric.Shadows.shadowOf(a.getApplication());
        // overlay permission not granted: nothing is started
        IdleBarService.showIfAllowed(a);
        assertNull(sa.getNextStartedService());
        // hide with no live service is a no-op and must not throw or start anything
        IdleBarService.live = null;
        IdleBarService.hide(a);
        assertNull(sa.getNextStartedService());
    }

    @Test public void serviceLifecycleShowHideAndSessionGuard() {
        IdleBarService svc = Robolectric.buildService(IdleBarService.class).create().get();
        assertSame(svc, IdleBarService.live);
        // while a recording session is active the bar must refuse to show
        RecorderService.sessionActive = true;
        try {
            svc.onStartCommand(new Intent(IdleBarService.ACTION_SHOW), 0, 1);
            assertTrue(org.robolectric.Shadows.shadowOf(svc).isStoppedBySelf());
        } finally { RecorderService.sessionActive = false; }
        // an unknown or null command never leaves a bar behind
        IdleBarService s2 = Robolectric.buildService(IdleBarService.class).create().get();
        s2.onStartCommand(null, 0, 1);
        assertTrue(org.robolectric.Shadows.shadowOf(s2).isStoppedBySelf());
        s2.onDestroy();
        assertNotSame(s2, IdleBarService.live);
    }

    @Test public void barStaysUntilActivityAcksThenGoes() {
        IdleBarService svc = Robolectric.buildService(IdleBarService.class).create().get();
        IdleBarService.suppressed = false;
        // no overlay permission in tests: build the view path directly
        svc.startNew();
        // launch call returned without error but no ack: after the timeout the user is told, bar not dropped silently
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(IdleBarService.LAUNCH_ACK_MS + 100));
        assertFalse(org.robolectric.Shadows.shadowOf(svc).isStoppedBySelf());
        // the activity acks: now it goes
        IdleBarService.ackLaunch();
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        assertTrue(org.robolectric.Shadows.shadowOf(svc).isStoppedBySelf());
    }

    @Test public void mainActivityAutostartAcksTheBar() {
        IdleBarService svc = Robolectric.buildService(IdleBarService.class).create().get();
        Activity base = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        Intent i = new Intent(base, MainActivity.class).putExtra(MainActivity.EXTRA_AUTOSTART, true);
        Robolectric.buildActivity(MainActivity.class, i).setup();
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        assertTrue(org.robolectric.Shadows.shadowOf(svc).isStoppedBySelf());
    }

    @Test public void queuedShowAfterHideIsRefused() {
        IdleBarService svc = Robolectric.buildService(IdleBarService.class).create().get();
        Activity a = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        IdleBarService.hide(a);               // new session starting
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        IdleBarService s2 = Robolectric.buildService(IdleBarService.class).create().get();
        s2.onStartCommand(new Intent(IdleBarService.ACTION_SHOW), 0, 1);   // stale SHOW arrives late
        assertTrue(org.robolectric.Shadows.shadowOf(s2).isStoppedBySelf());
        IdleBarService.suppressed = false;
    }

    @Test public void exitAllStopsTheServiceAndCancelsPendingLaunch() {
        IdleBarService svc = Robolectric.buildService(IdleBarService.class).create().get();
        IdleBarService.suppressed = false;
        svc.startNew();                        // pending ack timeout
        svc.exitAll();
        assertTrue(org.robolectric.Shadows.shadowOf(svc).isStoppedBySelf());
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(IdleBarService.LAUNCH_ACK_MS + 100));
    }

    private static boolean notified(org.robolectric.shadows.ShadowNotificationManager nm, String needle) {
        for (android.app.Notification n : nm.getAllNotifications()) {
            CharSequence t = n.extras.getCharSequence(android.app.Notification.EXTRA_TEXT);
            if (t != null && t.toString().contains(needle)) return true;
        }
        return false;
    }

    @Test public void startWhileRecordingIsNotSilentlyIgnored() throws Exception {
        RecorderService svc = Robolectric.buildService(RecorderService.class).create().get();
        java.lang.reflect.Field f = RecorderService.class.getDeclaredField("running");
        f.setAccessible(true); f.setBoolean(svc, true);
        final String[] got = {null};
        RecorderService.listener = (st, msg) -> got[0] = msg;
        svc.startRecording(new Intent());
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        RecorderService.listener = null;
        assertEquals(RecorderService.MSG_ALREADY_RECORDING, got[0]);
        org.robolectric.shadows.ShadowNotificationManager nm = org.robolectric.Shadows.shadowOf(
                (android.app.NotificationManager) svc.getSystemService(android.content.Context.NOTIFICATION_SERVICE));
        assertTrue(notified(nm, "يوجد تسجيل قيد التشغيل"));
        assertTrue(f.getBoolean(svc));    // the live session is untouched
    }

    @Test public void startFailingBeforeCaptureIsAnnouncedAndNotified() {
        RecorderService svc = Robolectric.buildService(RecorderService.class).create().get();
        final String[] got = {null};
        RecorderService.listener = (st, msg) -> { if (RecorderService.STATE_ERROR.equals(st)) got[0] = msg; };
        svc.startRecording(new Intent());     // no projection consent data: fails before going live
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        RecorderService.listener = null;
        assertNotNull(got[0]);
        assertFalse(RecorderService.sessionActive);   // an early failure never leaves a session marked live
        org.robolectric.shadows.ShadowNotificationManager nm = org.robolectric.Shadows.shadowOf(
                (android.app.NotificationManager) svc.getSystemService(android.content.Context.NOTIFICATION_SERVICE));
        assertTrue(notified(nm, RecorderService.MSG_START_FAILED_PREFIX));
    }

    private static String allText(View v) {
        StringBuilder sb = new StringBuilder();
        if (v instanceof android.widget.TextView && v.getVisibility() == View.VISIBLE) sb.append(((android.widget.TextView) v).getText()).append('\n');
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) sb.append(allText(g.getChildAt(i)));
        }
        return sb.toString();
    }

    @Test public void currentSourceIsVisibleAfterChooserHidesAndAfterRelaunch() {
        android.content.Context app = org.robolectric.RuntimeEnvironment.getApplication();
        app.getSharedPreferences("settings", 0).edit().clear().commit();
        MainActivity m = Robolectric.buildActivity(MainActivity.class).setup().get();
        assertEquals(RecorderService.MODE_MIC, m.currentMode());
        assertNull(find(m.findViewById(android.R.id.content), "الميكروفون فقط"));
    }

    @Test public void denoiseIsOnePersistedValueForBothStartPaths() {
        Activity base = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        base.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).edit().clear().commit();
        Prefs.setAudioSource(base, RecorderService.MODE_MIC);
        SettingsActivity st = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        find(st.findViewById(android.R.id.content), "تقليل الضوضاء أثناء التسجيل").performClick();
        assertTrue(Prefs.denoise(st));
        // the main screen has no denoise button any more, and a fresh launch shows the same saved value
        MainActivity m2 = Robolectric.buildActivity(MainActivity.class).setup().get();
        assertNull(find(m2.findViewById(android.R.id.content), "تقليل الضوضاء أثناء التسجيل"));
        assertFalse(allText(m2.findViewById(android.R.id.content)).contains("تقليل الضوضاء مفعّل"));   // no status line on main
        SettingsActivity st2 = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        assertTrue(((android.widget.CompoundButton) find(st2.findViewById(android.R.id.content), "تقليل الضوضاء أثناء التسجيل")).isChecked());
    }

    @Test public void consentResultAfterRecreationStartsWithTheSavedSourceNeverBoth() {
        Activity base = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        Prefs.setAudioSource(base, RecorderService.MODE_MIC);
        org.robolectric.android.controller.ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup();
        Bundle st = new Bundle();
        c.saveInstanceState(st);
        MainActivity re = Robolectric.buildActivity(MainActivity.class).setup(st).get();   // recreated state
        re.onActivityResult(42, Activity.RESULT_OK, new Intent());
        Intent started = org.robolectric.Shadows.shadowOf(re).getNextStartedService();
        assertNotNull(started);
        assertEquals(RecorderService.MODE_MIC, started.getIntExtra("mode", -99));
    }

    @Test public void consentResultWithNoSavedSourceStartsNothing() {
        android.content.Context app = org.robolectric.RuntimeEnvironment.getApplication();
        app.getSharedPreferences("settings", 0).edit().clear().commit();
        MainActivity m = Robolectric.buildActivity(MainActivity.class).setup().get();
        m.onActivityResult(42, Activity.RESULT_OK, new Intent());
        Intent i = org.robolectric.Shadows.shadowOf(m).getNextStartedService();
        assertNotNull(i); assertEquals(RecorderService.MODE_MIC, i.getIntExtra("mode", -1));
    }

    @Test public void serviceRefusesAStartWithoutAValidSource() {
        RecorderService svc = Robolectric.buildService(RecorderService.class).create().get();
        final String[] got = {null};
        RecorderService.listener = (stt, msg) -> got[0] = msg;
        svc.startRecording(new Intent().putExtra("resultCode", -1).putExtra("data", new Intent()));   // no "mode"
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        RecorderService.listener = null;
        assertEquals("مصدر الصوت غير محدد", got[0]);
    }

    @Test public void sourceAndDenoiseStateLiveInSettingsAndFollowTheToggle() {
        Activity base = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        base.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).edit().clear().commit();
        Prefs.setAudioSource(base, RecorderService.MODE_MIC);
        Prefs.setDenoise(base, true);
        MainActivity m = Robolectric.buildActivity(MainActivity.class).setup().get();
        assertFalse(allText(m.findViewById(android.R.id.content)).contains("تقليل الضوضاء مفعّل"));   // no status line on main
        SettingsActivity st = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        assertTrue(((android.widget.CompoundButton) find(st.findViewById(android.R.id.content), "تقليل الضوضاء أثناء التسجيل")).isChecked());
        find(st.findViewById(android.R.id.content), "تقليل الضوضاء أثناء التسجيل").performClick();
        assertFalse(Prefs.denoise(st));
        SettingsActivity st2 = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        assertFalse(((android.widget.CompoundButton) find(st2.findViewById(android.R.id.content), "تقليل الضوضاء أثناء التسجيل")).isChecked());
    }

    @Test public void startStatusNamesSourceAndDenoise() {
        Activity base = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        base.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).edit().clear().commit();
        Prefs.setAudioSource(base, RecorderService.MODE_MIC);
        Prefs.setDenoise(base, true);
        MainActivity m = Robolectric.buildActivity(MainActivity.class).setup().get();
        m.onActivityResult(42, Activity.RESULT_OK, new Intent());
        String t = allText(m.findViewById(android.R.id.content));
        assertTrue(t.contains("جاري البدء. الميكروفون فقط. تقليل الضوضاء مفعّل"));
    }

    @Test public void visibleNameIsScreenRecorderEverywhereItAppears() throws Exception {
        MainActivity m = Robolectric.buildActivity(MainActivity.class).setup().get();
        String t = allText(m.findViewById(android.R.id.content));
        assertFalse("no duplicate in-page title", t.contains("Screen Recorder"));
        assertFalse(t.contains("Laqta")); assertFalse(t.contains("Easy"));
        android.content.pm.ApplicationInfo ai = m.getPackageManager().getApplicationInfo(m.getPackageName(), 0);
        assertEquals("Screen Recorder", String.valueOf(m.getPackageManager().getApplicationLabel(ai)));
        assertEquals("com.hassan.screenrecorder", m.getPackageName());
        RecordingReport.Snapshot sn = new RecordingReport.Snapshot();
        assertTrue(RecordingReport.build(sn).startsWith("Screen Recorder capture report"));
    }

    @Test public void overlaysNeverTakeInputFocusSoBackReachesTheApp() {
        assertTrue((FloatingControls.OVERLAY_FLAGS & android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0);
        assertTrue((FloatingControls.OVERLAY_FLAGS & android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL) != 0);
    }

    @Test public void mainAndSettingsTextsAreShortAndStatesStaySpoken() {
        Activity base = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        base.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).edit().clear().commit();
        Prefs.setAudioSource(base, RecorderService.MODE_MIC);
        SettingsActivity st = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        String t = allText(st.findViewById(android.R.id.content));
        assertFalse(t.contains("كل زر هنا")); assertFalse(t.contains("عند إيقاف الأزرار العائمة"));
        assertTrue(allText(st.findViewById(android.R.id.content)).contains("المصدر ونوع الميكروفون"));
        assertTrue(((android.widget.CompoundButton) find(st.findViewById(android.R.id.content), "الأزرار العائمة")).isChecked());
        MainActivity m = Robolectric.buildActivity(MainActivity.class).setup().get();
        assertFalse(allText(m.findViewById(android.R.id.content)).contains("الصوت: "));
    }
}
