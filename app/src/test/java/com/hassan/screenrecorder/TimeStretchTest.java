package com.hassan.screenrecorder;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class TimeStretchTest {
    private static final int SR = 44100;

    private static short[] sine(double hz, double sec) {
        short[] s = new short[(int) (SR * sec)];
        for (int i = 0; i < s.length; i++) s[i] = (short) (12000 * Math.sin(2 * Math.PI * hz * i / SR));
        return s;
    }

    private static short[] run(short[] in, double speed, int chunk) throws Exception {
        final List<short[]> out = new ArrayList<>();
        TimeStretch ts = new TimeStretch(speed, (b, off, n) -> { short[] c = new short[n]; System.arraycopy(b, off, c, 0, n); out.add(c); });
        for (int i = 0; i < in.length; i += chunk) {
            int n = Math.min(chunk, in.length - i);
            ts.feed(in, i, n);
        }
        ts.finish();
        int tot = 0;
        for (short[] c : out) tot += c.length;
        short[] r = new short[tot];
        int p = 0;
        for (short[] c : out) { System.arraycopy(c, 0, r, p, c.length); p += c.length; }
        return r;
    }

    private static double zeroCrossHz(short[] s, int from, int to) {
        int z = 0;
        for (int i = from + 1; i < to; i++) if ((s[i - 1] < 0) != (s[i] < 0)) z++;
        return z / 2.0 / ((to - from) / (double) SR);
    }

    @Test public void fasterShortensAndKeepsPitch() throws Exception {
        short[] in = sine(440, 4);
        short[] o = run(in, 2.0, 4096);
        assertEquals(in.length / 2.0, o.length, SR * 0.15);
        assertEquals(440, zeroCrossHz(o, SR / 4, o.length - SR / 4), 15);
    }

    @Test public void slowerLengthensAndKeepsPitch() throws Exception {
        short[] in = sine(300, 3);
        short[] o = run(in, 0.5, 1000);
        assertEquals(in.length * 2.0, o.length, SR * 0.15);
        assertEquals(300, zeroCrossHz(o, SR / 4, o.length - SR / 4), 15);
    }

    @Test public void chunkSizeDoesNotChangeTheResult() throws Exception {
        short[] in = sine(500, 2);
        assertArrayEquals(run(in, 1.5, 700), run(in, 1.5, 8192));
    }

    @Test public void outputStaysInRangeAndLoudnessIsKept() throws Exception {
        short[] o = run(sine(440, 3), 1.25, 2048);
        int peak = 0;
        double sumsq = 0;
        for (int i = SR / 4; i < o.length - SR / 4; i++) { peak = Math.max(peak, Math.abs(o[i])); sumsq += (double) o[i] * o[i]; }
        assertTrue("peak " + peak, peak > 9000 && peak < 16000);
        double rms = Math.sqrt(sumsq / (o.length - SR / 2));
        assertEquals(12000 / Math.sqrt(2), rms, 1500);
    }

    @Test public void rejectsAbsurdSpeeds() {
        try { new TimeStretch(10, (b, o, n) -> { }); fail(); } catch (IllegalArgumentException expected) { }
    }

    @Test public void speedPlanParsingAndLimits() {
        assertEquals(1.5, SpeedPlan.parse("1.5"), 1e-9);
        assertEquals(1.5, SpeedPlan.parse("١٫٥"), 1e-9);
        assertEquals(2.0, SpeedPlan.parse("×2"), 1e-9);
        assertEquals(0.75, SpeedPlan.parse("0,75"), 1e-9);
        for (String bad : new String[]{"", "abc", "1.2.3", "-2", "اتنين"}) {
            try { SpeedPlan.parse(bad); fail(bad); } catch (SpeedPlan.Invalid expected) { }
        }
        for (double bad : new double[]{0.4, 3.5, 1.0}) {
            try { SpeedPlan.of(bad, 60_000_000L); fail("" + bad); } catch (SpeedPlan.Invalid expected) { }
        }
        SpeedPlan p = SpeedPlan.of(2.0, 120_000_000L);
        assertEquals(60_000_000L, p.resultUs());
        assertTrue(p.readBack(), p.readBack().contains("×2") && p.readBack().contains("1:00 من 2:00"));
        assertEquals(30_000L, PostProcessor.SpeedPlan_scale(60_000L, 2.0));
    }
}
