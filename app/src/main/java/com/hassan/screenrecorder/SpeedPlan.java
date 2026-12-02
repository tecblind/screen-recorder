package com.hassan.screenrecorder;

import java.util.Locale;

/** A user-typed playback speed for a NEW copy of a recording: 0.5 to 3, not 1. Parsing is
 *  forgiving about Arabic digits and separators and strict about everything else. */
public final class SpeedPlan {
    public static final double MIN = 0.5, MAX = 3.0;

    public static final class Invalid extends IllegalArgumentException {
        public Invalid(String m) { super(m); }
    }

    public final double speed;
    public final long totalUs;

    private SpeedPlan(double s, long total) { speed = s; totalUs = total; }

    public static double parse(String text) {
        if (text == null) throw new Invalid("اكتب السرعة، مثال: 1.5 أو 0.75");
        StringBuilder sb = new StringBuilder();
        for (char c : text.toCharArray()) {
            if (c >= '\u0660' && c <= '\u0669') sb.append((char) ('0' + (c - '\u0660')));
            else if (c >= '\u06F0' && c <= '\u06F9') sb.append((char) ('0' + (c - '\u06F0')));
            else if (c == '\u066B' || c == '\u060C' || c == ',') sb.append('.');
            else if (c == 'x' || c == 'X' || c == '\u00D7' || c == '*' || c == ' ' || c == '\u200F' || c == '\u200E') { /* skip */ }
            else sb.append(c);
        }
        String s = sb.toString();
        if (!s.matches("\\d+(\\.\\d+)?")) throw new Invalid("اكتب رقم بس للسرعة، مثال: 1.5 أو 0.75");
        return Double.parseDouble(s);
    }

    public static SpeedPlan of(double speed, long totalUs) {
        if (totalUs <= 0) throw new Invalid("مدة التسجيل غير معروفة");
        if (speed < MIN || speed > MAX) throw new Invalid("السرعة لازم تكون من 0.5 إلى 3");
        if (Math.abs(speed - 1.0) < 0.01) throw new Invalid("السرعة 1 لا تغير التسجيل");
        return new SpeedPlan(speed, totalUs);
    }

    public long resultUs() { return Math.round(totalUs / speed); }

    public String label() { return String.format(Locale.US, "%.2f", speed).replaceAll("0+$", "").replaceAll("\\.$", ""); }

    public String readBack() {
        return "ستُنشأ نسخة جديدة بسرعة ×" + label() + (speed > 1 ? " (أسرع)" : " (أبطأ)")
                + ". مدة النسخة تقريبًا " + TrimPlan.fmt(resultUs()) + " من " + TrimPlan.fmt(totalUs)
                + ". تبقى طبقة الصوت دون تغيير. يبقى الأصل دون تغيير. اضغط تأكيد للحفظ.";
    }
}
