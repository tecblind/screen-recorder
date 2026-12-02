package com.hassan.screenrecorder;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Adaptive silence detection over mono 16-bit PCM.
 * The threshold is relative to the recording's own noise floor (percentile of frame RMS),
 * so it works on loud and quiet recordings without fixed dB values.
 * Pure JVM: unit-tested.
 */
public final class SilenceDetector {
    public static final class Range {
        public final long startUs, endUs;
        public Range(long s, long e) { startUs = s; endUs = e; }
    }

    private final int sampleRate;
    private final int frameSamples;      // 20 ms frames
    private final double floorFactor;    // threshold = floor * factor
    private final long minSilenceUs;     // silence shorter than this is kept
    private final long padUs;            // padding kept around speech

    public SilenceDetector(int sampleRate, double floorFactor, long minSilenceUs, long padUs) {
        this.sampleRate = sampleRate;
        this.frameSamples = sampleRate / 50;
        this.floorFactor = floorFactor;
        this.minSilenceUs = minSilenceUs;
        this.padUs = padUs;
    }

    public static SilenceDetector defaults(int sampleRate) {
        return new SilenceDetector(sampleRate, 2.2, 600_000, 120_000);
    }

    /** Whole-file frame RMS using this detector's frame size (one-shot form). */
    public double[] frameRms(short[] pcm) {
        int frames = (pcm.length + frameSamples - 1) / frameSamples;
        double[] rms = new double[frames];
        for (int f = 0; f < frames; f++) {
            int from = f * frameSamples;
            int to = Math.min(pcm.length, from + frameSamples);
            double sum = 0;
            for (int i = from; i < to; i++) { double v = pcm[i]; sum += v * v; }
            rms[f] = Math.sqrt(sum / Math.max(1, to - from));
        }
        return rms;
    }

    /** Returns the ranges to KEEP, covering [0,duration). Never empty unless input is empty. */
    public List<Range> keepRanges(short[] pcm) {
        List<Range> out = new ArrayList<>();
        if (pcm == null || pcm.length == 0) return out;
        return keepRangesFromRms(frameRms(pcm), pcm.length);
    }

    /**
     * Ranges from a precomputed frame-RMS array and the exact total sample count:
     * identical output to keepRanges(pcm) when the RMS came from frameRms(pcm) (or an
     * RmsAccumulator fed the same samples in any chunking).
     */
    public List<Range> keepRangesFromRms(double[] rms, long totalSamples) {
        List<Range> out = new ArrayList<>();
        if (rms == null || rms.length == 0) return out;
        int frames = rms.length;
        double[] sorted = rms.clone();
        Arrays.sort(sorted);
        double floor = sorted[(int) (sorted.length * 0.2)];
        double threshold = Math.max(floor * floorFactor, 200.0); // absolute minimum guard
        boolean[] voiced = new boolean[frames];
        boolean any = false;
        for (int f = 0; f < frames; f++) { voiced[f] = rms[f] > threshold; any |= voiced[f]; }
        long totalUs = totalSamples * 1_000_000L / sampleRate;
        if (!any) { // whole recording below threshold: keep everything, never return empty
            out.add(new Range(0, totalUs));
            return out;
        }
        // Build voiced segments, then merge across short silences, then pad.
        long frameUs = frameSamples * 1_000_000L / sampleRate;
        int f = 0;
        while (f < frames) {
            if (!voiced[f]) { f++; continue; }
            int start = f;
            int end = f;
            while (end + 1 < frames) {
                int next = end + 1;
                if (voiced[next]) { end = next; continue; }
                // look ahead: is the following silence shorter than minSilence?
                int s = next;
                while (s < frames && !voiced[s]) s++;
                long silenceUs = (long) (s - next) * frameUs;
                if (s < frames && silenceUs < minSilenceUs) { end = s; } else { break; }
            }
            long segStart = Math.max(0, start * frameUs - padUs);
            long segEnd = Math.min(totalUs, (long) (end + 1) * frameUs + padUs);
            if (!out.isEmpty() && segStart <= out.get(out.size() - 1).endUs) {
                Range prev = out.remove(out.size() - 1);
                out.add(new Range(prev.startUs, Math.max(prev.endUs, segEnd)));
            } else {
                out.add(new Range(segStart, segEnd));
            }
            f = end + 1;
        }
        return out;
    }
}
