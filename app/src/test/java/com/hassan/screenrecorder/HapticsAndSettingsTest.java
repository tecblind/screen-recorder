package com.hassan.screenrecorder;

import static org.junit.Assert.*;

import android.content.Context;
import android.view.View;
import android.widget.TextView;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

@RunWith(RobolectricTestRunner.class)
public class HapticsAndSettingsTest {
    private static boolean has(View root, String part) {
        java.util.ArrayDeque<View> q = new java.util.ArrayDeque<>();
        q.add(root);
        while (!q.isEmpty()) {
            View v = q.poll();
            if (v instanceof TextView && String.valueOf(((TextView) v).getText()).contains(part)) return true;
            if (v.getContentDescription() != null && v.getContentDescription().toString().contains(part)) return true;
            if (v instanceof android.view.ViewGroup) { android.view.ViewGroup g = (android.view.ViewGroup) v; for (int i = 0; i < g.getChildCount(); i++) q.add(g.getChildAt(i)); }
        }
        return false;
    }

    private static android.widget.CheckBox findCheck(View root, String part) {
        java.util.ArrayDeque<View> q = new java.util.ArrayDeque<>();
        q.add(root);
        while (!q.isEmpty()) {
            View v = q.poll();
            if (v instanceof android.widget.CheckBox && String.valueOf(((TextView) v).getText()).contains(part)) return (android.widget.CheckBox) v;
            if (v instanceof android.view.ViewGroup) { android.view.ViewGroup g = (android.view.ViewGroup) v; for (int i = 0; i < g.getChildCount(); i++) q.add(g.getChildAt(i)); }
        }
        return null;
    }

    @Test public void patternsAreDistinctAndStartIsOneLongBuzz() {
        assertArrayEquals(new long[]{0, 500}, Haptics.pattern(Haptics.START));
        assertEquals(2, Haptics.pattern(Haptics.PAUSE).length);
        assertEquals(4, Haptics.pattern(Haptics.RESUME).length);
        assertEquals(6, Haptics.pattern(Haptics.SAVED).length);
        assertEquals(4, Haptics.pattern(Haptics.PROBLEM).length);
        for (int k = 0; k <= Haptics.PROBLEM; k++) assertEquals(0L, Haptics.pattern(k)[0]);
    }

    @Test public void defaultsAndSwitches() {
        Context app = RuntimeEnvironment.getApplication();
        app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().clear().commit();
        assertTrue(Prefs.haptics(app));
        assertFalse("screen-off stop must be off by default", Prefs.stopOnScreenOff(app));
        assertFalse(Prefs.shakeStop(app));
        assertEquals(100, Prefs.internalVolume(app));
        Prefs.setHaptics(app, false);
        assertFalse(Prefs.haptics(app));
        Prefs.setStopOnScreenOff(app, true);
        assertTrue(Prefs.stopOnScreenOff(app));
    }

    @Test public void pulseNeverThrowsOnOrOff() {
        Context app = RuntimeEnvironment.getApplication();
        app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().clear().commit();
        for (int k = 0; k <= Haptics.PROBLEM; k++) Haptics.pulse(app, k);
        Prefs.setHaptics(app, false);
        for (int k = 0; k <= Haptics.PROBLEM; k++) Haptics.pulse(app, k);
    }

    @Test public void settingsShowsBothNewSwitchesAndToggles() {
        Context app = RuntimeEnvironment.getApplication();
        app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().clear().commit();
        SettingsActivity s = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        View root = s.findViewById(android.R.id.content);
        assertTrue(has(root, "الاهتزاز"));
        assertTrue(has(root, "عند إطفاء الشاشة"));
        android.widget.CheckBox lock = findCheck(root, "عند إطفاء الشاشة");
        assertNotNull(lock);
        assertFalse("default unchanged: unchecked", lock.isChecked());
        assertFalse(Prefs.stopOnScreenOff(app));
        lock.performClick();
        assertTrue(lock.isChecked());
        assertTrue(Prefs.stopOnScreenOff(app));
        lock.performClick();
        assertFalse(lock.isChecked());
        assertFalse(Prefs.stopOnScreenOff(app));
        assertFalse("no state words in label", String.valueOf(lock.getText()).contains("محدد"));
        android.widget.CheckBox hap = findCheck(root, "الاهتزاز");
        assertNotNull(hap);
        assertTrue(hap.isChecked());
        hap.performClick();
        assertFalse(Prefs.haptics(app));
        // existing controls are still there
        assertTrue(has(root, "الأزرار العائمة"));
        assertTrue(has(root, "الإيقاف بهز الهاتف"));
    }

    @Test public void sourceChoiceIsRadioWithNativeStateAndNamedConfirmation() {
        android.content.Context app = org.robolectric.RuntimeEnvironment.getApplication();
        app.getSharedPreferences("settings", 0).edit().clear().commit();
        SettingsActivity st = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        View root = st.findViewById(android.R.id.content);
        find(root, "المصدر ونوع الميكروفون").performClick();
        root = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog().getWindow().getDecorView();
        find(root, "مصدر الصوت: الميكروفون فقط").performClick();
        android.app.AlertDialog d = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
        assertEquals(0, d.getListView().getCheckedItemPosition());
        assertEquals(3, d.getListView().getAdapter().getCount());
        d.getListView().performItemClick(d.getListView().getChildAt(1), 1, 1);
        assertEquals(3, Prefs.audioSource(app));
        assertFalse(d.isShowing());
        assertEquals("تم اختيار الميكروفون فقط. يمكنك تغييره من الإعدادات", MainActivity.sourceChosenMessage(2));
    }

    @Test public void mainScreenOrderStartStopThenSourcesThenSettings() {
        RecorderService.sessionActive = false;
        MainActivity m = Robolectric.buildActivity(MainActivity.class).setup().get();
        View root = m.findViewById(android.R.id.content);
        assertNotNull(find(root, "بدء التسجيل"));
        assertNull(find(root, "إيقاف التسجيل"));
        assertNull(find(root, "الميكروفون فقط"));
        assertNull(find(root, "قناتنا"));
        assertNotNull(find(root, "الإعدادات"));
    }

    private static void collect(View v, java.util.List<String> out) {
        if (v instanceof TextView && !(v instanceof android.widget.EditText)) out.add(String.valueOf(((TextView) v).getText()));
        if (v instanceof android.view.ViewGroup) { android.view.ViewGroup g = (android.view.ViewGroup) v; for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i), out); }
    }

    private static android.widget.Button find(View root, String text) {
        java.util.ArrayDeque<View> q = new java.util.ArrayDeque<>();
        q.add(root);
        while (!q.isEmpty()) {
            View v = q.poll();
            if (v instanceof android.widget.Button && String.valueOf(((TextView) v).getText()).equals(text)) return (android.widget.Button) v;
            if (v instanceof android.view.ViewGroup) { android.view.ViewGroup g = (android.view.ViewGroup) v; for (int i = 0; i < g.getChildCount(); i++) q.add(g.getChildAt(i)); }
        }
        return null;
    }
}
