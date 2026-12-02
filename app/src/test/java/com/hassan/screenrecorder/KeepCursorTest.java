package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.junit.Test;

/** Streaming keep-map conservation: whatever the windowing, the sink receives exactly
 *  the kept ranges' samples, in order, with no gaps, overlaps, or zero padding.
 *  Replaces the old whole-file slice() clamp tests. */
public class KeepCursorTest {

    private static SilenceDetector.Range r(long s, long e) { return new SilenceDetector.Range(s, e); }

    /** Reference: concatenate clamped ranges from the whole buffer. */
    private static short[] reference(short[] pcm, List<SilenceDetector.Range> keep, int sr) {
        List<short[]> parts = new ArrayList<>();
        int total = 0;
        for (SilenceDetector.Range range : keep) {
            int from = (int) Math.max(0, Math.min(pcm.length, range.startUs * sr / 1_000_000L));
            int to = (int) Math.max(0, Math.min(pcm.length, range.endUs * sr / 1_000_000L));
            if (to > from) {
                parts.add(Arrays.copyOfRange(pcm, from, to));
                total += to - from;
            }
        }
        short[] out = new short[total];
        int pos = 0;
        for (short[] part : parts) { System.arraycopy(part, 0, out, pos, part.length); pos += part.length; }
        return out;
    }

    private static short[] streamed(short[] pcm, List<SilenceDetector.Range> keep, int sr, int window) throws Exception {
        KeepCursor cursor = new KeepCursor(keep, sr);
        List<short[]> parts = new ArrayList<>();
        int[] total = {0};
        long base = 0;
        while (base < pcm.length) {
            int len = (int) Math.min(window, pcm.length - base);
            short[] chunk = Arrays.copyOfRange(pcm, (int) base, (int) base + len);
            cursor.feedWindow(chunk, base, len, (buf, off, l) -> {
                parts.add(Arrays.copyOfRange(buf, off, off + l));
                total[0] += l;
            });
            base += len;
        }
        short[] out = new short[total[0]];
        int pos = 0;
        for (short[] part : parts) { System.arraycopy(part, 0, out, pos, part.length); pos += part.length; }
        return out;
    }

    @Test
    public void conservationAcrossRandomWindowings() throws Exception {
        Random rnd = new Random(42);
        int sr = 44100;
        short[] pcm = new short[100_000];
        for (int i = 0; i < pcm.length; i++) pcm[i] = (short) rnd.nextInt();
        List<SilenceDetector.Range> keep = Arrays.asList(
                r(0, 500_000), r(1_000_000, 1_500_000), r(1_900_000, 2_267_000));
        short[] expected = reference(pcm, keep, sr);
        for (int window : new int[]{1, 7, 882, 4096, 9999, 100_000}) {
            assertArrayEquals("window " + window, expected, streamed(pcm, keep, sr, window));
        }
    }

    @Test
    public void rangesBeyondStreamEndAreClampedWithNoTrailingPad() throws Exception {
        short[] pcm = new short[1000];
        Arrays.fill(pcm, (short) 7);
        List<SilenceDetector.Range> keep = Arrays.asList(r(0, 1_000_000)); // asks 44100 of 1000
        short[] out = streamed(pcm, keep, 44100, 512);
        assertEquals(1000, out.length);
        for (short v : out) assertEquals(7, v);
    }

    @Test
    public void rangeStartingBeyondStreamEndYieldsNothing() throws Exception {
        short[] pcm = new short[1000];
        short[] out = streamed(pcm, Arrays.asList(r(5_000_000, 6_000_000)), 44100, 512);
        assertEquals(0, out.length);
    }

    @Test
    public void emptyKeepListYieldsNothing() throws Exception {
        short[] out = streamed(new short[500], Arrays.asList(), 44100, 128);
        assertEquals(0, out.length);
    }
}
