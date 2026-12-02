package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import org.junit.Test;

public class DenoiserTest {
    @Test public void loudPassesQuietAttenuatedAcrossChunks() {
        Denoiser d = new Denoiser(44100);
        short[] loud = new short[2048];
        java.util.Arrays.fill(loud, (short) 8000);
        short[] quiet = new short[2048];
        java.util.Arrays.fill(quiet, (short) 60);
        for (int i = 0; i < 30; i++) d.process(quiet);      // let floor settle low
        short[] outQuiet = d.process(quiet);
        short[] outLoud = null;
        for (int i = 0; i < 4; i++) outLoud = d.process(loud); // gate reopens over a few frames
        assertTrue("loud passes mostly unchanged: " + outLoud[1000], outLoud[1000] > 5000);
        assertTrue("quiet attenuated: " + outQuiet[1000], Math.abs(outQuiet[1000]) < 60);
    }

    @Test public void gainRampsAndNeverOvershoots() {
        Denoiser d = new Denoiser(44100);
        short[] quiet = new short[2048];
        java.util.Arrays.fill(quiet, (short) 60);
        for (int i = 0; i < 10; i++) d.process(quiet);   // gate closes
        short[] in = new short[2048];
        java.util.Arrays.fill(in, (short) 4000);
        short[] first = d.process(in);
        assertTrue("reopens gradually, not instantly", first[0] < 3000);
        assertTrue("gain ramps within the chunk", first[2047] > first[0]);
        assertTrue(first[2047] <= 4000);                  // never overshoots input
        short[] later = d.process(in);
        assertTrue("converges toward full pass", later[2047] > 3200);
        assertTrue(later[2047] <= 4000);
    }
}
