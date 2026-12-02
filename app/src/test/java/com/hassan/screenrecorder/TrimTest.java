package com.hassan.screenrecorder;

import static org.junit.Assert.*;

import java.util.List;
import org.junit.Test;

public class TrimTest {
    private static final long S = 1_000_000L;

    @Test public void removeMiddleKeepsBothSides() {
        TrimPlan p = TrimPlan.of(TrimPlan.REMOVE, 10 * S, 25 * S, 60 * S);
        List<SilenceDetector.Range> k = p.keep;
        assertEquals(2, k.size());
        assertEquals(0, k.get(0).startUs); assertEquals(10 * S, k.get(0).endUs);
        assertEquals(25 * S, k.get(1).startUs); assertEquals(60 * S, k.get(1).endUs);
        assertEquals(45 * S, p.resultUs());
        assertTrue(p.readBack().contains("0:10") && p.readBack().contains("0:25") && p.readBack().contains("0:45"));
    }

    @Test public void removeFromStartOrToEndLeavesOneRange() {
        assertEquals(1, TrimPlan.of(TrimPlan.REMOVE, 0, 5 * S, 60 * S).keep.size());
        TrimPlan toEnd = TrimPlan.of(TrimPlan.REMOVE, 50 * S, 60 * S, 60 * S);
        assertEquals(1, toEnd.keep.size());
        assertEquals(50 * S, toEnd.resultUs());
        // an end a little past the real length means "to the end"
        assertEquals(50 * S, TrimPlan.of(TrimPlan.REMOVE, 50 * S, 60 * S + S / 2, 60 * S).resultUs());
    }

    @Test public void keepRangeIsOneRange() {
        TrimPlan p = TrimPlan.of(TrimPlan.KEEP, 65 * S, 130 * S, 300 * S);
        assertEquals(1, p.keep.size());
        assertEquals(65 * S, p.resultUs());
        assertTrue(p.readBack().contains("1:05") && p.readBack().contains("2:10"));
    }

    @Test public void badRangesAreRefusedWithAReason() {
        long[][] bad = {{-1, 5 * S}, {10 * S, 10 * S}, {20 * S, 10 * S}, {70 * S, 80 * S}, {5 * S, 90 * S}, {0, 60 * S}};
        for (long[] b : bad) {
            try {
                TrimPlan.of(TrimPlan.REMOVE, b[0], b[1], 60 * S);
                fail("accepted " + b[0] + "-" + b[1]);
            } catch (TrimPlan.Invalid e) {
                assertFalse(e.getMessage().isEmpty());
            }
        }
        // keeping the whole recording changes nothing
        try { TrimPlan.of(TrimPlan.KEEP, 0, 60 * S, 60 * S); fail(); } catch (TrimPlan.Invalid e) { }
        // result shorter than half a second
        try { TrimPlan.of(TrimPlan.KEEP, 10 * S, 10 * S + 100_000, 60 * S); fail(); } catch (TrimPlan.Invalid e) { }
        try { TrimPlan.of(0, S, 2 * S, 60 * S); fail(); } catch (TrimPlan.Invalid e) { }
    }

    @Test public void keepRangesFeedTheExistingTimeline() {
        TrimPlan p = TrimPlan.of(TrimPlan.REMOVE, 2 * S, 4 * S, 6 * S);
        long[] frames = {0, S, 2 * S, 3 * S, 4 * S, 5 * S};
        List<CutTimeline.OutFrame> out = CutTimeline.plan(frames, p.keep);
        long last = -1;
        for (CutTimeline.OutFrame f : out) { assertTrue(f.outPtsUs > last); last = f.outPtsUs; }
        assertEquals(4 * S, CutTimeline.totalKeptUs(p.keep));
        assertTrue(last < 4 * S);
    }

    private static void check(String text, int mode, long a, long b) {
        TrimCommandParser.Result r = TrimCommandParser.parse(text);
        assertEquals(text, mode, r.mode);
        assertEquals(text, a * S, r.startUs);
        assertEquals(text, b * S, r.endUs);
    }

    @Test public void parserReadsTheDocumentedShapes() {
        check("احذف من 10 إلى 25", TrimPlan.REMOVE, 10, 25);
        check("احذف من ١٠ إلى ٢٥", TrimPlan.REMOVE, 10, 25);       // Arabic-Indic digits
        check("من 1:05 لحد 2:10", 0, 65, 130);
        check("احتفظ من 0:30 الى 1:00", TrimPlan.KEEP, 30, 60);
        check("remove 0:10 to 0:25", TrimPlan.REMOVE, 10, 25);
        check("keep from 5 to 20 sec", TrimPlan.KEEP, 5, 20);
        check("احذف من دقيقة و5 ثوانٍ إلى 2 دقيقة", TrimPlan.REMOVE, 65, 120);
        check("احذف من 1 دقيقة و5 ثوانٍ الي دقيقتين", TrimPlan.REMOVE, 65, 120);
        check("شيل من عشرة الى خمسة وعشرين".replace("خمسة وعشرين", "25"), TrimPlan.REMOVE, 10, 25);
        check("احذف من 1:02:03 الى 1:02:30", TrimPlan.REMOVE, 3723, 3750);
    }

    @Test public void parserRefusesWhatItDoesNotUnderstand() {
        String[] bad = {"", "   ", "احذف", "احذف من 10", "احذف من 25 إلى 10", "احذف واحتفظ من 1 الى 5",
                "احذف من 1 الى 5 و من 10 الى 20", "كلام مش مفهوم"};
        for (String s : bad) {
            try { TrimCommandParser.parse(s); fail("accepted: " + s); }
            catch (TrimCommandParser.Unclear e) { assertFalse(e.getMessage().isEmpty()); }
        }
    }

    @Test public void countdownCycleAndDefault() {
        assertEquals(3, Prefs.nextCountdown(0));
        assertEquals(5, Prefs.nextCountdown(3));
        assertEquals(10, Prefs.nextCountdown(5));
        assertEquals(0, Prefs.nextCountdown(10));
        assertEquals(0, Prefs.nextCountdown(7));
    }
}
