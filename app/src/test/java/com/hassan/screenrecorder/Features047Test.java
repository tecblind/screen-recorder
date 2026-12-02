package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import org.junit.Test;

public class Features047Test {
    @Test public void zeroRunsCountOnlyRunsOfOneMillisecondOrMoreAcrossChunks() {
        ZeroRuns z = new ZeroRuns(44100);              // 1 ms = 44 samples
        short[] a = new short[30]; java.util.Arrays.fill(a, (short) 5); for (int i = 20; i < 30; i++) a[i] = 0;
        short[] b = new short[30]; java.util.Arrays.fill(b, (short) 5); for (int i = 0; i < 40 - 10 && i < 30; i++) b[i] = 0;
        z.feed(a, a.length); z.feed(b, b.length);       // 10 + 30 zeros joined = 40 samples, under 44
        assertEquals(0, z.runs);
        short[] c = new short[100];                      // 100 zeros
        z.feed(c, c.length);
        assertEquals(1, z.runs);
        assertTrue(z.longestMs() >= 2);
    }

    @Test public void unprocessedFallsBackWithSpokenReason() {
        AudioPipeline.SourcePlan p = AudioPipeline.planSource(3, false);
        assertEquals(0, p.choice);
        assertNotNull(p.note);
        assertTrue(p.note.contains("الميكروفون العادي"));
        assertEquals(3, AudioPipeline.planSource(3, true).choice);
        assertNull(AudioPipeline.planSource(1, false).note);
        assertEquals(0, AudioPipeline.planSource(9, true).choice);
    }

    @Test public void sizeIsSpokenInArabicUnits() {
        assertEquals("12.0 ميغابايت", RecordingStore.formatSize(12L * 1024 * 1024));
        assertEquals("500 كيلوبايت", RecordingStore.formatSize(500L * 1024));
        assertEquals("1 كيلوبايت", RecordingStore.formatSize(10));
    }

    @Test public void fullCleanupCopyCountsAsProcessed() {
        RecordingStore.Entry e = new RecordingStore.Entry(); e.name = "تسجيل بعد إزالة الصمت وتقليل الضوضاء";
        assertTrue(ProcessJobs.isProcessed(e));
    }

    @Test public void reportShowsSourceBitrateAndZeroRuns() {
        RecordingReport.Snapshot s = new RecordingReport.Snapshot();
        s.audioKbps = 128; s.micSourceName = "x (1)"; s.hasMic = true;
        RecordingReport.Src m = new RecordingReport.Src(); m.name = "mic"; m.opens = 1; m.rawZeroRuns = 3; m.outZeroRuns = 4;
        s.sources.add(m);
        String r = RecordingReport.build(s);
        assertTrue(r.contains("audio_kbps=128"));
        assertTrue(r.contains("mic_source=x (1)"));
        assertTrue(r.contains("zero_runs_1ms_raw=3"));
        assertTrue(r.contains("zero_runs_1ms_out=4"));
    }

    @Test public void softenedGateKeepsAtLeastHalfOfQuietSpeechAndCloseIsGradual() {
        Denoiser d = new Denoiser(44100);
        short[] loud = new short[2048]; java.util.Arrays.fill(loud, (short) 6000);
        short[] soft = new short[2048]; java.util.Arrays.fill(soft, (short) 200);
        for (int i = 0; i < 6; i++) d.process(loud);
        short[] first = d.process(soft);                 // soft tail right after speech: not cut at once
        assertTrue("first frame keeps most of the tail: " + first[10], first[10] >= 140);
        short[] out = null;
        for (int i = 0; i < 40; i++) out = d.process(soft);
        assertTrue(Math.abs(out[1000]) >= 90);           // never below half of the input
    }
}
