package com.hassan.screenrecorder;

import static org.junit.Assert.*;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class Features046Test {
    @Test public void percentBarGetsEveryStepAndSpeechIsRateLimitedWithLatestValue() {
        List<String> got = new ArrayList<>();
        List<Integer> bar = new ArrayList<>();
        PostProcessor.percentSink = bar::add;
        try {
            PostProcessor.Pct p = new PostProcessor.Pct(got::add, "جاري");
            for (int i = 0; i <= 100; i++) p.set(i / 100.0);
            p.set(0.3);               // going back never repeats
            assertEquals(101, bar.size());                 // every 1% to the bar
            assertEquals(2, got.size());                   // first, then the final 100 (all else inside the gap)
            assertTrue(got.get(0).contains("0 بالمئة"));
            assertTrue(got.get(1).contains("100 بالمئة"));
        } finally { PostProcessor.percentSink = null; }
    }

    @Test public void withNoGapEveryPercentIsSpokenOnce() {
        List<String> got = new ArrayList<>();
        PostProcessor.Pct p = new PostProcessor.Pct(got::add, "جاري", 0);
        for (int i = 0; i <= 100; i++) p.set(i / 100.0);
        assertEquals(101, got.size());
    }

    @Test public void nothingToRemoveIsAnIoExceptionSubtype() {
        IOException e = new PostProcessor.NothingToRemove("x");
        assertTrue(e instanceof IOException);
    }

    @Test public void englishMuxerMessageBecomesPlainArabicReason() {
        String t = PickRecordingActivity.failText(new RuntimeException("Error during stop(), muxer would have stopped already"));
        assertTrue(t.startsWith("فشلت المعالجة. السبب: "));
        assertFalse(t.matches("(?s).*[A-Za-z].*"));
        assertTrue(t.endsWith("الأصل لم يتغير"));
    }

    @Test public void arabicReasonIsKeptWithoutDuplicatedOriginalNote() {
        String t = PickRecordingActivity.failText(new IOException("لم يُكتب أي مقطع في الملف الناتج"));
        assertTrue(t.contains("لم يُكتب"));
        assertTrue(t.endsWith("الناتج. الأصل لم يتغير") || t.endsWith("الناتج"));
    }

    @Test public void tailAfterAudioEndIsPlannedNotDropped() {
        long[] pts = {0, 1_000_000, 2_000_000, 3_000_000, 4_000_000, 5_000_000};
        java.util.List<SilenceDetector.Range> keep = new java.util.ArrayList<>();
        keep.add(new SilenceDetector.Range(0, 2_000_000));
        keep.add(new SilenceDetector.Range(4_000_000, 6_000_000));   // last range extended past the audio end
        java.util.List<CutTimeline.OutFrame> plan = CutTimeline.plan(pts, keep);
        assertFalse(plan.isEmpty());
        assertEquals(5_000_000L, plan.get(plan.size() - 1).srcPtsUs);
    }

    @Test public void gateIsSingleUnlessParallelIsAllowedForProcessJobs() {
        OpState.resetForTest();
        assertTrue(OpState.begin("process", "u1", "cut", false));
        assertFalse(OpState.begin("process", "u2", "denoise", false));      // serial: the second one must queue
        assertTrue(OpState.begin("process", "u2", "denoise", true));        // parallel allowed
        assertFalse(OpState.begin("cleanup", "u3", "x", true));             // other kinds never share the gate
        assertTrue(OpState.processing("u1") && OpState.processing("u2"));
        OpState.end("a");
        assertTrue(OpState.busy());                                          // one job still running
        OpState.end("b");
        assertFalse(OpState.busy());
        assertFalse(OpState.processing("u1"));
        OpState.resetForTest();
    }

    @Test public void processedCopiesAreRecognisedByTheirSavedName() {
        RecordingStore.Entry a = new RecordingStore.Entry(); a.name = "تسجيل بعد إزالة الصمت";
        RecordingStore.Entry b = new RecordingStore.Entry(); b.name = "تسجيل بعد تقليل الضوضاء";
        RecordingStore.Entry c = new RecordingStore.Entry(); c.name = "تسجيل";
        assertTrue(ProcessJobs.isProcessed(a));
        assertTrue(ProcessJobs.isProcessed(b));
        assertFalse(ProcessJobs.isProcessed(c));
        assertEquals("تم وضع العمليات المطلوبة في قائمة الانتظار", ProcessJobs.QUEUED_TEXT);
    }
}
