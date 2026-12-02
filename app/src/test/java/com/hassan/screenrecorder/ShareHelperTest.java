package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import org.junit.Test;

/** Regression: share cache file names must be unique per attempt; a fixed name let a
 *  second share overwrite the file a still-open chooser was reading. */
public class ShareHelperTest {

    @Test
    public void cacheFileNamesDifferAcrossAttempts() {
        assertNotEquals(ShareHelper.cacheFileName(1000), ShareHelper.cacheFileName(1001));
    }

    @Test
    public void cacheFileNameIsAnMp4InExpectedShape() {
        assertEquals("screenrecorder-share-42.mp4", ShareHelper.cacheFileName(42));
    }

    @Test
    public void sweepDeletesOnlyStaleShareCopies() throws Exception {
        java.io.File dir = java.nio.file.Files.createTempDirectory("sharecache").toFile();
        java.io.File old = new java.io.File(dir, "screenrecorder-share-1.mp4");
        java.io.File fresh = new java.io.File(dir, "screenrecorder-share-2.mp4");
        java.io.File other = new java.io.File(dir, "other.txt");
        old.createNewFile(); fresh.createNewFile(); other.createNewFile();
        long now = System.currentTimeMillis();
        old.setLastModified(now - 7_200_000L);   // 2h old: swept
        fresh.setLastModified(now);               // fresh: kept
        ShareHelper.sweepShareCache(dir, now);
        assertFalse(old.exists());
        assertTrue(fresh.exists());
        assertTrue(other.exists());
    }
}
