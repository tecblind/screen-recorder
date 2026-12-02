package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/** Library label wording: the user's confirmed completed phrasing, with the weekday,
 *  date and 12-hour AM/PM time computed from the timestamp (never literal). */
@RunWith(RobolectricTestRunner.class)
public class FormatWhenTest {
    private static long at(int year, int month0, int day, int hour, int minute) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.clear();
        c.set(year, month0, day, hour, minute, 0);
        return c.getTimeInMillis();
    }

    @Test public void completedPhrasingWithComputedWeekday() {
        // 2026-11-25 is a Wednesday
        String s = MainActivity.formatWhen(at(2026, 10, 25, 16, 5));
        assertTrue(s, s.startsWith("تم تسجيل هذا الفيديو بتاريخ الأربعاء ٢٥ نوفمبر، الساعة "));
        assertTrue(s, s.endsWith(" مساءً"));
        assertTrue(s, s.contains("٤:٠٥"));
    }

    @Test public void morningAndNoonAndMidnightPeriods() {
        assertTrue(MainActivity.formatWhen(at(2026, 10, 25, 7, 30)).endsWith(" صباحًا"));
        assertTrue(MainActivity.formatWhen(at(2026, 10, 25, 0, 0)).contains("١٢:٠٠"));
        assertTrue(MainActivity.formatWhen(at(2026, 10, 25, 12, 0)).contains("١٢:٠٠ مساءً"));
        assertTrue(MainActivity.formatWhen(at(2026, 10, 25, 11, 59)).endsWith(" صباحًا"));
    }

    @Test public void differentDayGetsDifferentWeekday() {
        // 2026-11-24 is a Tuesday: weekday must follow the timestamp, not a fixed string
        assertTrue(MainActivity.formatWhen(at(2026, 10, 24, 16, 5)).contains("بتاريخ الثلاثاء ٢٤ نوفمبر"));
    }

    @Test public void unknownTimeFallsBack() {
        assertEquals("تسجيل", MainActivity.formatWhen(0));
    }
}
