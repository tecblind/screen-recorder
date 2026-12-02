package com.hassan.screenrecorder;

import java.util.ArrayList;
import java.util.List;

/**
 * Consumption side of the cut plan: walks the ONE-PASS decoded frame stream and decides,
 * per decoded frame, which planned frames to feed to the encoder and from where.
 *
 * Plan invariant (proven by CutTimeline construction): the FIRST occurrence of every
 * source PTS appears in strictly ascending order in the plan; every later entry with
 * that same PTS is a carry repeat. Therefore a planned entry whose srcPtsUs is behind
 * the current decode position is always a repeat of an already live-fed frame, and the
 * caller serves it from its single retained pixel slot (bounded: one frame).
 *
 * Pure JVM: unit-tested with simulated decode streams, including the reviewer case
 * (sample-a44e12d0 PTS, keeps [1s,6s] + [8s,12s], carry of 2.743s into range 2).
 */
public final class CutFeeder {

    public static final class Feed {
        public final long srcPtsUs;
        public final long outPtsUs;
        /** true = serve from the retained copy of an earlier live-fed frame */
        public final boolean fromRetained;
        public Feed(long srcPtsUs, long outPtsUs, boolean fromRetained) {
            this.srcPtsUs = srcPtsUs;
            this.outPtsUs = outPtsUs;
            this.fromRetained = fromRetained;
        }
    }

    private final List<CutTimeline.OutFrame> plan;
    private int planPos;

    public CutFeeder(List<CutTimeline.OutFrame> plan) {
        this.plan = plan;
    }

    /**
     * Feeds due when a decoded frame stamped ptsUs arrives: any repeat carries whose
     * source frame has already passed (retained), then this frame itself if planned
     * (live). May be empty (unplanned frame: skip it).
     */
    public List<Feed> onFrame(long ptsUs) {
        List<Feed> out = new ArrayList<>();
        while (planPos < plan.size() && plan.get(planPos).srcPtsUs < ptsUs) {
            CutTimeline.OutFrame f = plan.get(planPos++);
            out.add(new Feed(f.srcPtsUs, f.outPtsUs, true));
        }
        if (planPos < plan.size() && plan.get(planPos).srcPtsUs == ptsUs) {
            out.add(new Feed(ptsUs, plan.get(planPos++).outPtsUs, false));
        }
        return out;
    }

    /** Carries still due after the last decoded frame (dead-zone tail ranges). */
    public List<Feed> onEndOfStream() {
        List<Feed> out = new ArrayList<>();
        while (planPos < plan.size()) {
            CutTimeline.OutFrame f = plan.get(planPos++);
            out.add(new Feed(f.srcPtsUs, f.outPtsUs, true));
        }
        return out;
    }

    /** True when every planned frame was served; the caller MUST verify this at EOS. */
    public boolean complete() {
        return planPos == plan.size();
    }
}
