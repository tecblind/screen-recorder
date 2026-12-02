package com.hassan.screenrecorder;

/** RGB (ARGB ints) to 8-bit YUV 4:2:0 planes, BT.601 limited range. Pure and unit-tested. */
public final class Yuv {
    private Yuv() {}

    public static int y(int argb) {
        int r = (argb >> 16) & 255, g = (argb >> 8) & 255, b = argb & 255;
        return clamp(((66 * r + 129 * g + 25 * b + 128) >> 8) + 16);
    }

    public static int u(int r, int g, int b) { return clamp(((-38 * r - 74 * g + 112 * b + 128) >> 8) + 128); }

    public static int v(int r, int g, int b) { return clamp(((112 * r - 94 * g - 18 * b + 128) >> 8) + 128); }

    /** Returns {Y (w*h), U (w/2*h/2), V (w/2*h/2)}. w and h must be even. */
    public static byte[][] planes(int[] argb, int w, int h) {
        if (w % 2 != 0 || h % 2 != 0 || argb.length < w * h) throw new IllegalArgumentException("size");
        byte[] yp = new byte[w * h], up = new byte[w * h / 4], vp = new byte[w * h / 4];
        for (int j = 0; j < h; j++) for (int i = 0; i < w; i++) yp[j * w + i] = (byte) y(argb[j * w + i]);
        for (int j = 0; j < h / 2; j++) for (int i = 0; i < w / 2; i++) {
            int r = 0, g = 0, b = 0;
            for (int dj = 0; dj < 2; dj++) for (int di = 0; di < 2; di++) {
                int p = argb[(2 * j + dj) * w + 2 * i + di];
                r += (p >> 16) & 255; g += (p >> 8) & 255; b += p & 255;
            }
            up[j * (w / 2) + i] = (byte) u(r / 4, g / 4, b / 4);
            vp[j * (w / 2) + i] = (byte) v(r / 4, g / 4, b / 4);
        }
        return new byte[][] {yp, up, vp};
    }

    private static int clamp(int x) { return x < 0 ? 0 : Math.min(255, x); }
}
