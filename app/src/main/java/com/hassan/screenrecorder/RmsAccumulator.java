package com.hassan.screenrecorder;

/**
 * Frame-aligned RMS over a STREAM of PCM chunks: fixed 20ms frames whose boundaries
 * never depend on how the decoder happened to chunk the stream. Retains one double per
 * frame (about 240 KB for a 10-minute recording) instead of the whole PCM buffer.
 * Pure JVM: unit-tested for exact equivalence with the one-shot computation.
 */
public final class RmsAccumulator {
    private final int frameSamples;
    private double[] rms = new double[1024];
    private int frames;
    private double partialSum;
    private int partialLen;
    private long totalSamples;

    public RmsAccumulator(int sampleRate) {
        this.frameSamples = sampleRate / 50;
    }

    public void accept(short[] buf, int off, int len) {
        int i = off;
        int end = off + len;
        while (i < end) {
            int room = frameSamples - partialLen;
            int take = Math.min(room, end - i);
            for (int k = 0; k < take; k++) {
                double v = buf[i + k];
                partialSum += v * v;
            }
            partialLen += take;
            i += take;
            if (partialLen == frameSamples) flushFrame();
        }
        totalSamples += len;
    }

    private void flushFrame() {
        if (frames == rms.length) {
            double[] bigger = new double[rms.length * 2];
            System.arraycopy(rms, 0, bigger, 0, rms.length);
            rms = bigger;
        }
        rms[frames++] = Math.sqrt(partialSum / frameSamples);
        partialSum = 0;
        partialLen = 0;
    }

    /** Call once at stream end; a trailing partial frame is emitted with its real count. */
    public double[] finish() {
        if (partialLen > 0) {
            if (frames == rms.length) {
                double[] bigger = new double[rms.length * 2];
                System.arraycopy(rms, 0, bigger, 0, rms.length);
                rms = bigger;
            }
            rms[frames++] = Math.sqrt(partialSum / partialLen);
            partialSum = 0;
            partialLen = 0;
        }
        double[] out = new double[frames];
        System.arraycopy(rms, 0, out, 0, frames);
        return out;
    }

    public long totalSamples() {
        return totalSamples;
    }
}
