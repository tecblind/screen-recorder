package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import org.junit.Test;

public class PictureRangeTest {
    static final long T = 120_000_000L;

    @Test public void emptyMeansWhole() {
        PictureRange r = PictureRange.of("", T);
        assertTrue(r.whole()); assertTrue(r.contains(0)); assertTrue(r.contains(T - 1));
        assertTrue(r.describe().contains("2:00"));
    }

    @Test public void typedRange() {
        PictureRange r = PictureRange.of("من 0:30 إلى 1:10", T);
        assertFalse(r.whole());
        assertEquals(30_000_000L, r.startUs); assertEquals(70_000_000L, r.endUs);
        assertFalse(r.contains(29_999_999L)); assertTrue(r.contains(30_000_000L));
        assertTrue(r.contains(69_999_999L)); assertFalse(r.contains(70_000_000L));
        assertTrue(r.describe().contains("0:30") && r.describe().contains("1:10"));
    }

    @Test public void fullSpanTypedIsWhole() {
        assertTrue(PictureRange.of("من 0:00 إلى 2:00", T).whole());
    }

    @Test public void endSlackAndClamp() {
        assertEquals(T, PictureRange.of("من 1:00 إلى 2:00", T).endUs);
        assertEquals(T - 500_000L, PictureRange.of("من 1:00 إلى 2:00", T - 500_000L).endUs);
    }

    @Test public void rejects() {
        String[] bad = {"من 3:00 إلى 3:30", "من 1:00 إلى 5:00", "مش فاهم", "من 1:00 إلى 1:00", "من 1:00 إلى 1:00.2", "10"};
        for (String b : bad) {
            try { PictureRange.of(b, T); fail(b); } catch (PicturePlan.Invalid e) { assertFalse(b, e.getMessage().isEmpty()); }
        }
        try { PictureRange.of("", 0); fail(); } catch (PicturePlan.Invalid e) { }
    }
}
