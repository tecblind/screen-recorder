package com.hassan.screenrecorder;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public class SilenceDetectorTest {
    private static final int SR = 44100;

    private static short[] tone(int samples, int amp, double hz) {
        short[] out = new short[samples];
        for (int i = 0; i < samples; i++) {
            out[i] = (short) (amp * Math.sin(2 * Math.PI * hz * i / SR));
        }
        return out;
    }

    private static short[] concat(short[]... parts) {
        int n = 0;
        for (short[] p : parts) n += p.length;
        short[] out = new short[n];
        int pos = 0;
        for (short[] p : parts) { System.arraycopy(p, 0, out, pos, p.length); pos += p.length; }
        return out;
    }

    @Test
    public void twoSecondGap_producesTwoRanges() {
        short[] speech = tone(3 * SR, 12000, 300);
        short[] quiet = tone(2 * SR, 100, 300);
        short[] pcm = concat(speech, quiet, speech);
        List<SilenceDetector.Range> keep = SilenceDetector.defaults(SR).keepRanges(pcm);
        assertEquals(2, keep.size());
        // first range ends near 3s (plus padding), second starts near 5s (minus padding)
        assertTrue(keep.get(0).endUs < 3_300_000);
        assertTrue(keep.get(1).startUs > 4_700_000);
    }

    @Test
    public void shortGap_isBridged() {
        // 400ms gap below the 600ms minimum: kept as one range
        short[] speech = tone(2 * SR, 12000, 300);
        short[] gap = tone((int) (0.4 * SR), 100, 300);
        short[] pcm = concat(speech, gap, speech);
        List<SilenceDetector.Range> keep = SilenceDetector.defaults(SR).keepRanges(pcm);
        assertEquals(1, keep.size());
        assertEquals(0, keep.get(0).startUs);
        assertTrue(keep.get(0).endUs >= 4_300_000);
    }

    @Test
    public void allQuiet_returnsWholeFile() {
        short[] pcm = tone(2 * SR, 80, 300);
        List<SilenceDetector.Range> keep = SilenceDetector.defaults(SR).keepRanges(pcm);
        assertEquals(1, keep.size());
        assertEquals(0, keep.get(0).startUs);
    }

    @Test
    public void quietRecording_relativeThresholdStillWorks() {
        // Quiet recording: floor 300, speech 1500، fixed dB thresholds would fail this
        short[] speech = tone(2 * SR, 1500, 250);
        short[] quiet = tone(2 * SR, 300, 250);
        short[] pcm = concat(speech, quiet, speech);
        List<SilenceDetector.Range> keep = SilenceDetector.defaults(SR).keepRanges(pcm);
        assertEquals(2, keep.size());
    }

    @Test
    public void emptyInput_emptyResult() {
        assertTrue(SilenceDetector.defaults(SR).keepRanges(new short[0]).isEmpty());
    }
}
