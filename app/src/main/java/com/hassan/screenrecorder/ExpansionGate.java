package com.hassan.screenrecorder;

/**
 * Streaming form of AudioMix.expand: per-frame attenuation driven by whole-recording
 * thresholds computed in a first pass. Frames are reassembled across chunk boundaries
 * so the gain is applied to exactly the same 20ms frames as the one-shot version;
 * there is no per-block state to reset and no word-edge cuts (gain is constant within
 * a frame and frames are the same frames).
 * Pure JVM: unit-tested for exact equivalence with AudioMix.expand.
 */
public final class ExpansionGate {

    public interface SampleSink {
        void accept(short[] buf, int off, int len) throws java.io.IOException;
    }

    private final int frameSamples;
    private final double threshold;
    private final double contentCut;
    private final short[] carry;
    private int carryLen;

    /** threshold/contentCut from AudioMix.expansionLevels over the pass-1 RMS array. */
    public ExpansionGate(int sampleRate, double threshold, double contentCut) {
        this.frameSamples = sampleRate / 50;
        this.threshold = threshold;
        this.contentCut = contentCut;
        this.carry = new short[frameSamples];
    }

    private void emitFrame(short[] frame, int len, SampleSink sink) throws java.io.IOException {
        double sum = 0;
        for (int i = 0; i < len; i++) { double v = frame[i]; sum += v * v; }
        double rms = Math.sqrt(sum / Math.max(1, len));
        if (rms >= threshold || rms >= contentCut) {
            sink.accept(frame, 0, len); // loud enough: pass through unchanged
        } else {
            short[] out = new short[len];
            for (int i = 0; i < len; i++) out[i] = (short) (frame[i] / 4);
            sink.accept(out, 0, len);
        }
    }

    public void accept(short[] buf, int off, int len, SampleSink sink) throws java.io.IOException {
        int i = off;
        int end = off + len;
        while (i < end) {
            int room = frameSamples - carryLen;
            int take = Math.min(room, end - i);
            System.arraycopy(buf, i, carry, carryLen, take);
            carryLen += take;
            i += take;
            if (carryLen == frameSamples) {
                emitFrame(carry, frameSamples, sink);
                carryLen = 0;
            }
        }
    }

    /** Flush a trailing partial frame at stream end (gain from its real sample count). */
    public void finish(SampleSink sink) throws java.io.IOException {
        if (carryLen > 0) {
            emitFrame(carry, carryLen, sink);
            carryLen = 0;
        }
    }
}
