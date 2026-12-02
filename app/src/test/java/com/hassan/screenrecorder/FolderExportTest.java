package com.hassan.screenrecorder;

import static org.junit.Assert.*;

import android.content.Context;
import java.util.Arrays;
import java.util.HashSet;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

@RunWith(RobolectricTestRunner.class)
public class FolderExportTest {
    @Test public void namesNeverOverwrite() {
        assertEquals("a.mp4", FolderExport.uniqueName("a", new HashSet<>()));
        assertEquals("a (2).mp4", FolderExport.uniqueName("a", new HashSet<>(Arrays.asList("a.mp4"))));
        assertEquals("a (3).mp4", FolderExport.uniqueName("a", new HashSet<>(Arrays.asList("a.mp4", "a (2).mp4"))));
    }

    @Test public void noFolderChosenIsSaidPlainlyAndCopyRefuses() {
        Context c = RuntimeEnvironment.getApplication();
        assertEquals(FolderExport.NONE, FolderExport.state(c));
        assertTrue(FolderExport.stateText(c).contains("لم يتم اختيار مجلد للنسخ"));
        try {
            FolderExport.copy(c, android.net.Uri.parse("content://x/y"), "n");
            fail("must refuse");
        } catch (java.io.IOException e) {
            assertTrue(e.getMessage().contains("لم يتم اختيار مجلد للنسخ"));
        }
    }

    @Test public void chosenButNotGrantedOrMissingIsUnavailableNotACrash() {
        Context c = RuntimeEnvironment.getApplication();
        Prefs.setExportTree(c, "content://com.android.externalstorage.documents/tree/ABCD-1234%3A");
        assertEquals(FolderExport.UNAVAILABLE, FolderExport.state(c));
        assertTrue(FolderExport.stateText(c).contains("غير متاح"));
        try {
            FolderExport.copy(c, android.net.Uri.parse("content://x/y"), "n");
            fail("must refuse");
        } catch (java.io.IOException e) {
            assertTrue(e.getMessage().contains("غير متاح"));
        }
    }
}
