package com.hassan.screenrecorder;

/** Pure shake recognizer: three strong, separate jolts within 1.5 seconds. One bump or the normal
 *  motion of holding a phone never reaches that. Fed with acceleration magnitude (m/s^2, gravity
 *  included) and a millisecond clock; no Android classes, so it is unit-tested on the JVM. */
public final class ShakeDetector {
    static final float GRAVITY = 9.81f;
    /** A jolt is a magnitude this far from gravity. */
    static final float JOLT = 14f;
    static final long MIN_GAP_MS = 150, WINDOW_MS = 1500;
    static final int NEEDED = 3;

    private final long[] times = new long[NEEDED];
    private int count;
    private long lastJolt = Long.MIN_VALUE / 2;

    /** Returns true once, when the third jolt of a shake arrives. */
    public boolean feed(float magnitude, long nowMs) {
        if (Math.abs(magnitude - GRAVITY) < JOLT) return false;
        if (nowMs - lastJolt < MIN_GAP_MS) return false;   // the same swing, not a new jolt
        lastJolt = nowMs;
        if (count == NEEDED) { System.arraycopy(times, 1, times, 0, NEEDED - 1); count--; }
        times[count++] = nowMs;
        if (count == NEEDED && nowMs - times[0] <= WINDOW_MS) { count = 0; return true; }
        return false;
    }

    public void reset() { count = 0; lastJolt = Long.MIN_VALUE / 2; }
}
