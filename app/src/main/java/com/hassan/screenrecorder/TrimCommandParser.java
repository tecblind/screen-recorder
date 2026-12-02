package com.hassan.screenrecorder;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Deterministic typed-command reader for the trim screen. No AI, no network. Reads patterns like
 *  "احذف من 10 إلى 25", "من 1:05 لحد 2:10", "احتفظ من دقيقة و5 ثوانٍ إلى دقيقتين",
 *  "remove 0:10 to 0:25". Anything it does not recognise is refused with a plain message,
 *  never guessed. The caller reads the result back before anything runs. */
public final class TrimCommandParser {
    public static final class Result {
        public final int mode;        // TrimPlan.KEEP, TrimPlan.REMOVE, or 0 when the text names none
        public final long startUs, endUs;
        Result(int mode, long s, long e) { this.mode = mode; this.startUs = s; this.endUs = e; }
    }

    public static final class Unclear extends IllegalArgumentException {
        public Unclear(String m) { super(m); }
    }

    private static final Pattern TIME = Pattern.compile(
            "(\\d+):(\\d{1,2})(?::(\\d{1,2}))?"
            + "|(\\d+)\\s*(?:دقيقة|دقيقه|دقايق|دقائق|min|m)(?:\\s*و?\\s*(\\d+)\\s*(?:ثانية|ثانيه|ثوانٍ|ثوانى|ثوان|sec|s)?)?"
            + "|(\\d+)\\s*(?:ثانية|ثانيه|ثوانٍ|ثوانى|ثوان|sec|s)?");

    static String normalize(String in) {
        StringBuilder sb = new StringBuilder();
        for (char c : in.toCharArray()) {
            if (c >= '\u0660' && c <= '\u0669') sb.append((char) ('0' + (c - '\u0660')));
            else if (c >= '\u06F0' && c <= '\u06F9') sb.append((char) ('0' + (c - '\u06F0')));
            else if (c == '\u066B' || c == '\u060C' || c == '\u061B') sb.append(' ');
            else sb.append(c);
        }
        String s = sb.toString().toLowerCase(java.util.Locale.ROOT)
                .replace('\u0623', '\u0627').replace('\u0625', '\u0627').replace('\u0622', '\u0627')
                .replace('\u0629', '\u0647').replace('\u0649', '\u064A');
        s = s.replaceAll("[\\u064B-\\u0652\\u0640]", "");
        // a few spoken numbers, whole words only
        String[][] words = {{"عشره", "10"}, {"عشرين", "20"}, {"ثلاثين", "30"}, {"اربعين", "40"}, {"خمسين", "50"},
                {"ستين", "60"}, {"خمسه", "5"}, {"ستة", "6"}, {"سته", "6"}, {"سبعه", "7"}, {"ثمانيه", "8"}, {"تسعه", "9"},
                {"اربعه", "4"}, {"ثلاثه", "3"}, {"اتنين", "2"}, {"ثانيتين", "2 ثانيه"}, {"دقيقتين", "2 دقيقه"}, {"واحد", "1"}};
        for (String[] w : words) s = s.replaceAll("(?<![\\p{L}\\d])" + w[0] + "(?![\\p{L}\\d])", w[1]);
        // "دقيقة" with no number before it means one minute
        s = s.replaceAll("(?<!\\d)\\s+دقيقه(?![\\p{L}])", " 1 دقيقه");
        return s;
    }

    private static long toUs(Matcher m) {
        if (m.group(1) != null) {
            if (m.group(3) != null) {
                return ((Long.parseLong(m.group(1)) * 60 + Long.parseLong(m.group(2))) * 60 + Long.parseLong(m.group(3))) * 1_000_000L;
            }
            return (Long.parseLong(m.group(1)) * 60 + Long.parseLong(m.group(2))) * 1_000_000L;
        }
        if (m.group(4) != null) {
            long sec = Long.parseLong(m.group(4)) * 60 + (m.group(5) == null ? 0 : Long.parseLong(m.group(5)));
            return sec * 1_000_000L;
        }
        return Long.parseLong(m.group(6)) * 1_000_000L;
    }

    /** @throws Unclear with a spoken message when the text is not a recognised command. */
    public static Result parse(String raw) {
        if (raw == null || raw.trim().isEmpty()) throw new Unclear("اكتب الأمر أولًا، مثال: احذف من 10 إلى 25");
        String s = normalize(raw.trim());
        int mode = 0;
        boolean rm = s.matches("(?s).*(احذف|امسح|شيل|ازل|remove|delete|cut).*");
        boolean keep = s.matches("(?s).*(احتفظ|خلي|keep|trim).*");
        if (rm && keep) throw new Unclear("الأمر فيه احذف واحتفظ معًا. اكتب واحدة بس");
        if (rm) mode = TrimPlan.REMOVE; else if (keep) mode = TrimPlan.KEEP;
        Matcher m = TIME.matcher(s);
        long[] t = new long[3];
        int n = 0;
        while (m.find()) {
            if (n < 3) t[n] = toUs(m);
            n++;
        }
        if (n < 2) throw new Unclear("ما فهمتش الوقت. اكتب وقت البداية والنهاية، مثال: احذف من 10 إلى 25");
        if (n > 2) throw new Unclear("لقيت أكتر من وقتين. اكتب بداية ونهاية بس");
        if (t[1] <= t[0]) throw new Unclear("وقت النهاية لازم يكون بعد وقت البداية");
        return new Result(mode, t[0], t[1]);
    }
}
