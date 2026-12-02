package com.hassan.screenrecorder;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Pure model of a user-chosen cut: keep one range, or remove one range. Produces the keep-range
 *  list the existing cut engine takes. Never touches the original; the caller always saves a copy. */
public final class TrimPlan {
    public static final int KEEP = 1, REMOVE = 2;
    /** Ends this far past the real length are treated as "to the end"; further is an error. */
    static final long END_SLACK_US = 1_000_000;
    /** A result shorter than this is refused (nothing playable). */
    static final long MIN_RESULT_US = 500_000;

    /** Thrown with a spoken Arabic reason. */
    public static final class Invalid extends IllegalArgumentException {
        public Invalid(String m) { super(m); }
    }

    public final int mode;
    public final long startUs, endUs, totalUs;
    public final List<SilenceDetector.Range> keep;

    private TrimPlan(int mode, long s, long e, long total, List<SilenceDetector.Range> keep) {
        this.mode = mode; this.startUs = s; this.endUs = e; this.totalUs = total; this.keep = keep;
    }

    public static TrimPlan of(int mode, long startUs, long endUs, long totalUs) {
        if (mode != KEEP && mode != REMOVE) throw new Invalid("اختر احذف أو احتفظ");
        if (totalUs <= 0) throw new Invalid("مدة التسجيل غير معروفة");
        if (startUs < 0) throw new Invalid("وقت البداية لا يمكن أن يكون سالبًا");
        if (endUs <= startUs) throw new Invalid("وقت النهاية لازم يكون بعد وقت البداية");
        if (startUs >= totalUs) throw new Invalid("وقت البداية بعد نهاية التسجيل، مدته " + fmt(totalUs));
        if (endUs > totalUs + END_SLACK_US) throw new Invalid("وقت النهاية بعد نهاية التسجيل، مدته " + fmt(totalUs));
        long e = Math.min(endUs, totalUs);
        List<SilenceDetector.Range> keep = new ArrayList<>();
        if (mode == KEEP) {
            keep.add(new SilenceDetector.Range(startUs, e));
        } else {
            if (startUs > 0) keep.add(new SilenceDetector.Range(0, startUs));
            if (e < totalUs) keep.add(new SilenceDetector.Range(e, totalUs));
        }
        long kept = CutTimeline.totalKeptUs(keep);
        if (kept < MIN_RESULT_US) throw new Invalid("ستكون النتيجة أقصر من نصف ثانية");
        if (kept >= totalUs) throw new Invalid("هذا المدى لا يغير التسجيل");
        return new TrimPlan(mode, startUs, e, totalUs, keep);
    }

    public long resultUs() { return CutTimeline.totalKeptUs(keep); }

    /** m:ss, or h:mm:ss from an hour up. */
    public static String fmt(long us) {
        long s = us / 1_000_000;
        if (s >= 3600) return String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60);
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    /** Read-back said before anything runs. */
    public String readBack() {
        String what = mode == REMOVE
                ? "سيُحذف من " + fmt(startUs) + " إلى " + fmt(endUs)
                : "سيُحتفظ بالمدى من " + fmt(startUs) + " إلى " + fmt(endUs) + " فقط";
        return what + ". مدة النسخة الجديدة " + fmt(resultUs()) + " من " + fmt(totalUs)
                + ". يبقى الأصل دون تغيير. اضغط تأكيد للحفظ.";
    }
}
