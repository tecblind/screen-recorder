package com.hassan.screenrecorder;

import static org.junit.Assert.*;

import android.app.Activity;
import android.content.Intent;
import android.view.View;
import android.widget.Button;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.shadows.ShadowActivity;

@RunWith(RobolectricTestRunner.class)
public class AppStatusReportTest {
    private static AppStatusReport.Info info() {
        AppStatusReport.Info i = new AppStatusReport.Info();
        i.versionCode = 15; i.versionName = "0.3.2-diag"; i.sdk = 35; i.model = "SM-A07";
        i.audioSource = RecorderService.MODE_MIC; i.denoise = true; i.floating = true;
        i.micPermission = true; i.notificationPermission = true; i.overlayPermission = true;
        i.savedRecordings = 3; i.recordingsWithReport = 2; i.recordingsMarkedIncomplete = 1;
        i.reportId = "ab12cd34"; i.createdMs = 1795000000000L;
        return i;
    }

    private static OpLog.Entry e(String op, boolean ok, String why) {
        OpLog.Entry x = new OpLog.Entry(); x.op = op; x.result = ok ? "ok" : "fail"; x.reason = why; return x;
    }

    @Test
    public void reportHasIdTimeVersionDeviceAndSeparatesStateFromObservedResults() {
        String t = AppStatusReport.build(info());
        assertTrue(t.contains("رقم التقرير: ab12cd34"));
        assertTrue(t.contains("وقت الإنشاء: "));
        assertTrue(t.contains("0.3.2-diag (15)"));
        assertTrue(t.contains("SM-A07"));
        assertTrue(t.contains("أولًا: الحالة الآن"));
        assertTrue(t.contains("ثانيًا: نتائج عمليات سجّلها هذا الإصدار فقط"));
        assertTrue(t.indexOf("أولًا") < t.indexOf("ثانيًا"));
        assertTrue(t.contains("مصدر الصوت: الميكروفون فقط"));
        assertTrue(t.contains("تسجيلات في القائمة: 3"));
    }

    @Test
    public void noLogIsNeverShownAsSuccess() {
        String t = AppStatusReport.build(info());   // empty ops
        assertTrue(t.contains("إزالة الصمت من تسجيل محفوظ: لا يوجد سجل (هذا لا يعني النجاح)"));
        assertTrue(t.contains("انتهاء تسجيل: لا يوجد سجل (هذا لا يعني النجاح)"));
        assertFalse(t.contains("انتهى بنجاح"));
    }

    @Test
    public void loggedOutcomesAreCountedWithReasonCodesAndOpenBeginsAreOnlyNoted() {
        AppStatusReport.Info i = info();
        i.ops.add(e(OpLog.REC_BEGIN, true, "")); i.ops.add(e(OpLog.REC_END, true, ""));
        i.ops.add(e(OpLog.REC_BEGIN, true, "")); i.ops.add(e(OpLog.REC_END, false, "audio_problem"));
        i.ops.add(e(OpLog.REC_BEGIN, true, ""));                      // no end: app closed or still running
        i.ops.add(e(OpLog.SILENCE_COPY, false, "IOException"));
        String t = AppStatusReport.build(i);
        assertTrue(t.contains("انتهاء تسجيل: انتهى بنجاح 1، انتهى بخطأ 1، رموز الأخطاء: [audio_problem]"));
        assertTrue(t.contains("بدأت ولا يوجد لها سجل انتهاء: 1"));
        assertTrue(t.contains("لا يُعرف السبب"));
        assertTrue(t.contains("إزالة الصمت من تسجيل محفوظ: انتهى بنجاح 0، انتهى بخطأ 1، رموز الأخطاء: [IOException]"));
        assertTrue(t.contains("تقليل الضوضاء من تسجيل محفوظ: لا يوجد سجل"));
    }

    @Test
    public void writeSampleForReview() throws Exception {
        AppStatusReport.Info i = info();
        i.ops.add(e(OpLog.REC_BEGIN, true, "")); i.ops.add(e(OpLog.REC_END, true, ""));
        i.ops.add(e(OpLog.REC_BEGIN, true, "")); i.ops.add(e(OpLog.REC_END, false, "audio_problem"));
        i.ops.add(e(OpLog.SILENCE_COPY, false, "IOException"));
        java.io.File d = new java.io.File("build/outputs/ui"); d.mkdirs();
        java.nio.file.Files.write(new java.io.File(d, "sample-status-report.txt").toPath(), AppStatusReport.build(i).getBytes("UTF-8"));
    }

    @Test
    public void aRunningRecordingIsNotCountedAsUnfinished() {
        AppStatusReport.Info i = info(); i.recordingNow = true;
        i.ops.add(e(OpLog.REC_BEGIN, true, ""));
        assertTrue(AppStatusReport.build(i).contains("بدأت ولا يوجد لها سجل انتهاء: 0"));
    }

    @Test
    public void qualityStaysUntestedAndNoVerdictWordsAppear() {
        String t = AppStatusReport.build(info());
        assertTrue(t.contains("وضوح الصوت وجودته: غير مختبر"));
        assertTrue(t.contains("تزامن الصوت والصورة: غير مختبر"));
        assertTrue(t.contains("زر الرجوع مع قارئ الشاشة: غير مختبر"));
        assertTrue(t.contains("لا أنها سليمة"));
        assertFalse(t.contains("تعمل بكفاءة عالية"));
    }

    @Test
    public void reportCarriesNoPathsUrisFileNamesOrPersistentDeviceId() {
        String t = AppStatusReport.build(info());
        assertFalse(t.contains("content://"));
        assertFalse(t.contains("/storage"));
        assertFalse(t.contains(".mp4"));
        assertFalse(t.contains("Screen Recorder-"));
    }

    @Test
    public void everyReportGetsANewId() {
        android.content.Context c = RuntimeEnvironment.getApplication();
        assertNotEquals(AppStatusReport.collect(c).reportId, AppStatusReport.collect(c).reportId);
    }

    @Test
    public void opLogIsBoundedStoresNoMessageTextAndSurvivesReadBack() {
        android.content.Context c = RuntimeEnvironment.getApplication();
        c.getSharedPreferences(OpLog.PREF, 0).edit().clear().commit();
        for (int k = 0; k < OpLog.MAX + 15; k++) OpLog.add(c, OpLog.DENOISE_COPY, k % 2 == 0, OpLog.why(new java.io.IOException("/storage/emulated/0/secret.mp4")));
        java.util.List<OpLog.Entry> l = OpLog.read(c);
        assertEquals(OpLog.MAX, l.size());
        String raw = c.getSharedPreferences(OpLog.PREF, 0).getString(OpLog.KEY, "");
        assertFalse(raw.contains("secret"));
        assertFalse(raw.contains("/storage"));
        assertTrue(raw.contains("IOException"));
    }

    @Test
    public void settingsButtonSharesOnlyThroughChooserOnTap() throws Exception {
        Activity a = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        ShadowActivity sa = Shadows.shadowOf(a);
        assertNull("nothing shared on open", sa.getNextStartedActivity());
        Button b = null;
        java.util.ArrayDeque<View> q = new java.util.ArrayDeque<>();
        q.add(a.findViewById(android.R.id.content));
        while (!q.isEmpty()) {
            View v = q.poll();
            if (v instanceof Button && String.valueOf(((Button) v).getText()).startsWith("مشاركة حالة التطبيق")) b = (Button) v;
            if (v instanceof android.view.ViewGroup) {
                android.view.ViewGroup g = (android.view.ViewGroup) v;
                for (int k = 0; k < g.getChildCount(); k++) q.add(g.getChildAt(k));
            }
        }
        assertNotNull(b);
        assertEquals("مشاركة حالة التطبيق: تقرير نصي لمشاركته مع المطوّر فقط", String.valueOf(b.getContentDescription()));
        b.performClick();
        Intent chooser = sa.getNextStartedActivity();
        assertEquals(Intent.ACTION_CHOOSER, chooser.getAction());
        Intent inner = chooser.getParcelableExtra(Intent.EXTRA_INTENT);
        assertEquals(Intent.ACTION_SEND, inner.getAction());
        assertEquals("text/plain", inner.getType());
        assertNull(inner.getParcelableExtra(Intent.EXTRA_STREAM));
        String text = inner.getStringExtra(Intent.EXTRA_TEXT);
        assertTrue(text.contains("رقم التقرير: "));
        assertTrue(text.contains("غير مختبر"));
    }

    @Test
    public void concurrentLoggingKeepsEveryEntryUpToTheBound() throws Exception {
        android.content.Context c = RuntimeEnvironment.getApplication();
        c.getSharedPreferences(OpLog.PREF, 0).edit().clear().commit();
        final int threads = 8, per = 4;   // 32 < MAX, so none may be lost
        Thread[] ts = new Thread[threads];
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
        for (int k = 0; k < threads; k++) {
            ts[k] = new Thread(() -> {
                try { go.await(); } catch (InterruptedException ignored) {}
                for (int n = 0; n < per; n++) OpLog.add(c, OpLog.SILENCE_COPY, true, "");
            });
            ts[k].start();
        }
        go.countDown();
        for (Thread t : ts) t.join();
        assertEquals(threads * per, OpLog.read(c).size());
    }

    @Test
    public void entriesCarryTheirVersionAndOtherVersionsAreNotCounted() {
        android.content.Context c = RuntimeEnvironment.getApplication();
        c.getSharedPreferences(OpLog.PREF, 0).edit().clear().commit();
        OpLog.add(c, OpLog.SILENCE_COPY, false, "IOException");
        int cur = OpLog.versionOf(c);
        // an entry written by another build, and one from an old log with no version field
        c.getSharedPreferences(OpLog.PREF, 0).edit().putString(OpLog.KEY,
                OpLog.readRawForTest(c).replace("]", ",{\"t\":1,\"op\":\"saved_silence\",\"r\":\"ok\",\"why\":\"\"},"
                + "{\"t\":2,\"op\":\"saved_silence\",\"r\":\"ok\",\"why\":\"\",\"v\":" + (cur + 99) + "}]")).commit();
        AppStatusReport.Info i = AppStatusReport.collect(c);
        assertEquals(1, i.ops.size());
        assertEquals(2, i.otherVersionEntries);
        String t = AppStatusReport.build(i);
        assertTrue(t.contains("إدخالات من إصدار آخر لم تُحسب هنا: 2"));
        assertTrue(t.contains("إزالة الصمت من تسجيل محفوظ: انتهى بنجاح 0، انتهى بخطأ 1"));
        assertFalse(t.contains("منذ تثبيت"));
    }

    @Test
    public void floatingBarIsNamedForTalkBackBeforeItsButtons() {
        FloatingControls fc = new FloatingControls(RuntimeEnvironment.getApplication());
        android.widget.LinearLayout bar = fc.buildView();
        assertEquals("مسجل الشاشة", String.valueOf(bar.getAccessibilityPaneTitle()));
        assertEquals("إيقاف مؤقت للتسجيل", String.valueOf(bar.getChildAt(0).getContentDescription()));
        assertEquals("إيقاف التسجيل وحفظه", String.valueOf(bar.getChildAt(1).getContentDescription()));
    }

    @Test
    public void deleteAllSummaryIsHonestAboutWhatWasAndWasNotDeleted() {
        assertEquals("نُقل إلى السلة 3 من 3", PickRecordingActivity.bulkSummary(3, 3, 0, 0, 0, 0));
        String s = PickRecordingActivity.bulkSummary(7, 1, 1, 1, 2, 2);
        assertTrue(s.contains("نُقل إلى السلة 1 من 7"));
        assertTrue(s.contains("2 لم تُحاول لأن تسجيلًا بدأ أثناء الحذف"));
        assertFalse("skipped is not counted as failed", PickRecordingActivity.bulkSummary(4, 2, 0, 0, 0, 2).contains("تعذر حذفها"));
        assertTrue(s.contains("1 كانت محذوفة أصلًا"));
        assertTrue(s.contains("1 لم تُحذف لأن التطبيق غير متأكد"));
        assertTrue(s.contains("2 تعذر حذفها وبقيت في القائمة"));
    }

    @Test
    public void deleteAllShowsCountThenNeedsTwoConfirmsAndDeletesNothingBeforeTheSecond() throws Exception {
        android.content.Context app = RuntimeEnvironment.getApplication();
        RecordingStore.Entry e = new RecordingStore.Entry();
        e.uri = "content://media/external/video/media/777"; e.name = "x"; e.durationMs = 1000; e.createdMs = 1;
        RecordingStore.add(app, e);
        Intent in = new Intent(app, PickRecordingActivity.class).putExtra(PickRecordingActivity.EXTRA_MODE, "deleteall");
        PickRecordingActivity a = Robolectric.buildActivity(PickRecordingActivity.class, in).setup().get();
        Button all = null;
        java.util.ArrayDeque<View> q = new java.util.ArrayDeque<>();
        q.add(a.findViewById(android.R.id.content));
        while (!q.isEmpty()) {
            View v = q.poll();
            if (v instanceof Button && String.valueOf(((Button) v).getText()).startsWith("حذف 1 تسجيل")) all = (Button) v;
            if (v instanceof android.view.ViewGroup) { android.view.ViewGroup g = (android.view.ViewGroup) v; for (int k = 0; k < g.getChildCount(); k++) q.add(g.getChildAt(k)); }
        }
        assertNotNull("button shows the count", all);
        all.performClick();
        android.app.AlertDialog d1 = (android.app.AlertDialog) org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
        assertTrue(Shadows.shadowOf(d1).getMessage().toString().contains("1"));
        assertEquals(1, RecordingStore.list(app).size());          // first dialog open: nothing deleted
        d1.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).performClick();
        assertEquals("cancel deletes nothing", 1, RecordingStore.list(app).size());
        all.performClick();
        android.app.AlertDialog d2 = (android.app.AlertDialog) org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
        d2.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();   // "متابعة": only opens the second dialog
        assertEquals("one yes is not enough", 1, RecordingStore.list(app).size());
        RecordingStore.remove(app, e.uri);
    }

    @Test
    public void routineStartMessageIsSpokenNotKeptButErrorsAndResultsStayVisible() {
        MainActivity m = Robolectric.buildActivity(MainActivity.class).setup().get();
        m.onState(RecorderService.STATE_RECORDING, RecorderService.MSG_STARTED);
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        String t = allText(m.findViewById(android.R.id.content));
        assertFalse(t.contains("بدأ تسجيل الشاشة"));
        assertNotNull(m.lastRoutineAnnounceView);
        assertEquals(View.VISIBLE, m.lastRoutineAnnounceView.getVisibility());
        assertTrue(m.lastRoutineAnnounceView.isShown());
        m.onState(RecorderService.STATE_RECORDING, RecorderService.MSG_RESUMED);
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        assertTrue(m.lastRoutineAnnounceView.isShown());
        m.onState(RecorderService.STATE_ERROR, "تحذير: حدث خطأ أثناء إنهاء ملف التسجيل");
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        assertTrue(allText(m.findViewById(android.R.id.content)).contains("حدث خطأ أثناء إنهاء ملف التسجيل"));
        m.onState(RecorderService.STATE_STOPPED, "تم حفظ التسجيل");
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        assertTrue(allText(m.findViewById(android.R.id.content)).contains("تم حفظ التسجيل"));
    }

    private static String allText(View v) {
        StringBuilder sb = new StringBuilder();
        if (v instanceof android.widget.TextView && v.getVisibility() == View.VISIBLE) sb.append(((android.widget.TextView) v).getText()).append('\n');
        if (v instanceof android.view.ViewGroup) { android.view.ViewGroup g = (android.view.ViewGroup) v; for (int i = 0; i < g.getChildCount(); i++) sb.append(allText(g.getChildAt(i))); }
        return sb.toString();
    }
}
