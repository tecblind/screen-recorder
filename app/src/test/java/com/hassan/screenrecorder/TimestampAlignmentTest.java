package com.hassan.screenrecorder;

import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Regression: audio and video must share one time origin at start AND stay aligned
 * after a pause/resume, with the pause shift applied exactly once.
 */
public class TimestampAlignmentTest {
    private static final int SR = 44100;
    private static final int CHUNK = 2048;          // ~46.4 ms
    private static final long BASE = 0L; // zero-based origin shared by both tracks

    @Test
    public void audioAndVideoShareOriginAtStart() {
        AudioClock clock = new AudioClock(BASE, SR);
        PauseShifter video = new PauseShifter();
        long firstAudioPts = clock.nextPts(CHUNK);
        long firstVideoAdjusted = video.adjust(BASE); // first frame lands at base
        assertEquals(0, firstAudioPts);
        assertEquals(0, firstVideoAdjusted);
    }

    @Test
    public void originIsZero_notDeviceBootClock() {
        // Regression for the v0.1.0 defect: audio must not start at a nanoTime-boot-clock value.
        AudioClock clock = new AudioClock(0, SR);
        for (int i = 0; i < 100; i++) clock.nextPts(CHUNK);
        long pts = clock.nextPts(CHUNK);
        assertTrue("audio pts stay near zero, not a boot-clock base", pts < 10_000_000L);
    }

    @Test
    public void pauseResume_keepsAudioVideoAligned_shiftAppliedOnce() {
        AudioClock clock = new AudioClock(BASE, SR);
        PauseShifter video = new PauseShifter();

        // 3 seconds of audio capture (chunks of ~46.4 ms each)
        long audioPts = 0;
        while (audioPts < BASE + 3_000_000) {
            audioPts = clock.nextPts(CHUNK);
        }
        long lastAudioBeforePause = audioPts;
        assertTrue(lastAudioBeforePause < BASE + 3_100_000);

        // 2-second pause: video frames dropped, no audio fed
        video.beginPause(BASE + 3_000_000);
        assertTrue(video.inPause(BASE + 4_000_000)); // frame during pause dropped
        video.endPause(BASE + 5_000_000);
        assertEquals(2_000_000, video.currentShift()); // shift applied exactly once

        // First post-resume video frame lands at the pause point
        long videoAfter = video.adjust(BASE + 5_000_000);
        assertEquals(BASE + 3_000_000, videoAfter);

        // Audio resumes on its own continuous clock: next chunk right after the last pre-pause one
        long audioAfter = clock.nextPts(CHUNK);
        long gap = audioAfter - lastAudioBeforePause;
        long chunkUs = CHUNK * 1_000_000L / SR;
        assertTrue("audio continuous across pause", gap > 0 && gap <= 2 * chunkUs);

        // Post-resume audio and video are on the same timeline (within one chunk)
        assertTrue(Math.abs(audioAfter - videoAfter) <= 2 * chunkUs);
    }

    @Test
    public void secondPauseAccumulatesOnce_eachInterval() {
        PauseShifter video = new PauseShifter();
        video.beginPause(BASE + 1_000_000);
        video.endPause(BASE + 2_000_000);
        video.beginPause(BASE + 3_000_000);
        video.endPause(BASE + 3_500_000);
        assertEquals(1_500_000, video.currentShift());
        // a frame after both pauses shifts by the total, not double
        assertEquals(BASE + 2_500_000, video.adjust(BASE + 4_000_000));
    }
}
