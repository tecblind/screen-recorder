package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import org.junit.Test;

public class PicturePlanTest {
    @Test public void fillCoversFrameAndCentres() {
        PicturePlan p = PicturePlan.of(true, 1, 0, 0, 720, 1280, 4000, 3000);   // landscape photo on portrait frame
        assertEquals(1280 / 3000.0, p.scale, 1e-9);
        assertTrue(p.left <= 0 && p.top == 0);
        assertEquals(720, 4000 * p.scale + 2 * p.left, 1e-6);                 // centred horizontally
        assertTrue(p.visibleShare() < 1 && p.visibleShare() > 0.3);
    }

    @Test public void fitShowsWholePictureWithBars() {
        PicturePlan p = PicturePlan.of(false, 1, 0, 0, 720, 1280, 4000, 3000);
        assertEquals(720 / 4000.0, p.scale, 1e-9);
        assertEquals(0, p.left, 1e-9);
        assertTrue(p.top > 0);
        assertEquals(1.0, p.visibleShare(), 1e-9);
    }

    @Test public void fillNeverShowsBarsEvenWithBigOffset() {
        PicturePlan p = PicturePlan.of(true, 1, 100, -100, 720, 1280, 4000, 3000);
        assertEquals(0, p.left, 1e-6);                                         // pushed right: clamped at the left edge
        assertTrue(p.left + 4000 * p.scale >= 720 - 1e-6);
        assertTrue(p.top + 3000 * p.scale >= 1280 - 1e-6);
    }

    @Test public void zoomShrinksVisibleShare() {
        double a = PicturePlan.of(false, 1, 0, 0, 720, 1280, 3000, 3000).visibleShare();
        double b = PicturePlan.of(false, 3, 0, 0, 720, 1280, 3000, 3000).visibleShare();
        assertTrue(b < a);
    }

    @Test public void rejectsBadInput() {
        int[][] ok = {{720, 1280, 100, 100}};
        try { PicturePlan.of(true, 0.5, 0, 0, 720, 1280, 100, 100); fail(); } catch (PicturePlan.Invalid e) { }
        try { PicturePlan.of(true, 5, 0, 0, 720, 1280, 100, 100); fail(); } catch (PicturePlan.Invalid e) { }
        try { PicturePlan.of(true, 1, 101, 0, 720, 1280, 100, 100); fail(); } catch (PicturePlan.Invalid e) { }
        try { PicturePlan.of(true, 1, 0, 0, 0, 1280, 100, 100); fail(); } catch (PicturePlan.Invalid e) { }
        try { PicturePlan.of(true, 1, 0, 0, 720, 1280, 0, 100); fail(); } catch (PicturePlan.Invalid e) { }
        try { PicturePlan.of(true, Double.NaN, 0, 0, 720, 1280, 100, 100); fail(); } catch (PicturePlan.Invalid e) { }
    }

    @Test public void readBackMentionsModeAndDoesNotDescribeContent() {
        String t = PicturePlan.of(false, 1.5, 10, -20, 720, 1280, 4000, 3000).readBack(120_000_000L);
        assertTrue(t, t.contains("كاملة") && t.contains("2:00") && t.contains("1.5") && t.contains("بالمئة"));
    }

    @Test public void frameCount() {
        assertEquals(1200, PictureReplacer.frameCount(120_000_000L));
        assertEquals(2, PictureReplacer.frameCount(1000));
    }
}
