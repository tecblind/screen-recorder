package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import java.io.File;
import org.junit.Test;

public class RecordingReportTest {
    private static RecordingReport.Snapshot snap() {
        RecordingReport.Snapshot s = new RecordingReport.Snapshot();
        s.versionCode = 12; s.versionName = "0.2.9"; s.durationMs = 12345;
        s.hasInternal = true; s.hasMic = true; s.liveDenoiseOnMic = true;
        RecordingReport.Src a = new RecordingReport.Src(); a.name = "system"; a.opens = 2; a.reads = 10; a.shortReads = 3;
        a.framesRead = 441000; a.maxGapMs = 77; a.readSpanMs = 9000;
        s.sources.add(a);
        s.createdMs = 1795622400000L; s.silentWindows = 4; s.rebaseCount = 2; s.encoderDroppedSamples = 5; s.samplesFedToEncoder = 88200;
        return s;
    }

    @Test public void textCarriesEveryCounterAndTheLimitsLine() {
        String t = RecordingReport.build(snap());
        for (String k : new String[]{"code=12", "build=0.2.9", "saved_duration_s=12.3", "live_denoise_on_mic=yes",
                "short_reads=3", "zero_reads=0", "negative_reads=0", "max_gap_ms=77", "frames_read=441000 (=10.0 s)",
                "silent_windows_inserted=4", "clock_rebases=2", "encoder_dropped_samples=5",
                "encoder_clock_samples=88200 (=2.0 s)", "skipped when a window was dropped", "includes the reader's own processing", "recording_started_utc=2026-11-25T16:00:00Z", "pause_resume=0", "NOT-MEASURED", "zero values do not rule out loss"}) {
            assertTrue(k, t.contains(k));
        }
    }

    @Test public void textHasNoUriPathOrIdentifier() {
        String t = RecordingReport.build(snap());
        assertFalse(t.contains("content://"));
        assertFalse(t.contains("/storage"));
        assertFalse(t.contains("/data/"));
        assertFalse(t.toLowerCase().contains("serial"));
    }

    @Test public void saveLoadDeleteRoundTrip() throws Exception {
        File base = java.nio.file.Files.createTempDirectory("rep").toFile();
        String uri = "content://media/external/video/media/42";
        assertNull(RecordingReport.load(base, uri));
        RecordingReport.save(base, uri, "hello ✓");
        assertEquals("hello ✓", RecordingReport.load(base, uri));
        RecordingReport.save(base, uri, "second");
        assertEquals("second", RecordingReport.load(base, uri));
        assertFalse(RecordingReport.fileName(uri).contains("42"));
        RecordingReport.delete(base, uri);
        assertNull(RecordingReport.load(base, uri));
        RecordingReport.delete(base, uri); // idempotent
    }

    @Test public void differentRecordingsGetDifferentFiles() {
        assertNotEquals(RecordingReport.fileName("a"), RecordingReport.fileName("b"));
    }

    @Test public void storeIsBoundedDroppingOldest() throws Exception {
        File base = java.nio.file.Files.createTempDirectory("rep").toFile();
        for (int i = 0; i < RecordingReport.MAX_FILES + 5; i++) {
            RecordingReport.save(base, "u" + i, "t" + i);
            new File(new File(base, RecordingReport.DIR), RecordingReport.fileName("u" + i)).setLastModified(1000L + i);
        }
        File[] fs = new File(base, RecordingReport.DIR).listFiles((d, n) -> n.endsWith(".txt"));
        assertEquals(RecordingReport.MAX_FILES, fs.length);
        assertNull(RecordingReport.load(base, "u0"));
        assertEquals("t" + (RecordingReport.MAX_FILES + 4), RecordingReport.load(base, "u" + (RecordingReport.MAX_FILES + 4)));
    }

    @Test public void noTmpLeftBehind() throws Exception {
        File base = java.nio.file.Files.createTempDirectory("rep").toFile();
        RecordingReport.save(base, "x", "y");
        for (String n : new File(base, RecordingReport.DIR).list()) assertFalse(n.endsWith(".tmp"));
    }
}
