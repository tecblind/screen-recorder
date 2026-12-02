package com.hassan.screenrecorder;

import org.junit.Test;
import static org.junit.Assert.*;

public class AudioMixTest {
    @Test
    public void mixClampsOverflow() {
        short[] a = {30000, 30000, -30000, -30000};
        short[] b = {10000, -10000, -10000, 10000};
        short[] out = AudioMix.mixClamp(a, b);
        assertEquals(32767, out[0]);
        assertEquals(20000, out[1]);
        assertEquals(-32768, out[2]);
        assertEquals(-20000, out[3]);
    }

    @Test
    public void mixUnequalLengths() {
        short[] out = AudioMix.mixClamp(new short[]{5, 5}, new short[]{1, 1, 1, 1});
        assertEquals(4, out.length);
        assertEquals(6, out[0]);
        assertEquals(1, out[3]);
    }

    @Test
    public void expandAttenuatesQuietFrames() {
        int sr = 44100;
        short[] pcm = new short[2 * sr];
        for (int i = 0; i < sr; i++) pcm[i] = (short) (12000 * Math.sin(2 * Math.PI * 300.0 * i / sr));
        for (int i = sr; i < 2 * sr; i++) pcm[i] = (short) (80 * Math.sin(2 * Math.PI * 300.0 * i / sr));
        short[] out = AudioMix.expand(pcm, sr);
        // loud first second passes unchanged, quiet second second attenuated
        assertEquals(pcm[sr / 2], out[sr / 2]);
        assertTrue(Math.abs(out[sr + sr / 2]) <= Math.abs(pcm[sr + sr / 2]) / 4 + 1);
    }

    @Test
    public void downmixAveragesChannels() {
        short[] stereo = {1000, 3000, -1000, -3000, 32767, 32767};
        short[] mono = AudioMix.downmixToMono(stereo);
        assertEquals(3, mono.length);
        assertEquals(2000, mono[0]);
        assertEquals(-2000, mono[1]);
        assertEquals(32767, mono[2]);
    }

    @Test
    public void expandKeepsAllLoud() {
        int sr = 44100;
        short[] pcm = new short[sr];
        for (int i = 0; i < sr; i++) pcm[i] = (short) (12000 * Math.sin(2 * Math.PI * 300.0 * i / sr));
        short[] out = AudioMix.expand(pcm, sr);
        assertArrayEquals(pcm, out);
    }
}
