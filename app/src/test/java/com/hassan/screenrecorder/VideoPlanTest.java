package com.hassan.screenrecorder;

import static org.junit.Assert.*;

import org.junit.Test;

public class VideoPlanTest {
    private static VideoPlan.Caps caps(final int maxW, final int maxH, final int maxBitrate) {
        return new VideoPlan.Caps() {
            @Override public boolean sizeSupported(int w, int h) { return w <= maxW && h <= maxH; }
            @Override public int clampBitrate(int b) { return Math.min(b, maxBitrate); }
        };
    }

    @Test public void levelsZeroToTwoKeepTheOldSizing() {
        VideoPlan d = VideoPlan.resolve(1, 720, 1600, caps(4096, 4096, 100_000_000));
        assertEquals(720, d.width);
        assertEquals((int) (1600L * 720 / 720) & ~15, d.height);
        assertEquals(6_000_000, d.bitrate);
        assertFalse(d.fellBack);
        VideoPlan low = VideoPlan.resolve(0, 1080, 2400, null);   // no encoder info: still works
        assertEquals(480, low.width);
        assertEquals(0, low.height % 16);
        assertEquals(3_000_000, low.bitrate);
    }

    @Test public void level3UsesRealSizeOnlyWhenTheScreenAndEncoderAllowIt() {
        VideoPlan p = VideoPlan.resolve(3, 1080, 2400, caps(4096, 4096, 20_000_000));
        assertFalse(p.fellBack);
        assertEquals(1072, p.width);                 // aligned down to 16
        assertEquals(0, p.height % 16);
        assertEquals(12_000_000, p.bitrate);
        // encoder says no: fall back to 720 at the high bitrate, and say so
        VideoPlan no = VideoPlan.resolve(3, 1080, 2400, caps(1280, 720, 20_000_000));
        assertTrue(no.fellBack);
        assertEquals(720, no.width);
        assertEquals(10_000_000, no.bitrate);
        // screen is 720 wide: no upscaling to 1080, falls back as well
        VideoPlan narrow = VideoPlan.resolve(3, 720, 1600, caps(4096, 4096, 20_000_000));
        assertTrue(narrow.fellBack);
        assertEquals(720, narrow.width);
        // unknown encoder info: no guess, fall back
        assertTrue(VideoPlan.resolve(3, 1080, 2400, null).fellBack);
    }

    @Test public void bitrateIsClampedToTheEncoderRange() {
        assertEquals(4_000_000, VideoPlan.resolve(1, 720, 1600, caps(4096, 4096, 4_000_000)).bitrate);
        // a throwing capability query never breaks the plan
        VideoPlan.Caps bad = new VideoPlan.Caps() {
            @Override public boolean sizeSupported(int w, int h) { throw new IllegalStateException(); }
            @Override public int clampBitrate(int b) { throw new IllegalStateException(); }
        };
        VideoPlan p = VideoPlan.resolve(3, 1080, 2400, bad);
        assertTrue(p.fellBack);
        assertEquals(10_000_000, p.bitrate);
    }
}
