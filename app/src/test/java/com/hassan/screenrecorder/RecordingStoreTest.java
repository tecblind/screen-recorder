package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import java.util.List;

/** One list entry per URI; a later publish updates a sweep-inserted placeholder. */
@RunWith(RobolectricTestRunner.class)
public class RecordingStoreTest {
    private static RecordingStore.Entry entry(String uri, long dur, long created, String status) {
        RecordingStore.Entry e = new RecordingStore.Entry();
        e.uri = uri; e.name = "تسجيل شاشة"; e.durationMs = dur; e.createdMs = created; e.status = status;
        return e;
    }

    @Test public void sameUriUpdatesInsteadOfDuplicating() {
        android.content.Context ctx = RuntimeEnvironment.getApplication();
        String uri = "content://media/external/video/media/999";
        RecordingStore.remove(ctx, uri);
        // sweep inserts a placeholder first (duration 0, recovered status)
        RecordingStore.add(ctx, entry(uri, 0, 1000, "مُسترجع من حفظ غير مكتمل"));
        // publish later writes the real metadata
        RecordingStore.add(ctx, entry(uri, 20400, 2000, null));
        List<RecordingStore.Entry> all = RecordingStore.list(ctx);
        int count = 0;
        RecordingStore.Entry found = null;
        for (RecordingStore.Entry e : all) if (uri.equals(e.uri)) { count++; found = e; }
        assertEquals(1, count);
        assertNotNull(found);
        assertEquals(20400, found.durationMs);
        assertEquals(2000, found.createdMs);
        assertNull(found.status);
        RecordingStore.remove(ctx, uri);
        for (RecordingStore.Entry e : RecordingStore.list(ctx)) assertFalse(uri.equals(e.uri));
    }

    @Test public void statusRoundTrips() {
        android.content.Context ctx = RuntimeEnvironment.getApplication();
        String uri = "content://media/external/video/media/998";
        RecordingStore.remove(ctx, uri);
        RecordingStore.add(ctx, entry(uri, 500, 3000, "قد يكون ناقصًا أو تالفًا"));
        for (RecordingStore.Entry e : RecordingStore.list(ctx)) {
            if (uri.equals(e.uri)) assertEquals("قد يكون ناقصًا أو تالفًا", e.status);
        }
        RecordingStore.remove(ctx, uri);
    }
}
