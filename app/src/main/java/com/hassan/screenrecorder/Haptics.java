package com.hassan.screenrecorder;

import android.content.Context;
import android.os.VibrationEffect;
import android.os.Vibrator;

/** Short vibration cues for start, pause, resume, saved and problem. Off switch in Settings. */
public final class Haptics {
    public static final int START = 0, PAUSE = 1, RESUME = 2, SAVED = 3, PROBLEM = 4;
    /** off/on pairs in ms, first value is the initial delay. START is one long buzz; others are counted pulses. */
    static final long[][] PATTERNS = {
            {0, 500},
            {0, 120},
            {0, 120, 90, 120},
            {0, 180, 100, 180, 100, 180},
            {0, 400, 150, 400},
    };

    private Haptics() { }

    public static long[] pattern(int kind) {
        return PATTERNS[kind].clone();
    }

    public static void pulse(Context ctx, int kind) {
        try {
            if (!Prefs.haptics(ctx)) return;
            Vibrator v = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null || !v.hasVibrator()) return;
            v.vibrate(VibrationEffect.createWaveform(PATTERNS[kind], -1));
        } catch (Exception ignored) {
            // a cue must never break recording
        }
    }
}
