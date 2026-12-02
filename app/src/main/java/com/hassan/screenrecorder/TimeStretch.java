package com.hassan.screenrecorder;

import java.io.IOException;

/** Streaming pitch-preserving speed change for mono PCM (WSOLA: overlapping Hann windows whose
 *  start is nudged within a few milliseconds to the best waveform match). speed 2.0 plays twice as
 *  fast with the same pitch; 0.5 half speed. Pure code, unit-tested on the JVM; output length is
 *  about input/speed. */
public final class TimeStretch {
    static final int W = 1764, HS = W / 2, DELTA = 220, CORR = 441, DECIM = 4, STEP = 2;
    private static final float[] HANN = new float[W];
    static {
        for (int i = 0; i < W; i++) HANN[i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / W));
    }

    private final double speed;
    private final KeepCursor.SampleSink sink;
    private float[] in = new float[1 << 16];
    private long base;       // absolute index of in[0]
    private int len;         // valid samples in in[]
    private long frame;      // frames emitted
    private long prevStart = -1;
    private final float[] acc = new float[W];
    private final short[] out = new short[HS];
    private long emitted;

    public TimeStretch(double speed, KeepCursor.SampleSink sink) {
        if (!(speed >= 0.25 && speed <= 4.0)) throw new IllegalArgumentException("speed out of range");
        this.speed = speed;
        this.sink = sink;
    }

    public long emittedSamples() { return emitted; }

    public void feed(short[] buf, int off, int n) throws IOException {
        ensure(len + n);
        for (int i = 0; i < n; i++) in[len + i] = buf[off + i];
        len += n;
        process(false);
    }

    public void finish() throws IOException { process(true); }

    private void ensure(int need) {
        if (need > in.length) {
            float[] g = new float[Math.max(need, in.length * 2)];
            System.arraycopy(in, 0, g, 0, len);
            in = g;
        }
    }

    private float get(long abs) {
        long i = abs - base;
        if (i < 0) return 0;          // dropped history: never searched before the kept floor
        return i < len ? in[(int) i] : 0;
    }

    private void process(boolean fin) throws IOException {
        while (true) {
            long nominal = Math.round(frame * HS * speed);
            long total = base + len;
            if (fin) { if (nominal >= total) break; }
            else if (nominal + DELTA + W > total) break;
            long start;
            if (frame == 0) start = 0;
            else start = best(nominal);
            for (int i = 0; i < W; i++) acc[i] += get(start + i) * HANN[i];
            for (int i = 0; i < HS; i++) {
                float v = acc[i];
                out[i] = (short) Math.max(-32768, Math.min(32767, Math.round(v)));
            }
            System.arraycopy(acc, HS, acc, 0, W - HS);
            java.util.Arrays.fill(acc, W - HS, W, 0f);
            sink.accept(out, 0, HS);
            emitted += HS;
            prevStart = start;
            frame++;
            long floor = Math.min(prevStart + HS, Math.round(frame * HS * speed) - DELTA - 1);
            drop(floor);
        }
    }

    private long best(long nominal) {
        long t = prevStart + HS;   // where the previous frame would naturally continue
        long lo = Math.max(base, nominal - DELTA), hi = nominal + DELTA;
        long bestStart = Math.max(base, Math.min(nominal, hi));
        double bestScore = -Double.MAX_VALUE;
        for (long s = lo; s <= hi; s += STEP) {
            double sc = 0;
            for (int i = 0; i < CORR; i += DECIM) sc += get(t + i) * get(s + i);
            if (sc > bestScore) { bestScore = sc; bestStart = s; }
        }
        return bestStart;
    }

    private void drop(long floorAbs) {
        long d = floorAbs - base;
        if (d < (1 << 15)) return;
        int cut = (int) Math.min(d, len);
        System.arraycopy(in, cut, in, 0, len - cut);
        base += cut;
        len -= cut;
    }
}
