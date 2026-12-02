package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import android.app.Activity;
import java.io.File;
import java.nio.file.Files;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;

@RunWith(RobolectricTestRunner.class)
public class ReportBindingTest {
    private static RecordingReport.Snapshot snap(long startMs, boolean sys, boolean mic, long frames) {
        RecordingReport.Snapshot s = new RecordingReport.Snapshot();
        s.versionCode = 12; s.versionName = "0.2.9"; s.createdMs = startMs; s.durationMs = 18600;
        s.hasInternal = sys; s.hasMic = mic;
        RecordingReport.Src m = new RecordingReport.Src(); m.name = "mic"; m.framesRead = frames; m.reads = 391;
        s.sources.add(m);
        return s;
    }

    @Test public void twoSessionsGetSeparateReportsBoundToTheirOwnUri() throws Exception {
        File base = Files.createTempDirectory("rep").toFile();
        String uriA = "content://media/external/video/media/111";
        String uriB = "content://media/external/video/media/222";
        RecordingReport.save(base, uriA, RecordingReport.build(snap(1_000_000_000_000L, false, true, 800768)));
        RecordingReport.save(base, uriB, RecordingReport.build(snap(1_000_000_100_000L, true, true, 900000)));
        String a = RecordingReport.load(base, uriA), b = RecordingReport.load(base, uriB);
        assertNotEquals(RecordingReport.fileName(uriA), RecordingReport.fileName(uriB));
        assertTrue(a.contains("system=no mic=yes") && a.contains("frames_read=800768"));
        assertTrue(b.contains("system=yes mic=yes") && b.contains("frames_read=900000"));
        assertFalse(a.equals(b));
        assertNotEquals(a.lines().filter(l -> l.startsWith("recording_started_utc")).findFirst().get(),
                b.lines().filter(l -> l.startsWith("recording_started_utc")).findFirst().get());
    }

    @Test public void aNewRecordingWithoutAReportNeverFallsBackToTheOlderOne() throws Exception {
        File base = Files.createTempDirectory("rep").toFile();
        RecordingReport.save(base, "content://old", RecordingReport.build(snap(1_000_000_000_000L, false, true, 800768)));
        assertNull(RecordingReport.load(base, "content://new-without-report"));
    }

    @Test public void listEntriesAreNewestFirstAndEachKeepsItsOwnUri() {
        Activity ctx = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        RecordingStore.Entry o = new RecordingStore.Entry();
        o.uri = "content://old"; o.name = "old"; o.durationMs = 18600; o.createdMs = 1_000L;
        RecordingStore.Entry n = new RecordingStore.Entry();
        n.uri = "content://new"; n.name = "new"; n.durationMs = 30000; n.createdMs = 2_000L;
        RecordingStore.add(ctx, o);
        RecordingStore.add(ctx, n);
        List<RecordingStore.Entry> l = RecordingStore.list(ctx);
        assertEquals("content://new", l.get(0).uri);
        assertEquals("content://old", l.get(1).uri);
    }
}
