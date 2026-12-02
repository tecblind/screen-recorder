package com.hassan.screenrecorder;

import java.util.List;

/**
 * Streaming keep-map: walks the silence-keep ranges in SAMPLE units and hands the kept
 * sub-slices of each arriving window to a sink, so cut audio never materializes as a
 * whole-file array. Sample conservation is exact: concatenating everything the sink
 * receives equals the kept ranges clamped to the stream length, in order, with no gaps,
 * overlaps, or zero padding.
 * Pure JVM: unit-tested.
 */
public final class KeepCursor {

    public interface SampleSink {
        void accept(short[] buf, int off, int len) throws java.io.IOException;
    }

    private final long[] starts;
    private final long[] ends;
    private int idx;

    /** keep must be sorted and disjoint (SilenceDetector output); starts clamp at 0. */
    public KeepCursor(List<SilenceDetector.Range> keep, int sampleRate) {
        starts = new long[keep.size()];
        ends = new long[keep.size()];
        for (int i = 0; i < keep.size(); i++) {
            starts[i] = Math.max(0, keep.get(i).startUs * sampleRate / 1_000_000L);
            ends[i] = Math.max(0, keep.get(i).endUs * sampleRate / 1_000_000L);
        }
    }

    /** Next kept [start,end) in samples overlapping or after pos, or null when done. */
    public long[] nextKept(long pos) {
        while (idx < ends.length && ends[idx] <= pos) idx++;
        if (idx >= ends.length) return null;
        return new long[]{Math.max(starts[idx], pos), ends[idx]};
    }

    /**
     * Feeds the kept parts of one window (samples [base, base+len) of buf) to sink.
     * Windows may arrive in any size; boundaries never cut a kept range short.
     */
    public void feedWindow(short[] buf, long base, int len, SampleSink sink) throws java.io.IOException {
        long p = base;
        long limit = base + len;
        while (p < limit) {
            long[] k = nextKept(p);
            if (k == null) return;
            long s = k[0]; // >= p; if it lies beyond this window, e <= s and we stop
            long e = Math.min(k[1], limit);
            if (e > s) sink.accept(buf, (int) (s - base), (int) (e - s));
            p = e;
        }
    }
}
