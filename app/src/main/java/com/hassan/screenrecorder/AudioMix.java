package com.hassan.screenrecorder;

/** Pure PCM helpers, unit-tested on the JVM. */
public final class AudioMix {
    /** Sum two mono 16-bit PCM buffers with hard clamp. Length = max of the two. */
    public static short[] mixClamp(short[] a, short[] b) {
        int n = Math.max(a.length, b.length);
        short[] out = new short[n];
        for (int i = 0; i < n; i++) {
            int va = i < a.length ? a[i] : 0;
            int vb = i < b.length ? b[i] : 0;
            int s = va + vb;
            if (s > 32767) s = 32767;
            if (s < -32768) s = -32768;
            out[i] = (short) s;
        }
        return out;
    }

    /** Scales mono PCM by percent/100 with a hard clamp (no wrap-around). 100 returns the same array untouched. */
    public static short[] applyGain(short[] pcm, int percent) {
        if (percent == 100 || pcm == null) return pcm;
        short[] out = new short[pcm.length];
        for (int i = 0; i < pcm.length; i++) {
            int v = pcm[i] * percent / 100;
            if (v > 32767) v = 32767;
            if (v < -32768) v = -32768;
            out[i] = (short) v;
        }
        return out;
    }

    /** Interleaved stereo to mono (average L/R with clamp). */
    public static short[] downmixToMono(short[] stereo) {
        int n = stereo.length / 2;
        short[] out = new short[n];
        for (int i = 0; i < n; i++) {
            int s = (stereo[2 * i] + stereo[2 * i + 1]) / 2;
            out[i] = (short) s;
        }
        return out;
    }

    /** Whole-file frame RMS (20ms frames), shared by the one-shot and streaming paths. */
    public static double[] frameRms(short[] pcm, int frame) {
        int frames = (pcm.length + frame - 1) / frame;
        double[] rms = new double[frames];
        for (int f = 0; f < frames; f++) {
            int from = f * frame, to = Math.min(pcm.length, from + frame);
            double sum = 0;
            for (int i = from; i < to; i++) { double v = pcm[i]; sum += v * v; }
            rms[f] = Math.sqrt(sum / Math.max(1, to - from));
        }
        return rms;
    }

    /** [0]=threshold, [1]=contentCut from the whole-recording RMS distribution. */
    public static double[] expansionLevels(double[] rms) {
        double[] sorted = rms.clone();
        java.util.Arrays.sort(sorted);
        double floor = sorted[(int) (sorted.length * 0.2)];
        double content = sorted[Math.min(sorted.length - 1, (int) (sorted.length * 0.8))];
        return new double[]{Math.max(floor * 1.8, 150.0), content * 0.3};
    }

    /**
     * Downward expander (mild noise reduction): frames below an adaptive floor are
     * attenuated to 25%, frames above pass unchanged. Reduces hiss between speech
     * without pretending to be studio-grade separation. One-shot form; identical
     * output to the streaming ExpansionGate fed the same thresholds.
     */
    public static short[] expand(short[] pcm, int sampleRate) {
        if (pcm == null || pcm.length == 0) return pcm;
        double[] levels = expansionLevels(frameRms(pcm, sampleRate / 50));
        final short[] out = new short[pcm.length];
        final int[] pos = {0};
        ExpansionGate gate = new ExpansionGate(sampleRate, levels[0], levels[1]);
        ExpansionGate.SampleSink sink = (buf, off, len) -> {
            System.arraycopy(buf, off, out, pos[0], len);
            pos[0] += len;
        };
        try {
            gate.accept(pcm, 0, pcm.length, sink);
            gate.finish(sink);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e); // in-memory sink never throws
        }
        return out;
    }
}
