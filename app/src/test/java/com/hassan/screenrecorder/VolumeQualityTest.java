package com.hassan.screenrecorder;

import static org.junit.Assert.*;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

@RunWith(RobolectricTestRunner.class)
public class VolumeQualityTest {
    @Test public void gainScalesAndClampsWithoutWrap() {
        short[] in = {1000, -1000, 30000, -30000, 0};
        short[] up = AudioMix.applyGain(in, 150);
        assertEquals(1500, up[0]);
        assertEquals(-1500, up[1]);
        assertEquals(32767, up[2]);
        assertEquals(-32768, up[3]);
        assertEquals(0, up[4]);
        short[] down = AudioMix.applyGain(in, 50);
        assertEquals(500, down[0]);
        assertEquals(15000, down[2]);
        assertSame(in, AudioMix.applyGain(in, 100));   // default level: untouched, no copy
        assertEquals(in[2], in[2]);
        assertEquals(30000, in[2]);   // input never modified
    }

    @Test public void volumeDefaultsStepsAndBadValues() {
        android.content.Context app = RuntimeEnvironment.getApplication();
        app.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).edit().clear().commit();
        assertEquals(100, Prefs.internalVolume(app));
        assertEquals(100, Prefs.micVolume(app));
        Prefs.setInternalVolume(app, 150);
        assertEquals(150, Prefs.internalVolume(app));
        Prefs.setMicVolume(app, 9999);   // out of range: back to the default
        assertEquals(100, Prefs.micVolume(app));
        assertEquals(125, Prefs.clampVolume(120));
    }

    @Test public void qualityDefaultKeepsThePreviousFixedVideoSettings() {
        android.content.Context app = RuntimeEnvironment.getApplication();
        app.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).edit().clear().commit();
        int q = Prefs.videoQuality(app);
        assertEquals(1, q);
        assertEquals(720, Prefs.videoWidth(q));
        assertEquals(6_000_000, Prefs.videoBitrate(q));
        assertEquals(480, Prefs.videoWidth(0));
        assertEquals(3_000_000, Prefs.videoBitrate(0));
        assertEquals(10_000_000, Prefs.videoBitrate(2));
        Prefs.setVideoQuality(app, 7);
        assertEquals(1, Prefs.videoQuality(app));
        assertEquals(0, 480 % 16);
        assertEquals(0, 720 % 16);
    }

    private static Button find(Activity a, String start) {
        java.util.ArrayDeque<View> q = new java.util.ArrayDeque<>();
        q.add(a.findViewById(android.R.id.content));
        while (!q.isEmpty()) {
            View v = q.poll();
            if (v instanceof Button && ((Button) v).getText().toString().startsWith(start)) return (Button) v;
            if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) q.add(((ViewGroup) v).getChildAt(i));
        }
        return null;
    }

    private static Button findIn(View v, String prefix) {
        if (v instanceof Button && ((Button)v).getText().toString().startsWith(prefix)) return (Button)v;
        if (v instanceof ViewGroup) for (int i=0;i<((ViewGroup)v).getChildCount();i++) {
            Button b = findIn(((ViewGroup)v).getChildAt(i), prefix); if (b != null) return b;
        }
        return null;
    }
    @Test public void settingsStepsVolumeBetweenLimitsAndSpeaksIt() {
        android.content.Context app = RuntimeEnvironment.getApplication();
        app.getSharedPreferences("settings", 0).edit().clear().commit();
        SettingsActivity s = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        find(s, "مستوى الصوت").performClick();
        android.app.AlertDialog d = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
        ViewGroup root = (ViewGroup)d.getWindow().getDecorView();
        Button up = findIn(root, "رفع صوت النظام");
        assertNotNull(up);
        up.performClick(); assertEquals(125, Prefs.internalVolume(app));
        for (int i=0;i<10;i++) up.performClick();
        assertEquals(200, Prefs.internalVolume(app));
        for (int i=0;i<10;i++) findIn(root, "خفض الميكروفون").performClick();
        assertEquals(50, Prefs.micVolume(app));
        d.dismiss(); find(s, "جودة الفيديو:").performClick();
        d = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
        d.getListView().performItemClick(d.getListView().getChildAt(0), 0, 0);
        assertEquals(0, Prefs.videoQuality(app));
    }
}
