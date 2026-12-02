package com.hassan.screenrecorder;

/**
 * Audio presentation clock sharing the video's System.nanoTime-based origin.
 * Audio pts = session base + captured-sample time, so during a pause (no samples
 * fed) the audio timeline collapses exactly like the video's pause shift.
 * Pure logic, unit-tested against PauseShifter.
 */
public final class AudioClock {
    private long basePtsUs;
    private final int sampleRate;
    private long samples;

    public AudioClock(long basePtsUs, int sampleRate) {
        this.basePtsUs = basePtsUs;
        this.sampleRate = sampleRate;
    }

    /** Presentation time for the next chunk of n samples; advances the clock. */
    public synchronized long nextPts(int n) {
        long pts = basePtsUs + samples * 1_000_000L / sampleRate;
        samples += n;
        return pts;
    }

    public synchronized long samplesCaptured() { return samples; }

    /** PTS the next sample would get, without advancing. */
    public synchronized long peekPts() { return basePtsUs + samples * 1_000_000L / sampleRate; }

    /** Re-anchors the base so the NEXT pts equals nextPtsTarget, keeping the sample count. */
    public synchronized void rebase(long nextPtsTarget) {
        basePtsUs = nextPtsTarget - samples * 1_000_000L / sampleRate;
    }

    /** Advances by n samples without emitting (dropped audio: the hole keeps its timeline slot). */
    public synchronized void advance(int n) { samples += n; }
}
