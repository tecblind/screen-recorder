package com.hassan.screenrecorder;

/** Spoken facts about a saved recording: length and size. Pure text, unit-tested on the JVM. */
public final class SaveSummary {
    private SaveSummary() { }

    public static String durationText(long ms) {
        long total = Math.max(0, (ms + 500) / 1000);
        long m = total / 60, s = total % 60;
        if (m == 0) return s + " ثانية";
        if (s == 0) return m + " دقيقة";
        return m + " دقيقة و" + s + " ثانية";
    }

    public static String sizeText(long bytes) {
        if (bytes < 0) return "";
        if (bytes < 1024L * 1024) return Math.max(1, (bytes + 512) / 1024) + " كيلوبايت";
        double mb = bytes / (1024.0 * 1024.0);
        if (mb < 100) return String.format(java.util.Locale.US, "%.1f", mb) + " ميجابايت";
        return Math.round(mb) + " ميجابايت";
    }

    /** "المدة 1 دقيقة و5 ثانية، الحجم 12.3 ميجابايت"; size part omitted when unknown; empty when length is unknown. */
    public static String text(long durationMs, long bytes) {
        if (durationMs <= 0) return "";
        String s = "المدة " + durationText(durationMs);
        String z = sizeText(bytes);
        return z.isEmpty() ? s : s + "، الحجم " + z;
    }
}
