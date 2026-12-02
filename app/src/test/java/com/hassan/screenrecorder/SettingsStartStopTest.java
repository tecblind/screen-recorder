package com.hassan.screenrecorder;

import static org.junit.Assert.*;

import android.app.Activity;
import android.content.Intent;
import android.view.View;
import android.widget.Button;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.shadows.ShadowActivity;

@RunWith(RobolectricTestRunner.class)
public class SettingsStartStopTest {
    @After public void reset() { RecorderService.sessionActive = false; MainActivity.endInflight(); }
    @org.junit.Before public void clean() { MainActivity.endInflight(); }

    private static Button find(Activity a, String text) {
        java.util.ArrayDeque<View> q = new java.util.ArrayDeque<>();
        q.add(a.findViewById(android.R.id.content));
        while (!q.isEmpty()) {
            View v = q.poll();
            if (v instanceof Button && String.valueOf(((Button) v).getText()).equals(text)) return (Button) v;
            if (v instanceof android.view.ViewGroup) { android.view.ViewGroup g = (android.view.ViewGroup) v; for (int i = 0; i < g.getChildCount(); i++) q.add(g.getChildAt(i)); }
        }
        return null;
    }

    private static SettingsActivity settings(int source) {
        android.content.Context app = RuntimeEnvironment.getApplication();
        app.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).edit().clear().commit();
        if (source >= 0) Prefs.setAudioSource(app, source);
        return Robolectric.buildActivity(SettingsActivity.class).setup().get();
    }

    @Test public void settingsHasNoStartOrStopButtons() {
        SettingsActivity s = settings(RecorderService.MODE_MIC);
        assertNull(find(s, "بدء التسجيل"));
        assertNull(find(s, "إيقاف التسجيل"));
    }

    @Test public void mainStartWhileRecordingNeverLaunchesASecondStart() {
        RecorderService.sessionActive = true;
        MainActivity m = Robolectric.buildActivity(MainActivity.class).setup().get();
        assertNull(find(m, "بدء التسجيل"));
        assertNotNull(find(m, "إيقاف التسجيل"));
        assertNull(Shadows.shadowOf(m).getNextStartedActivity());
    }

    @Test public void mainStopWhileRecordingSendsExactlyOneStopToTheService() {
        android.content.Context app = RuntimeEnvironment.getApplication();
        Prefs.setAudioSource(app, RecorderService.MODE_MIC);
        RecorderService.sessionActive = true;
        MainActivity m = Robolectric.buildActivity(MainActivity.class).setup().get();
        find(m, "إيقاف التسجيل").performClick();
        Intent i = Shadows.shadowOf(m).getNextStartedService();
        assertEquals(RecorderService.ACTION_STOP, i.getAction());
        assertNull(Shadows.shadowOf(m).getNextStartedService());
    }

    @Test public void autostartWhileRecordingSaysSoAndDoesNotBeginAFlow() {
        android.content.Context app = RuntimeEnvironment.getApplication();
        Prefs.setAudioSource(app, RecorderService.MODE_MIC);
        RecorderService.sessionActive = true;
        Intent in = new Intent(app, MainActivity.class).putExtra(MainActivity.EXTRA_AUTOSTART, true);
        MainActivity m = Robolectric.buildActivity(MainActivity.class, in).setup().get();
        assertNull("no capture consent screen, no second start", Shadows.shadowOf(m).getNextStartedActivity());
        assertNull(Shadows.shadowOf(m).getNextStartedService());
    }

    @Test public void mainHasStartAndStopButtonsAndTheyAreGuarded() {
        RecorderService.sessionActive = false;
        MainActivity m = Robolectric.buildActivity(MainActivity.class).setup().get();
        Button toggle = find(m, "بدء التسجيل");
        assertNotNull(toggle); assertNull(find(m, "إيقاف التسجيل"));
        RecorderService.sessionActive = true;
        m.onState(RecorderService.STATE_RECORDING, RecorderService.MSG_STARTED);
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
        assertSame(toggle, find(m, "إيقاف التسجيل"));
        RecorderService.sessionActive = false;
        m.onState(RecorderService.STATE_STOPPED, "تم حفظ التسجيل");
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
        try { if (m.listRefreshThread != null) m.listRefreshThread.join(3000); } catch (InterruptedException ex) { throw new AssertionError(ex); }
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
        assertSame(toggle, find(m, "بدء التسجيل"));
    }

    @Test public void mainListShowsTheSavedRecordingWhenTheSessionEndsWhileItIsInFront() {
        android.content.Context app = RuntimeEnvironment.getApplication();
        Prefs.setAudioSource(app, RecorderService.MODE_MIC);
        MainActivity m = Robolectric.buildActivity(MainActivity.class).setup().get();
        assertTrue(text(m).contains("لا توجد تسجيلات بعد"));
        // the service registers the entry first, then delivers the final state
        RecordingStore.Entry e = new RecordingStore.Entry();
        e.uri = "content://media/external/video/media/777";
        e.name = "تسجيل شاشة";
        e.durationMs = 12000;
        e.createdMs = System.currentTimeMillis();
        e.status = "اختبار";
        RecordingStore.add(app, e);
        m.onState(RecorderService.STATE_STOPPED, "تم حفظ التسجيل");
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
        try { if (m.listRefreshThread != null) m.listRefreshThread.join(3000); } catch (InterruptedException ex) { throw new AssertionError(ex); }
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
        String t = text(m);
        assertFalse(t.contains("لا توجد تسجيلات بعد"));
        assertTrue(t.contains("مشاركة التسجيل"));
    }

    @Test public void finalizationReleasesSessionBeforeUiDelivery() {
        RecorderService.sessionActive = true;
        MainActivity m = Robolectric.buildActivity(MainActivity.class).setup().get();
        Button toggle = find(m, "إيقاف التسجيل");
        RecorderService.finishSessionFlags();
        RecorderService.deliver(RecorderService.STATE_STOPPED, "تم حفظ التسجيل");
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
        assertFalse(RecorderService.sessionActive);
        assertSame(toggle, find(m, "بدء التسجيل"));
    }

    private static String text(Activity a) {
        StringBuilder sb = new StringBuilder();
        java.util.ArrayDeque<View> q = new java.util.ArrayDeque<>();
        q.add(a.findViewById(android.R.id.content));
        while (!q.isEmpty()) {
            View v = q.poll();
            if (v instanceof android.widget.TextView && v.getVisibility() == View.VISIBLE) sb.append(((android.widget.TextView) v).getText()).append('|');
            if (v instanceof android.view.ViewGroup) { android.view.ViewGroup g = (android.view.ViewGroup) v; for (int i = 0; i < g.getChildCount(); i++) q.add(g.getChildAt(i)); }
        }
        return sb.toString();
    }

    @Test public void savedResultReachesSettingsWhileItIsOnScreen() {
        SettingsActivity s = settings(RecorderService.MODE_MIC);
        RecorderService.deliver(RecorderService.STATE_STOPPED, "تم حفظ التسجيل");
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
        assertTrue(text(s).contains("تم حفظ التسجيل"));
    }

    @Test public void errorResultReachesSettingsToo() {
        SettingsActivity s = settings(RecorderService.MODE_MIC);
        RecorderService.deliver(RecorderService.STATE_ERROR, "فشل الحفظ");
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
        assertTrue(text(s).contains("فشل الحفظ"));
    }

    @Test public void resultWithNoScreenIsKeptAndShownOnNextResume() {
        RecorderService.listener = null;
        RecorderService.takePendingOutcome();
        RecorderService.deliver(RecorderService.STATE_STOPPED, "تم حفظ التسجيل");
        android.content.Context app = RuntimeEnvironment.getApplication();
        Prefs.setAudioSource(app, RecorderService.MODE_MIC);
        MainActivity m = Robolectric.buildActivity(MainActivity.class).setup().get();
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
        assertTrue(text(m).contains("تم حفظ التسجيل"));
        assertNull("consumed once", RecorderService.takePendingOutcome());
    }

    @Test public void pendingOutcomeIsShownOnSettingsResumeAndConsumed() {
        RecorderService.listener = null;
        RecorderService.takePendingOutcome();
        RecorderService.deliver(RecorderService.STATE_ERROR, "فشل الحفظ");
        SettingsActivity s = settings(RecorderService.MODE_MIC);
        assertTrue(text(s).contains("فشل الحفظ"));
        assertNull(RecorderService.takePendingOutcome());
    }

    @Test public void secondAutostartBeforeConsentIsBlockedAndReleasedAfterCancel() {
        android.content.Context app = RuntimeEnvironment.getApplication();
        Prefs.setAudioSource(app, RecorderService.MODE_MIC);
        MainActivity.endInflight();
        Prefs.setFloatingControls(app, false);
        Intent in = new Intent(app, MainActivity.class).putExtra(MainActivity.EXTRA_AUTOSTART, true);
        org.robolectric.android.controller.ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class, in).setup();
        MainActivity m = c.get();
        // first start went through to the permission/consent step: in flight
        assertTrue(MainActivity.startInflight());
        ShadowActivity sh = Shadows.shadowOf(m);
        while (sh.getNextStartedActivity() != null) { }
        m.onNewIntent(new Intent(app, MainActivity.class).putExtra(MainActivity.EXTRA_AUTOSTART, true));
        assertNull("no second consent screen", sh.getNextStartedActivity());
        assertTrue(text(m).contains(MainActivity.MSG_START_PENDING));
        // the main Start button refuses as well while the first start is pending
        find(m, "بدء التسجيل").performClick();
        assertNull(sh.getNextStartedActivity());
        // consent cancelled: guard released
        m.onActivityResult(42, Activity.RESULT_CANCELED, null);
        assertFalse(MainActivity.startInflight());
        MainActivity.endInflight();
    }
}
