package com.hassan.screenrecorder;

/**
 * Stateful downward expander (mild noise reduction). The noise floor and the gain are
 * carried across chunks and change smoothly, so chunk boundaries never click or pump.
 */
public final class Denoiser {
    private final int frameSamples;
    private double floor = 150;      // EMA of quiet-frame RMS
    private double gain = 1.0;       // smoothed gate gain

    public Denoiser(int sampleRate) { this.frameSamples = sampleRate / 50; } // 20ms

    public short[] process(short[] pcm) {
        if (pcm == null || pcm.length == 0) return pcm;
        short[] out = pcm.clone();
        for (int from = 0; from < pcm.length; from += frameSamples) {
            int to = Math.min(pcm.length, from + frameSamples);
            double sum = 0;
            for (int i = from; i < to; i++) { double v = pcm[i]; sum += v * v; }
            double rms = Math.sqrt(sum / Math.max(1, to - from));
            if (rms < floor * 1.5) floor = floor * 0.98 + rms * 0.02;      // track quiet
            double threshold = Math.max(floor * 2.0, 120.0);
            double target = rms < threshold ? 0.5 : 1.0;
            // fast close, slower open, both gradual: no boundary chatter
            double rate = target < gain ? 0.25 : 0.4;
            gain += (target - gain) * rate;
            for (int i = from; i < to; i++) out[i] = (short) (pcm[i] * gain);
        }
        return out;
    }
}
