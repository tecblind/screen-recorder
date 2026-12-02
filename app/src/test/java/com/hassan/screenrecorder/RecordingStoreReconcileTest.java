package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/**
 * Registry reconciliation (Gallery-deleted recordings): an entry is dropped ONLY when
 * it carries no status AND the probe confirmed ABSENT. PRESENT, UNKNOWN (any error,
 * permission problem, null cursor, pending/ambiguous row) and every status-bearing
 * entry are always kept; nothing is ever re-created and no file data is touched.
 */
public class RecordingStoreReconcileTest {

    private static List<String> uris(String... u) { return Arrays.asList(u); }
    private static List<String> statuses(String... s) { return Arrays.asList(s); }
    private static List<RecordingStore.Existence> probes(RecordingStore.Existence... e) {
        return Arrays.asList(e);
    }

    @Test
    public void confirmedAbsentWithoutStatusIsRemoved() {
        List<String> removals = RecordingStore.selectRemovals(
                uris("u1", "u2", "u3"),
                statuses(null, null, null),
                probes(RecordingStore.Existence.PRESENT, RecordingStore.Existence.ABSENT,
                        RecordingStore.Existence.PRESENT));
        assertEquals(Arrays.asList("u2"), removals);
    }

    @Test
    public void unknownProbeKeepsEntry() {
        // UNKNOWN covers transient errors, permission problems, null cursor, pending ambiguity
        List<String> removals = RecordingStore.selectRemovals(
                uris("u1", "u2"),
                statuses(null, null),
                probes(RecordingStore.Existence.UNKNOWN, RecordingStore.Existence.ABSENT));
        assertEquals(Arrays.asList("u2"), removals);
    }

    @Test
    public void statusBearingEntryIsNeverRemoved() {
        // publish-failure / recovered-incomplete entries stay even when the probe says ABSENT
        List<String> removals = RecordingStore.selectRemovals(
                uris("u1", "u2"),
                statuses("قد يكون ناقصًا أو تالفًا", null),
                probes(RecordingStore.Existence.ABSENT, RecordingStore.Existence.ABSENT));
        assertEquals(Arrays.asList("u2"), removals);
    }

    @Test
    public void allPresentRemovesNothing() {
        assertTrue(RecordingStore.selectRemovals(
                uris("u1", "u2"),
                statuses(null, null),
                probes(RecordingStore.Existence.PRESENT, RecordingStore.Existence.PRESENT)).isEmpty());
    }

    @Test
    public void emptyRegistryRemovesNothing() {
        assertTrue(RecordingStore.selectRemovals(
                Arrays.<String>asList(), Arrays.<String>asList(),
                Arrays.<RecordingStore.Existence>asList()).isEmpty());
    }
}
