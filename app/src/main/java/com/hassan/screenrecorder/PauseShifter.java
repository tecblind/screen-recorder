package com.hassan.screenrecorder;

/**
 * Timestamp bookkeeping for pause/resume. Pure logic, unit-tested.
 * While paused, captured frames are dropped; after resume, later timestamps are
 * shifted earlier by the total paused time so the file plays without freezes.
 */
public final class PauseShifter {
    private long shiftUs = 0;
    private long pauseStartUs = -1;

    public synchronized void beginPause(long nowUs) {
        if (pauseStartUs < 0) pauseStartUs = nowUs;
    }

    /** Ends the pause; returns the new total shift. */
    public synchronized long endPause(long nowUs) {
        if (pauseStartUs >= 0) {
            shiftUs += Math.max(0, nowUs - pauseStartUs);
            pauseStartUs = -1;
        }
        return shiftUs;
    }

    public synchronized boolean isPaused() { return pauseStartUs >= 0; }

    /** True when a frame with this original timestamp falls inside a pause and must be dropped. */
    public synchronized boolean inPause(long originalPtsUs) {
        return pauseStartUs >= 0 && originalPtsUs >= pauseStartUs;
    }

    /** Adjusted timestamp for a kept frame. */
    public synchronized long adjust(long originalPtsUs) {
        return originalPtsUs - shiftUs;
    }

    /** Shift applied while inside pause decisions for frames at/after resume. */
    public synchronized long currentShift() { return shiftUs; }
}
