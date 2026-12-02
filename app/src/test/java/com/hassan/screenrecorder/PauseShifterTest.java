package com.hassan.screenrecorder;

import org.junit.Test;
import static org.junit.Assert.*;

public class PauseShifterTest {
    @Test
    public void framesInPauseDropped_laterShifted() {
        PauseShifter s = new PauseShifter();
        s.beginPause(1_000_000);
        assertTrue(s.inPause(1_500_000));
        assertFalse(s.inPause(500_000));
        s.endPause(3_000_000); // 2s paused
        assertFalse(s.isPaused());
        assertEquals(2_000_000, s.currentShift());
        assertEquals(1_000_000, s.adjust(3_000_000)); // first post-resume frame lands at pause start
    }

    @Test
    public void twoPausesAccumulate() {
        PauseShifter s = new PauseShifter();
        s.beginPause(1_000_000);
        s.endPause(2_000_000);
        s.beginPause(5_000_000);
        s.endPause(6_500_000);
        assertEquals(2_500_000, s.currentShift());
        assertEquals(4_500_000, s.adjust(7_000_000));
    }

    @Test
    public void doubleBeginPauseIgnored() {
        PauseShifter s = new PauseShifter();
        s.beginPause(1_000_000);
        s.beginPause(1_500_000);
        s.endPause(2_000_000);
        assertEquals(1_000_000, s.currentShift());
    }
}
