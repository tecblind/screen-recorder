package com.hassan.screenrecorder;

import static org.junit.Assert.*;

import org.junit.Test;

public class CompressPlanTest {
    @Test public void estimateAndReadBack() {
        // 10 min, 450 MB-ish source at ~6 Mbps; target 2 Mbps
        long dur = 600_000_000L, size = 480L * 1024 * 1024;
        CompressPlan p = CompressPlan.of(CompressPlan.parse("٢"), dur, size);
        assertEquals((2_000_000 + 96_000) / 8L * 600, p.estimateBytes());
        assertTrue(p.readBack(), p.readBack().contains("يبقى الأصل دون تغيير"));
        assertTrue(p.estimateBytes() < size);
    }

    @Test public void refusesRangesUnknownsAndNoRealShrink() {
        long dur = 60_000_000L, size = 45_000_000L;   // ~6 Mbps
        for (double bad : new double[]{0.1, 20}) {
            try { CompressPlan.of(bad, dur, size); fail("" + bad); } catch (CompressPlan.Invalid e) { }
        }
        try { CompressPlan.of(6, dur, size); fail("no shrink"); } catch (CompressPlan.Invalid e) { assertTrue(e.getMessage().contains("أصغر")); }
        try { CompressPlan.of(2, 0, size); fail(); } catch (CompressPlan.Invalid e) { }
        try { CompressPlan.of(2, dur, -1); fail(); } catch (CompressPlan.Invalid e) { }
        try { CompressPlan.parse("اتنين"); fail(); } catch (IllegalArgumentException e) { }
    }

    @Test public void durationCheckAcceptsCloseAndRejectsTruncated() {
        assertTrue(VideoCompressor.durationsMatch(60_000_000L, 59_900_000L));
        assertTrue(VideoCompressor.durationsMatch(10_000_000L, 10_400_000L));
        assertFalse(VideoCompressor.durationsMatch(60_000_000L, 30_000_000L));
        assertFalse(VideoCompressor.durationsMatch(60_000_000L, 0));
    }
}
