package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/** Simulated consumption: the decode stream is replayed against the plan and the
 *  emitted feeds must reproduce the plan EXACTLY (order, src, out, retained flags). */
public class CutFeederTest {

    private static SilenceDetector.Range r(long s, long e) { return new SilenceDetector.Range(s, e); }

    private static long[] sampleA() {
        double[] sec = {0.000000, 0.111056, 0.233022, 0.344078, 1.674089, 1.922056,
                2.043856, 2.159733, 2.276944, 2.395578, 2.510833, 2.627478, 2.743144,
                8.462300, 14.170644, 15.495778, 19.210422};
        long[] us = new long[sec.length];
        for (int i = 0; i < sec.length; i++) us[i] = (long) (sec[i] * 1_000_000);
        return us;
    }

    private static List<CutFeeder.Feed> consume(List<CutTimeline.OutFrame> plan, long[] decodePts) {
        CutFeeder feeder = new CutFeeder(plan);
        List<CutFeeder.Feed> feeds = new ArrayList<>();
        for (long pts : decodePts) feeds.addAll(feeder.onFrame(pts));
        feeds.addAll(feeder.onEndOfStream());
        assertTrue("every planned frame must be served", feeder.complete());
        return feeds;
    }

    private static void assertMatchesPlan(List<CutTimeline.OutFrame> plan, List<CutFeeder.Feed> feeds) {
        assertEquals(plan.size(), feeds.size());
        for (int i = 0; i < plan.size(); i++) {
            assertEquals("src at " + i, plan.get(i).srcPtsUs, feeds.get(i).srcPtsUs);
            assertEquals("out at " + i, plan.get(i).outPtsUs, feeds.get(i).outPtsUs);
        }
    }

    @Test
    public void reviewerScenarioRepeatCarryIsServedFromRetained() {
        long[] pts = sampleA();
        List<SilenceDetector.Range> keep = Arrays.asList(r(1_000_000, 6_000_000), r(8_000_000, 12_000_000));
        List<CutTimeline.OutFrame> plan = CutTimeline.plan(pts, keep);
        // sanity: the plan contains the repeat carry of 2.743144s at range 2's start
        CutTimeline.OutFrame carry = plan.get(10);
        assertEquals(2_743_144, carry.srcPtsUs);
        assertEquals(5_000_000, carry.outPtsUs); // range 1 length is 5s
        List<CutFeeder.Feed> feeds = consume(plan, pts);
        assertMatchesPlan(plan, feeds);
        CutFeeder.Feed carryFeed = feeds.get(10);
        assertTrue("the repeat carry must come from the retained copy", carryFeed.fromRetained);
        assertEquals(2_743_144, carryFeed.srcPtsUs);
        // and 8.4623s, which the OLD integration dropped, is fed live right after
        assertEquals(8_462_300, feeds.get(11).srcPtsUs);
        assertFalse(feeds.get(11).fromRetained);
        // every repeat is flagged retained; every first occurrence is live
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (CutFeeder.Feed f : feeds) {
            assertEquals(seen.contains(f.srcPtsUs), f.fromRetained);
            seen.add(f.srcPtsUs);
        }
    }

    @Test
    public void randomPlansAreConsumedExactly() {
        java.util.Random rnd = new java.util.Random(5);
        for (int trial = 0; trial < 30; trial++) {
            int n = 1 + rnd.nextInt(40);
            long[] pts = new long[n];
            long t = 0;
            for (int i = 0; i < n; i++) { pts[i] = t; t += 16_000 + rnd.nextInt(2_000_000); }
            long duration = t + 1_000_000;
            List<SilenceDetector.Range> keep = new ArrayList<>();
            long s = 0;
            while (s < duration) {
                long e = Math.min(duration, s + 500_000 + rnd.nextInt(3_000_000));
                keep.add(r(s, e));
                s = e + rnd.nextInt(2_000_000);
            }
            List<CutTimeline.OutFrame> plan = CutTimeline.plan(pts, keep);
            assertMatchesPlan(plan, consume(plan, pts));
        }
    }

    @Test
    public void frameAfterItsRangeStartStillFeedsLiveWhenDecodeReachesIt() {
        // range 2 starts at 10s but its active frame (1s) has not been decoded yet when
        // its turn comes in OUTPUT order; the walk still feeds it live at decode time,
        // at its planned (earlier-in-output) position, keeping encoder PTS monotonic.
        long[] pts = {0, 1_000_000};
        List<CutTimeline.OutFrame> plan = CutTimeline.plan(pts,
                Arrays.asList(r(0, 500_000), r(10_000_000, 12_000_000)));
        List<CutFeeder.Feed> feeds = consume(plan, pts);
        assertMatchesPlan(plan, feeds);
        CutFeeder.Feed last = feeds.get(feeds.size() - 1);
        assertFalse("not yet decoded when planned, so served live", last.fromRetained);
        assertEquals(1_000_000, last.srcPtsUs);
        assertEquals(500_000, last.outPtsUs);
    }

    @Test
    public void repeatCarryAfterLastFrameFlushesAtEosAsRetained() {
        long[] pts = {0, 1_000_000};
        List<CutTimeline.OutFrame> plan = CutTimeline.plan(pts,
                Arrays.asList(r(0, 500_000), r(10_000_000, 12_000_000), r(20_000_000, 22_000_000)));
        List<CutFeeder.Feed> feeds = consume(plan, pts);
        assertMatchesPlan(plan, feeds);
        CutFeeder.Feed last = feeds.get(feeds.size() - 1);
        assertTrue("repeat of the already-fed 1s frame", last.fromRetained);
        assertEquals(1_000_000, last.srcPtsUs);
        assertEquals(500_000 + 2_000_000, last.outPtsUs); // outStart of range 3
    }
}
