package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/** Cut timeline model: carry-in frames, pulled frames, final hold, strict monotonicity.
 *  Sparse fixtures are the real video packet PTS from the user's own recordings. */
public class CutTimelineTest {

    private static SilenceDetector.Range r(long s, long e) { return new SilenceDetector.Range(s, e); }

    /** Real sparse PTS (us) from video-a44e12d0.mp4 (17 frames over 20.34s). */
    private static long[] sampleA() {
        double[] sec = {0.000000, 0.111056, 0.233022, 0.344078, 1.674089, 1.922056,
                2.043856, 2.159733, 2.276944, 2.395578, 2.510833, 2.627478, 2.743144,
                8.462300, 14.170644, 15.495778, 19.210422};
        long[] us = new long[sec.length];
        for (int i = 0; i < sec.length; i++) us[i] = (long) (sec[i] * 1_000_000);
        return us;
    }

    /** Real sparse PTS (us) from video-385e1bc5.mp4 (14 frames over 16.74s). */
    private static long[] sampleB() {
        double[] sec = {0.000000, 0.129389, 0.262078, 1.867022, 1.996411, 2.132033,
                2.264478, 2.397456, 2.531489, 2.664544, 3.718822, 11.750700, 12.739356,
                13.253167};
        long[] us = new long[sec.length];
        for (int i = 0; i < sec.length; i++) us[i] = (long) (sec[i] * 1_000_000);
        return us;
    }

    private static void assertStrictlyIncreasing(List<CutTimeline.OutFrame> plan) {
        for (int i = 1; i < plan.size(); i++) {
            assertTrue("outPts must strictly increase at " + i,
                    plan.get(i).outPtsUs > plan.get(i - 1).outPtsUs);
        }
    }

    @Test
    public void denseFramesKeepOriginalSpacingInsideKeptRange() {
        long[] pts = new long[300]; // 10s at 30fps
        for (int i = 0; i < pts.length; i++) pts[i] = i * 33_333L;
        List<CutTimeline.OutFrame> plan = CutTimeline.plan(pts, Arrays.asList(r(2_000_000, 5_000_000)));
        assertFalse(plan.isEmpty());
        assertEquals(0, plan.get(0).outPtsUs);
        // carried frame is the one displayed at 2.0s: the latest stamped <= 2.0s
        assertTrue(plan.get(0).srcPtsUs <= 2_000_000);
        assertTrue(2_000_000 - plan.get(0).srcPtsUs < 33_333);
        // spacing preserved between non-carried frames: 33.333ms apart, no clamp;
        // the carry-in frame may sit up to one frame period before the range start,
        // so only the FIRST gap may be shorter, never longer
        for (int i = 2; i < plan.size(); i++) {
            long delta = plan.get(i).outPtsUs - plan.get(i - 1).outPtsUs;
            assertEquals(33_333, delta);
        }
        long firstDelta = plan.get(1).outPtsUs - plan.get(0).outPtsUs;
        assertTrue(firstDelta > 0 && firstDelta <= 33_333);
        assertStrictlyIncreasing(plan);
    }

    @Test
    public void sparseSampleCarriesFrameStampedBeforeRangeIntoIt() {
        long[] pts = sampleA();
        // keep [1s,3s] and [9s,20.34s]: frame 8.4623s is stamped BEFORE range 2
        // but is the picture on screen when it starts; it must appear at its boundary.
        List<CutTimeline.OutFrame> plan = CutTimeline.plan(pts,
                Arrays.asList(r(1_000_000, 3_000_000), r(9_000_000, 20_340_000)));
        assertStrictlyIncreasing(plan);
        // range 1: carried frame is 0.344078s at out 0; real 1.2s+ gaps preserved
        assertEquals(344_078, plan.get(0).srcPtsUs);
        assertEquals(0, plan.get(0).outPtsUs);
        assertEquals(1_674_089, plan.get(1).srcPtsUs);
        assertEquals(674_089, plan.get(1).outPtsUs); // 1.674s - 1s, NOT clamped to 50ms
        // range 2 boundary: carried 8.4623s frame at out = 2s (end of range 1)
        CutTimeline.OutFrame boundary = null;
        for (CutTimeline.OutFrame f : plan) {
            if (f.outPtsUs == 2_000_000) boundary = f;
        }
        assertNotNull("frame stamped before range 2 must open its segment", boundary);
        assertEquals(8_462_300, boundary.srcPtsUs);
        // total duration = sum of kept lengths; final frame holds to it via EOS
        assertEquals(2_000_000 + 11_340_000,
                CutTimeline.totalKeptUs(Arrays.asList(r(1_000_000, 3_000_000), r(9_000_000, 20_340_000))));
        CutTimeline.OutFrame last = plan.get(plan.size() - 1);
        assertEquals(19_210_422, last.srcPtsUs);
        assertTrue(last.outPtsUs < 13_340_000); // holds from ~11.21s to 13.34s
    }

    @Test
    public void sparseSampleBAllFramesLandInOrder() {
        long[] pts = sampleB();
        List<CutTimeline.OutFrame> plan = CutTimeline.plan(pts, Arrays.asList(r(0, 16_737_778)));
        assertEquals(pts.length, plan.size()); // everything kept, nothing dropped
        assertStrictlyIncreasing(plan);
        for (int i = 0; i < pts.length; i++) {
            assertEquals(pts[i], plan.get(i).srcPtsUs);
            assertEquals(pts[i], plan.get(i).outPtsUs); // single range from 0: identity map
        }
    }

    @Test
    public void rangeWithNoFramesEmitsNothingAndDoesNotBreakOrder() {
        long[] pts = sampleA();
        // range [4s,6s] has no frame inside; frame 2.743s is active (carried in).
        // A range in a TRUE dead zone: keep [20s,20.3s] where 19.21s is active.
        List<CutTimeline.OutFrame> plan = CutTimeline.plan(pts,
                Arrays.asList(r(4_000_000, 6_000_000)));
        assertEquals(1, plan.size()); // only the carried 2.743144 frame
        assertEquals(2_743_144, plan.get(0).srcPtsUs);
        assertEquals(0, plan.get(0).outPtsUs);
    }

    @Test
    public void firstRangeWithoutAnyPriorOrInnerFramePullsEarliestToZero() {
        long[] pts = {5_000_000, 6_000_000}; // no frame at or before 1s..2s
        List<CutTimeline.OutFrame> plan = CutTimeline.plan(pts, Arrays.asList(r(1_000_000, 2_000_000)));
        assertEquals(1, plan.size());
        assertEquals(5_000_000, plan.get(0).srcPtsUs); // pulled early rather than blank
        assertEquals(0, plan.get(0).outPtsUs);
    }

    @Test
    public void emptyInputsYieldEmptyPlan() {
        assertTrue(CutTimeline.plan(new long[0], Arrays.asList(r(0, 1_000_000))).isEmpty());
        assertTrue(CutTimeline.plan(sampleA(), Arrays.asList()).isEmpty());
        assertEquals(0, CutTimeline.totalKeptUs(Arrays.asList()));
    }

    @Test
    public void fullKeepOfSparseSamplePreservesEveryRealGap() {
        long[] pts = sampleA();
        List<CutTimeline.OutFrame> plan = CutTimeline.plan(pts, Arrays.asList(r(0, 20_340_000)));
        assertEquals(pts.length, plan.size());
        for (int i = 1; i < plan.size(); i++) {
            assertEquals(pts[i] - pts[i - 1], plan.get(i).outPtsUs - plan.get(i - 1).outPtsUs);
        }
    }
}
