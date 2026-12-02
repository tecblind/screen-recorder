package com.hassan.screenrecorder;

/** Which part of the recording gets the user's picture. Empty text means the whole recording; otherwise
 *  two typed times read by the same deterministic reader as trim ("من 0:30 إلى 1:10"). Pure, tested. */
public final class PictureRange {
    public final long startUs, endUs, totalUs;

    private PictureRange(long s, long e, long t) { startUs = s; endUs = e; totalUs = t; }

    public boolean whole() { return startUs <= 0 && endUs >= totalUs; }

    public static PictureRange of(String text, long totalUs) {
        if (totalUs <= 0) throw new PicturePlan.Invalid("مدة التسجيل غير معروفة");
        if (text == null || text.trim().isEmpty()) return new PictureRange(0, totalUs, totalUs);
        TrimCommandParser.Result r;
        try {
            r = TrimCommandParser.parse(text);
        } catch (IllegalArgumentException e) {
            throw new PicturePlan.Invalid(e.getMessage());
        }
        if (r.startUs >= totalUs) throw new PicturePlan.Invalid("وقت البداية بعد نهاية التسجيل، مدته " + TrimPlan.fmt(totalUs));
        if (r.endUs > totalUs + TrimPlan.END_SLACK_US) throw new PicturePlan.Invalid("وقت النهاية بعد نهاية التسجيل، مدته " + TrimPlan.fmt(totalUs));
        long e = Math.min(r.endUs, totalUs);
        if (e - r.startUs < 500_000) throw new PicturePlan.Invalid("المدى لازم يكون نص ثانية على الأقل");
        return new PictureRange(r.startUs, e, totalUs);
    }

    public boolean contains(long ptsUs) { return ptsUs >= startUs && ptsUs < endUs; }

    public String describe() {
        return whole() ? "طول التسجيل كله (" + TrimPlan.fmt(totalUs) + ")"
                : "من " + TrimPlan.fmt(startUs) + " إلى " + TrimPlan.fmt(endUs) + " فقط، وباقي التسجيل دون تغيير";
    }
}
