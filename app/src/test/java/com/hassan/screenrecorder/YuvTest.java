package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import org.junit.Test;

public class YuvTest {
    private static int u8(byte b) { return b & 255; }

    @Test public void blackWhiteGrey() {
        int[] px = new int[4];
        java.util.Arrays.fill(px, 0xFF000000);
        byte[][] k = Yuv.planes(px, 2, 2);
        assertEquals(16, u8(k[0][0])); assertEquals(128, u8(k[1][0])); assertEquals(128, u8(k[2][0]));
        java.util.Arrays.fill(px, 0xFFFFFFFF);
        byte[][] w = Yuv.planes(px, 2, 2);
        assertEquals(235, u8(w[0][0])); assertEquals(128, u8(w[1][0])); assertEquals(128, u8(w[2][0]));
    }

    @Test public void redHasHighV() {
        int[] px = new int[4];
        java.util.Arrays.fill(px, 0xFFFF0000);
        byte[][] r = Yuv.planes(px, 2, 2);
        assertTrue(u8(r[2][0]) > 200 && u8(r[1][0]) < 120);
    }

    @Test public void planeSizesAndOddSizeRejected() {
        byte[][] p = Yuv.planes(new int[8 * 6], 8, 6);
        assertEquals(48, p[0].length); assertEquals(12, p[1].length); assertEquals(12, p[2].length);
        try { Yuv.planes(new int[9], 3, 3); fail(); } catch (IllegalArgumentException e) { }
    }
}
