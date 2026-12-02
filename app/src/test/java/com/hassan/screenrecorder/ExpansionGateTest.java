package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.junit.Test;

/** Streaming expander must be byte-identical to one-shot AudioMix.expand for any
 *  chunking: frames reassembled across boundaries, thresholds fixed, no gain resets. */
public class ExpansionGateTest {

    @Test
    public void identicalToOneShotForRandomChunkings() throws Exception {
        Random rnd = new Random(11);
        short[] pcm = new short[60_517]; // not frame-aligned
        for (int i = 0; i < pcm.length; i++) {
            // alternate loud and quiet stretches so both branches trigger
            pcm[i] = (short) ((i / 5000) % 2 == 0 ? rnd.nextInt(20000) - 10000 : rnd.nextInt(40) - 20);
        }
        double[] levels = AudioMix.expansionLevels(AudioMix.frameRms(pcm, 44100 / 50));
        short[] oneShot = AudioMix.expand(pcm, 44100);
        for (int window : new int[]{1, 5, 882, 4097, 60_517}) {
            ExpansionGate gate = new ExpansionGate(44100, levels[0], levels[1]);
            List<short[]> parts = new ArrayList<>();
            int[] total = {0};
            ExpansionGate.SampleSink sink = (buf, off, len) -> {
                parts.add(Arrays.copyOfRange(buf, off, off + len));
                total[0] += len;
            };
            for (int base = 0; base < pcm.length; base += window) {
                int len = Math.min(window, pcm.length - base);
                gate.accept(pcm, base, len, sink);
            }
            gate.finish(sink);
            short[] out = new short[total[0]];
            int pos = 0;
            for (short[] part : parts) { System.arraycopy(part, 0, out, pos, part.length); pos += part.length; }
            assertEquals("length, window " + window, pcm.length, out.length); // sample conservation
            assertArrayEquals("window " + window, oneShot, out);
        }
    }

    @Test
    public void trailingPartialFrameGetsGainFromItsRealCount() throws Exception {
        short[] pcm = new short[1000]; // 1 full frame (882) + 118 partial, all quiet
        Arrays.fill(pcm, (short) 30);
        ExpansionGate gate = new ExpansionGate(44100, 150.0, 1e9); // everything below threshold
        List<short[]> parts = new ArrayList<>();
        ExpansionGate.SampleSink sink = (buf, off, len) -> parts.add(Arrays.copyOfRange(buf, off, off + len));
        gate.accept(pcm, 0, pcm.length, sink);
        gate.finish(sink);
        int total = 0;
        for (short[] part : parts) {
            total += part.length;
            for (short v : part) assertEquals(7, v); // 30/4
        }
        assertEquals(1000, total);
    }
}
