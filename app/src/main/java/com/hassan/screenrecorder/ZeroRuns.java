package com.hassan.screenrecorder;

/** Counts runs of exact digital zero (default 1 ms or longer) in a PCM stream, across chunk boundaries. */
final class ZeroRuns {
    private final int minSamples;
    private final int sampleRate;
    private long current;
    long runs;
    long longestSamples;

    ZeroRuns(int sampleRate) { this.sampleRate = sampleRate; this.minSamples = Math.max(1, sampleRate / 1000); }

    void feed(short[] pcm, int len) {
        for (int i = 0; i < len; i++) {
            if (pcm[i] == 0) { current++; if (current == minSamples) runs++; if (current > longestSamples) longestSamples = current; }
            else current = 0;
        }
    }

    long longestMs() { return longestSamples * 1000L / sampleRate; }
}
