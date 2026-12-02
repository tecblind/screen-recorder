package com.hassan.screenrecorder;

import java.util.Locale;

/** A user-typed target video bitrate (Mbps) for a NEW smaller copy. Pure and unit-tested. The size
 *  estimate is video at the target plus the untouched audio; it is an estimate, not a promise. */
public final class CompressPlan {
    public static final double MIN_MBPS = 0.3, MAX_MBPS = 12;
    static final long AUDIO_BPS = 96_000;

    public static final class Invalid extends IllegalArgumentException {
        public Invalid(String m) { super(m); }
    }

    public final double mbps;
    public final long durationUs, sizeBytes;

    private CompressPlan(double m, long d, long s) { mbps = m; durationUs = d; sizeBytes = s; }

    public static double parse(String text) { return SpeedPlan.parse(text); }

    public static CompressPlan of(double mbps, long durationUs, long sizeBytes) {
        if (durationUs <= 0 || sizeBytes <= 0) throw new Invalid("مدة أو حجم التسجيل غير معروف، ما أقدرش أضغط بأمان");
        if (mbps < MIN_MBPS || mbps > MAX_MBPS) throw new Invalid("اكتب رقم من 0.3 إلى 12 ميجابت");
        CompressPlan p = new CompressPlan(mbps, durationUs, sizeBytes);
        if (p.estimateBytes() >= sizeBytes * 0.9) throw new Invalid("الحجم المتوقع ليس أصغر بوضوح من الأصل. اكتب رقمًا أقل");
        return p;
    }

    public long targetBps() { return Math.round(mbps * 1_000_000); }

    public long estimateBytes() { return Math.round((targetBps() + AUDIO_BPS) / 8.0 * durationUs / 1_000_000.0); }

    public static String sizeText(long bytes) {
        double mb = bytes / 1048576.0;
        return String.format(Locale.US, "%.1f", mb) + " ميجابايت";
    }

    public String label() { return String.format(Locale.US, "%.2f", mbps).replaceAll("0+$", "").replaceAll("\\.$", ""); }

    public String readBack() {
        return "ستُنشأ نسخة جديدة بجودة فيديو " + label() + " ميجابت. الحجم الحالي " + sizeText(sizeBytes)
                + " والمتوقع حوالي " + sizeText(estimateBytes()) + " (تقدير). يُنسخ الصوت دون تغيير. يبقى الأصل دون تغيير. اضغط تأكيد للحفظ.";
    }
}
