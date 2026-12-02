package com.hassan.screenrecorder;

import static org.junit.Assert.*;

import org.junit.Test;

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner.class)
public class ShakeDetectorTest {
    @Test public void threeStrongJoltsInWindowTrigger() {
        ShakeDetector d = new ShakeDetector();
        assertFalse(d.feed(30f, 1000));
        assertFalse(d.feed(2f, 1100));    // swing back, between jolts
        assertFalse(d.feed(30f, 1300));
        assertTrue(d.feed(30f, 1600));
        assertFalse("must reset after firing", d.feed(30f, 1800));
    }

    @Test public void oneBumpOrNormalHandlingDoesNot() {
        ShakeDetector d = new ShakeDetector();
        for (long t = 0; t < 5000; t += 20) assertFalse(d.feed(9.81f + (t % 40 == 0 ? 3f : -3f), t));
        assertFalse(d.feed(40f, 6000));
        for (long t = 6020; t < 9000; t += 20) assertFalse(d.feed(9.8f, t));
    }

    @Test public void slowJoltsOutsideTheWindowDoNot() {
        ShakeDetector d = new ShakeDetector();
        assertFalse(d.feed(30f, 0));
        assertFalse(d.feed(30f, 1000));
        assertFalse(d.feed(30f, 2000));
        assertFalse(d.feed(30f, 3000));
    }

    @Test public void oneSwingCountsOnce() {
        ShakeDetector d = new ShakeDetector();
        assertFalse(d.feed(30f, 0));
        assertFalse(d.feed(32f, 20));     // same swing, within the minimum gap
        assertFalse(d.feed(31f, 40));
        assertFalse(d.feed(30f, 60));
    }

    @Test public void defaultIsOff() {
        assertFalse(Prefs.shakeStop(org.robolectric.RuntimeEnvironment.getApplication()));
    }
}
