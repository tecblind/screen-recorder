package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.Test;

public class EmergencyPolicyTest {
    @Test public void policy() {
        assertNull(EmergencyPolicy.reason(0, 5L << 30));
        assertNull(EmergencyPolicy.reason(2, -1));
        assertEquals(EmergencyPolicy.HOT, EmergencyPolicy.reason(3, 5L << 30));
        assertEquals(EmergencyPolicy.HOT, EmergencyPolicy.reason(5, 1));
        assertEquals(EmergencyPolicy.LOW_SPACE, EmergencyPolicy.reason(0, 50L << 20));
        assertNull(EmergencyPolicy.reason(0, 100L << 20));
    }

}
