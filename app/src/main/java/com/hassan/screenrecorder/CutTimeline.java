package com.hassan.screenrecorder;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure timeline model for silence-cut video. Maps source frame timestamps onto the
 * collapsed output timeline (kept audio ranges concatenated, removed time subtracted).
 *
 * Display semantics: the picture at any source instant is the latest frame stamped at
 * or before it, so a frame stamped BEFORE a kept range is carried INTO that range and
 * re-emitted at the range's output start; a range with no active frame and no frame
 * inside it emits nothing (the player holds the previous segment's picture, never a
 * blank). The very first output segment is guaranteed a picture: if no frame precedes
 * or lands inside it, the earliest later frame is pulled forward to output 0.
 *
 * Output frame times are strictly increasing; the caller queues encoder EOS at
 * totalKeptUs so the final frame holds exactly to the end of the kept audio.
 * Pure JVM: unit-tested.
 */
public final class CutTimeline {

    public static final class OutFrame {
        public final long srcPtsUs;   // which source frame to display
        public final long outPtsUs;   // when it appears in the cut output
        public OutFrame(long srcPtsUs, long outPtsUs) {
            this.srcPtsUs = srcPtsUs;
            this.outPtsUs = outPtsUs;
        }
    }

    /** Total output duration: the sum of the kept range lengths (EOS timestamp). */
    public static long totalKeptUs(List<SilenceDetector.Range> keep) {
        long total = 0;
        for (SilenceDetector.Range r : keep) total += Math.max(0, r.endUs - r.startUs);
        return total;
    }

    /**
     * Plans the output frames. framePtsUs must be sorted ascending (container order).
     * keep must be sorted, disjoint, as SilenceDetector.keepRanges returns.
     */
    public static List<OutFrame> plan(long[] framePtsUs, List<SilenceDetector.Range> keep) {
        List<OutFrame> out = new ArrayList<>();
        if (framePtsUs == null || framePtsUs.length == 0 || keep == null || keep.isEmpty()) {
            return out;
        }
        long outStart = 0;
        boolean firstSegment = true;
        for (SilenceDetector.Range r : keep) {
            long s = r.startUs, e = r.endUs;
            if (e <= s) continue;
            int active = lastFrameAtOrBefore(framePtsUs, s);
            int firstInside = firstFrameAfter(framePtsUs, s);
            if (active >= 0) {
                // carry the frame displayed at the range start into the output segment
                out.add(new OutFrame(framePtsUs[active], outStart));
            } else if (firstInside >= 0 && framePtsUs[firstInside] < e) {
                // no picture existed at the range start: pull the earliest frame inside
                // forward so the segment never starts blank
                out.add(new OutFrame(framePtsUs[firstInside], outStart));
            } else if (firstSegment) {
                // first segment must show something: pull the earliest frame anywhere
                out.add(new OutFrame(framePtsUs[firstInside >= 0 ? firstInside : 0], outStart));
            }
            // frames inside (s, e) appear at their mapped positions; skip a frame
            // already emitted for this segment start. firstInside == -1 means no frame
            // exists after s at all: emit nothing here.
            if (firstInside >= 0) {
                long lastSrc = out.isEmpty() ? Long.MIN_VALUE : out.get(out.size() - 1).srcPtsUs;
                for (int i = firstInside; i < framePtsUs.length && framePtsUs[i] < e; i++) {
                    if (framePtsUs[i] == lastSrc) continue;
                    out.add(new OutFrame(framePtsUs[i], outStart + (framePtsUs[i] - s)));
                }
            }
            outStart += e - s;
            firstSegment = false;
        }
        return out;
    }

    private static int lastFrameAtOrBefore(long[] pts, long t) {
        int lo = 0, hi = pts.length - 1, ans = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (pts[mid] <= t) { ans = mid; lo = mid + 1; } else hi = mid - 1;
        }
        return ans;
    }

    private static int firstFrameAfter(long[] pts, long t) {
        int lo = 0, hi = pts.length - 1, ans = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (pts[mid] > t) { ans = mid; hi = mid - 1; } else lo = mid + 1;
        }
        return ans;
    }
}
