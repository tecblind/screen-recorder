package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import java.util.Arrays;
import java.util.Random;
import org.junit.Test;

/** Streaming frame RMS must equal the one-shot computation for ANY chunking, and the
 *  sample count must be exact: detector ranges derived from it are then identical. */
public class RmsAccumulatorTest {

    @Test
    public void matchesOneShotRmsForRandomChunkings() {
        Random rnd = new Random(7);
        short[] pcm = new short[50_123]; // deliberately not frame-aligned
        for (int i = 0; i < pcm.length; i++) pcm[i] = (short) rnd.nextInt();
        SilenceDetector det = SilenceDetector.defaults(44100);
        double[] oneShot = det.frameRms(pcm);
        for (int window : new int[]{1, 3, 441, 882, 4096, 50_123}) {
            RmsAccumulator acc = new RmsAccumulator(44100);
            for (int base = 0; base < pcm.length; base += window) {
                int len = Math.min(window, pcm.length - base);
                acc.accept(pcm, base, len);
            }
            assertEquals(pcm.length, acc.totalSamples());
            assertArrayEquals(oneShot, acc.finish(), 1e-9);
        }
    }

    @Test
    public void derivedRangesEqualOneShotRanges() {
        Random rnd = new Random(9);
        short[] pcm = new short[88_200]; // 2s: loud first half, silent second half
        for (int i = 0; i < 44_100; i++) pcm[i] = (short) (rnd.nextInt(20000) - 10000);
        SilenceDetector det = SilenceDetector.defaults(44100);
        java.util.List<SilenceDetector.Range> a = det.keepRanges(pcm);
        RmsAccumulator acc = new RmsAccumulator(44100);
        for (int base = 0; base < pcm.length; base += 777) {
            acc.accept(pcm, base, Math.min(777, pcm.length - base));
        }
        java.util.List<SilenceDetector.Range> b = det.keepRangesFromRms(acc.finish(), acc.totalSamples());
        assertEquals(a.size(), b.size());
        for (int i = 0; i < a.size(); i++) {
            assertEquals(a.get(i).startUs, b.get(i).startUs);
            assertEquals(a.get(i).endUs, b.get(i).endUs);
        }
    }

    @Test
    public void trailingPartialFrameUsesItsRealCount() {
        short[] pcm = new short[1000]; // frame = 882; one full frame + 118 partial
        Arrays.fill(pcm, (short) 100);
        RmsAccumulator acc = new RmsAccumulator(44100);
        acc.accept(pcm, 0, pcm.length);
        double[] rms = acc.finish();
        assertEquals(2, rms.length);
        assertEquals(100.0, rms[0], 1e-6);
        assertEquals(100.0, rms[1], 1e-6);
    }
}
