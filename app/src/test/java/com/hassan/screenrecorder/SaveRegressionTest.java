package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import org.junit.Test;

/** Regression tests for the save bugs actually found in review. These cover the
 *  extracted decision points on the JVM; the full Service/MediaStore paths they are
 *  wired into are NOT executable here and remain device-unverified. */
public class SaveRegressionTest {

    // The re-entrant-stop deletion bug: a second stopRecording after publish must never
    // reach the delete; a genuinely failed pre-capture session may clean up its empty row.
    @Test public void deletionOnlyForUnfinalizedPreLiveFailure() {
        assertFalse(RecorderService.mayDeleteUnpublishedOutput(false, true));  // finalized: never delete
        assertFalse(RecorderService.mayDeleteUnpublishedOutput(true, false));  // live session: live path, never this branch
        assertFalse(RecorderService.mayDeleteUnpublishedOutput(true, true));
        assertTrue(RecorderService.mayDeleteUnpublishedOutput(false, false));  // pre-capture failure: empty row cleanup
    }

    // The active-sweep bug: while capturing or finalizing, pending rows must be excluded
    // entirely (previously the Long.MAX_VALUE cutoff admitted every pending row).
    @Test public void activeSweepExcludesPendingEntirely() {
        String[] q = MainActivity.sweepSelection(true, 1_700_000_000_000L);
        assertEquals("relative_path LIKE ? AND is_pending = 0", q[0]);
        assertEquals(2, q.length); // one arg only: no date branch at all
        assertFalse(q[0].contains("date_added"));
    }

    @Test public void idleSweepAdoptsOnlyStalePending() {
        long now = 1_700_000_000_000L;
        String[] q = MainActivity.sweepSelection(false, now);
        assertTrue(q[0].contains("is_pending = 0"));
        assertTrue(q[0].contains("is_pending = 1 AND date_added < ?"));
        assertEquals(String.valueOf(now / 1000 - 600), q[2]);
    }

    // Warning persistence: the entry status must reflect every failure class truthfully,
    // and success only when nothing failed and the pending flag cleared.
    @Test public void entryStatusPrecedence() {
        assertEquals("قد يكون ناقصًا أو تالفًا",
                RecorderService.computeEntryStatus(true, null, null, null, true));       // muxer finalize failed
        assertEquals("قد يكون ناقصًا أو تالفًا",
                RecorderService.computeEntryStatus(false, "خطأ", null, null, true));     // session error
        assertEquals("قد يكون ناقصًا أو تالفًا",
                RecorderService.computeEntryStatus(false, null, "فشل", null, true));     // file verification failed
        assertEquals("مشكلة في الصوت: توقف أحد مصادر الصوت أثناء التسجيل",
                RecorderService.computeEntryStatus(false, null, null, "توقف أحد مصادر الصوت أثناء التسجيل", true));
        assertEquals("حُفظ لكن قد لا يظهر في المعرض",
                RecorderService.computeEntryStatus(false, null, null, null, false));     // pending clear failed
        assertNull(RecorderService.computeEntryStatus(false, null, null, null, true));   // full success
    }
}
