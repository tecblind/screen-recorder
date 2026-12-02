package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import org.junit.Before;
import org.junit.Test;

public class OpStateTest {
    @Before public void reset() { OpState.resetForTest(); }

    @Test public void onlyOneOperationAtATime() {
        assertTrue(OpState.begin("cleanup", null));
        assertFalse(OpState.begin("process", "u"));
        assertFalse(OpState.begin("cleanup", null));
        OpState.end("done");
        assertTrue(OpState.begin("process", "u"));
    }

    @Test public void processingTargetIsReportedOnlyWhileRunning() {
        assertFalse(OpState.processing("u"));
        OpState.begin("process", "u");
        assertTrue(OpState.processing("u"));
        assertFalse(OpState.processing("other"));
        OpState.end("x");
        assertFalse(OpState.processing("u"));
        assertFalse(OpState.busy());
    }

    @Test public void resultSurvivesScreenGoneAndListenerGetsLiveText() {
        OpState.begin("cleanup", null);
        OpState.end("تم");                       // no listener attached (screen rotated away)
        assertEquals("تم", OpState.last());
        final String[] got = {null};
        java.util.function.Consumer<String> l = m -> got[0] = m;
        OpState.listen(l);
        OpState.post("جاري");
        assertEquals("جاري", got[0]);
        OpState.unlisten(l);
        OpState.post("بعد");
        assertEquals("جاري", got[0]);
    }

    @Test public void oldResultIsOnlyShownToItsOwnAction() {
        OpState.begin("process", "u", "cut");
        OpState.end("تم القص");
        assertEquals("تم القص", OpState.lastFor("cut"));
        assertEquals("", OpState.lastFor("delete"));
        assertEquals("", OpState.lastFor("denoise"));
        OpState.begin("cleanup", "u", "delete");
        assertEquals("", OpState.lastFor("cut"));     // new operation clears the old text
        assertTrue(OpState.isTag("delete"));
        assertFalse(OpState.isTag("cut"));
    }
}
