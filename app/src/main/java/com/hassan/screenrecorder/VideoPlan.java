package com.hassan.screenrecorder;

/** Chooses the video size and bitrate for a quality level from the real display and what this
 *  device's H.264 encoder reports it supports. Pure logic; the encoder query is behind Caps so it is
 *  unit-tested on the JVM. Levels 0..2 keep the exact sizing the app always used (width fixed,
 *  height rounded down to a multiple of 16); level 3 (1080) is only used when the device reports it
 *  supports the size, never scales the picture up past the screen, and otherwise falls back to 720. */
public final class VideoPlan {
    public interface Caps {
        boolean sizeSupported(int width, int height);
        /** Clamp to the encoder's reported bitrate range. */
        int clampBitrate(int bitrate);
    }

    public final int width, height, bitrate;
    /** True when level 3 was asked for but the device or the screen did not allow it. */
    public final boolean fellBack;

    private VideoPlan(int w, int h, int b, boolean fb) { width = w; height = h; bitrate = b; fellBack = fb; }

    static int down16(int v) { return v & ~15; }

    public static VideoPlan resolve(int quality, int dispW, int dispH, Caps caps) {
        if (dispW <= 0 || dispH <= 0) { dispW = 720; dispH = 1600; }
        if (quality != 3) {
            int w = Prefs.videoWidth(quality);
            int h = (int) ((long) dispH * w / dispW) & ~15;
            return new VideoPlan(w, h, safeClamp(caps, Prefs.videoBitrate(quality)), false);
        }
        // 1080 level: never above the screen's own width, aligned to 16 for the encoder
        int w = down16(Math.min(1080, dispW));
        int h = down16((int) ((long) dispH * w / dispW));
        boolean ok = w >= 720 && h >= 16 && w > 720 && caps != null && safeSupported(caps, w, h);
        if (!ok) {
            int w7 = 720;
            int h7 = (int) ((long) dispH * w7 / dispW) & ~15;
            return new VideoPlan(w7, h7, safeClamp(caps, Prefs.videoBitrate(2)), true);
        }
        return new VideoPlan(w, h, safeClamp(caps, Prefs.videoBitrate(3)), false);
    }

    private static boolean safeSupported(Caps c, int w, int h) {
        try { return c.sizeSupported(w, h); } catch (Throwable t) { return false; }
    }

    private static int safeClamp(Caps c, int b) {
        if (c == null) return b;
        try { return c.clampBitrate(b); } catch (Throwable t) { return b; }
    }

    /** The device's first H.264 encoder, the one createEncoderByType picks; null when it cannot be read. */
    public static Caps deviceCaps() {
        try {
            android.media.MediaCodecList list = new android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS);
            for (android.media.MediaCodecInfo info : list.getCodecInfos()) {
                if (!info.isEncoder()) continue;
                for (String t : info.getSupportedTypes()) {
                    if (!android.media.MediaFormat.MIMETYPE_VIDEO_AVC.equalsIgnoreCase(t)) continue;
                    final android.media.MediaCodecInfo.VideoCapabilities vc =
                            info.getCapabilitiesForType(t).getVideoCapabilities();
                    return new Caps() {
                        @Override public boolean sizeSupported(int w, int h) { return vc.isSizeSupported(w, h); }
                        @Override public int clampBitrate(int b) { return vc.getBitrateRange().clamp(b); }
                    };
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }
}
