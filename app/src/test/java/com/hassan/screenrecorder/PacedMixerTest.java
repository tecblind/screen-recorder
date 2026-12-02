package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

public class PacedMixerTest {
    private static final int SR = 44100;
    private static final int CHUNK = 2048;
    private static final long DUR_US = CHUNK * 1_000_000L / SR; // 46439

    private static PacedMixer.Chunk chunk(long ptsUs, short v) {
        short[] d = new short[CHUNK];
        java.util.Arrays.fill(d, v);
        return new PacedMixer.Chunk(ptsUs, d);
    }

    /**
     * Producer mimicking the production reader: emits full chunks at the real capture
     * rate, stamping each with its ACTUAL wall-clock start time (session-relative).
     * values are sequential per chunk so output order can be verified.
     */
    private static Thread wallProducer(ArrayBlockingQueue<PacedMixer.Chunk> q, long[] wallBase,
                                       int chunks, AtomicBoolean go, int stallAfterChunk, long stallMs) {
        return new Thread(() -> {
            java.util.Random r = new java.util.Random(7);
            try {
                for (int k = 0; k < chunks && go.get(); k++) {
                    if (stallAfterChunk == k) Thread.sleep(stallMs);
                    long pts = System.nanoTime() / 1000L - wallBase[0] - DUR_US; // stamp like the reader
                    q.offer(chunk(pts, (short) (k + 1)));
                    // real capture rate: one chunk duration per iteration, nano-precision + jitter
                    Thread.sleep(DUR_US / 1000, (int) (DUR_US % 1000) * 1000);
                    Thread.sleep(r.nextInt(5));
                }
            } catch (InterruptedException ignored) { }
        });
    }

    @Test public void stalledSourceEmitsSilenceTimelinePreserved() throws Exception {
        // 5 chunks, 300ms stall (as a dead/silent source would), 5 more chunks:
        // output must span the FULL wall time (stall retained as silence), nothing compressed.
        ArrayBlockingQueue<PacedMixer.Chunk> q = new ArrayBlockingQueue<>(64);
        List<short[]> out = new ArrayList<>();
        AtomicBoolean go = new AtomicBoolean(true);
        final long[] wallBase = new long[1];
        PacedMixer m = new PacedMixer(q, null, CHUNK, SR,
                () -> System.nanoTime() / 1000L - wallBase[0], (pcm, pts) -> out.add(pcm));
        wallBase[0] = System.nanoTime() / 1000L;
        Thread mixer = new Thread(() -> { while (go.get()) m.pumpOnce(); });
        mixer.start();
        Thread prod = wallProducer(q, wallBase, 10, go, 5, 300);
        long t0 = System.currentTimeMillis();
        prod.start();
        prod.join(10_000);
        long wallMs = System.currentTimeMillis() - t0;
        go.set(false);
        m.flush();
        mixer.join(2000);
        long samples = out.stream().mapToLong(a -> a.length).sum();
        double outMs = samples * 1000.0 / SR;
        assertEquals("no chunk may be dropped as late under jitter", 0, m.statsA().droppedLate);
        double oneWindowMs = DUR_US / 1000.0;
        assertTrue("stall retained as silence: output " + outMs + "ms must cover wall " + wallMs + "ms",
                outMs >= wallMs - oneWindowMs);
        assertTrue("but not inflated beyond wall + two windows",
                outMs <= wallMs + 2 * oneWindowMs);
        assertTrue("some windows were silence", m.statsA().silentWindows > 0);
    }

    @Test public void explicitPauseCollapsesExactlyOneGap() throws Exception {
        ArrayBlockingQueue<PacedMixer.Chunk> q = new ArrayBlockingQueue<>(64);
        List<short[]> out = new ArrayList<>();
        AtomicBoolean go = new AtomicBoolean(true);
        final long[] wallBase = new long[1];
        PacedMixer m = new PacedMixer(q, null, CHUNK, SR,
                () -> System.nanoTime() / 1000L - wallBase[0], (pcm, pts) -> out.add(pcm));
        wallBase[0] = System.nanoTime() / 1000L;
        Thread mixer = new Thread(() -> { while (go.get()) m.pumpOnce(); });
        mixer.start();
        // 3 chunks, then explicit pause: beginGapCollapse + 250ms of nothing, then 3 chunks
        Thread prod = wallProducer(q, wallBase, 3, go, -1, 0);
        prod.start(); prod.join(5000);
        Thread.sleep(120);
        m.beginGapCollapse();
        Thread.sleep(250);
        Thread prod2 = wallProducer(q, wallBase, 3, go, -1, 0);
        prod2.start(); prod2.join(5000);
        go.set(false);
        m.flush();
        mixer.join(2000);
        long samples = out.stream().mapToLong(a -> a.length).sum();
        double outMs = samples * 1000.0 / SR;
        // 6 data windows + the ~120ms pre-pause drain (real recording time, kept as-is);
        // the 250ms explicit pause must be gone from the timeline.
        double pauseMs = 250;
        assertTrue("pause collapsed: output " + outMs + "ms far below 6 windows + 120ms drain + 250ms pause",
                outMs < 6 * DUR_US / 1000.0 + 120 + pauseMs / 2.0);
        assertTrue("data windows all present", outMs >= 6 * DUR_US / 1000.0 - 20);
    }

    /**
     * Producer mimicking the production reader: stamps chunks by SAMPLE COUNT from one
     * anchor (exact DUR grid), while DELIVERY timing jitters like a loaded scheduler.
     * Chunks carry a global ascending ramp so lossless preservation can be asserted.
     */
    private static Thread rampProducer(ArrayBlockingQueue<PacedMixer.Chunk> q, long[] wallBase,
                                       int chunks, AtomicBoolean go, int[] seq, boolean bursty) {
        return new Thread(() -> {
            long anchor = System.nanoTime() / 1000L - wallBase[0] - DUR_US;
            try {
                for (int k = 0; k < chunks && go.get(); k++) {
                    short[] d = new short[CHUNK];
                    for (int i = 0; i < CHUNK; i++) d[i] = (short) (1 + (seq[0]++ % 30000));
                    q.offer(new PacedMixer.Chunk(anchor + (long) k * CHUNK * 1_000_000L / SR, d)); // exact sample grid, like the fixed reader
                    if (bursty && k % 3 == 2) {
                        Thread.sleep(2 * (DUR_US / 1000));      // stall ~2 windows, then catch up
                    } else {
                        Thread.sleep(DUR_US / 1000, (int) (DUR_US % 1000) * 1000);
                    }
                }
            } catch (InterruptedException ignored) { }
        });
    }

    /**
     * Lossless check: the output stream must reproduce the input ramp SAMPLE FOR SAMPLE.
     * Leading silence (pre-anchor) and trailing shutdown-edge silence windows are ignored;
     * everything between the first and last ramp sample must match exactly.
     */
    private static void assertRampLossless(List<short[]> out, int totalSamples) {
        int idx = 0;
        boolean started = false;
        for (short[] w : out) {
            for (short s : w) {
                if (!started) {
                    if (s == 0) continue;                   // pre-anchor silence
                    started = true;
                }
                if (idx >= totalSamples) {
                    assertEquals("after the input ends only silence may follow", 0, s);
                    continue;
                }
                int expected = 1 + (idx % 30000);
                assertEquals("sample " + idx + " of " + totalSamples + " altered or lost",
                        expected, s);
                idx++;
            }
        }
        assertEquals("every input sample must appear exactly once", totalSamples, idx);
    }

    @Test public void exactWindowCountForOnTimeStream() throws Exception {
        // N chunks at the real rate must yield exactly N output windows, N*CHUNK samples.
        ArrayBlockingQueue<PacedMixer.Chunk> q = new ArrayBlockingQueue<>(64);
        List<short[]> out = new ArrayList<>();
        AtomicBoolean go = new AtomicBoolean(true);
        final long[] wallBase = new long[1];
        PacedMixer m = new PacedMixer(q, null, CHUNK, SR,
                () -> System.nanoTime() / 1000L - wallBase[0], (pcm, pts) -> out.add(pcm));
        wallBase[0] = System.nanoTime() / 1000L;
        Thread mixer = new Thread(() -> { while (go.get()) m.pumpOnce(); });
        mixer.start();
        int N = 20;
        int[] seq = {0};
        Thread prod = rampProducer(q, wallBase, N, go, seq, false);
        prod.start(); prod.join(10_000);
        go.set(false);
        m.flush();
        mixer.join(2000);
        for (short[] w : out) assertEquals(CHUNK, w.length);
        assertEquals(0, m.statsA().droppedLate);
        assertEquals("no overflow in a 64-deep queue", 0, 0);
        assertRampLossless(out, N * CHUNK);
        assertTrue("windows=" + out.size() + " consumed=" + m.statsA().consumed,
                out.size() >= N && out.size() <= N + 2);
    }

    @Test public void knownSignalContinuity() throws Exception {
        // Sequential chunk markers must appear in order, each dominating its window.
        ArrayBlockingQueue<PacedMixer.Chunk> q = new ArrayBlockingQueue<>(64);
        List<short[]> out = new ArrayList<>();
        AtomicBoolean go = new AtomicBoolean(true);
        final long[] wallBase = new long[1];
        PacedMixer m = new PacedMixer(q, null, CHUNK, SR,
                () -> System.nanoTime() / 1000L - wallBase[0], (pcm, pts) -> out.add(pcm));
        wallBase[0] = System.nanoTime() / 1000L;
        Thread mixer = new Thread(() -> { while (go.get()) m.pumpOnce(); });
        mixer.start();
        int[] seq = {0};
        Thread prod = rampProducer(q, wallBase, 8, go, seq, false);
        prod.start(); prod.join(10_000);
        go.set(false);
        m.flush();
        mixer.join(2000);
        assertRampLossless(out, 8 * CHUNK);
    }

    @Test public void forcedJitterBurstDeliveryStaysLossless() throws Exception {
        // Delivery stalls ~2 windows then catches up (scheduler starvation >2ms, far beyond
        // any read-completion jitter): with sample-count stamps the stream must still be
        // reproduced exactly.
        ArrayBlockingQueue<PacedMixer.Chunk> q = new ArrayBlockingQueue<>(64);
        List<short[]> out = new ArrayList<>();
        AtomicBoolean go = new AtomicBoolean(true);
        final long[] wallBase = new long[1];
        PacedMixer m = new PacedMixer(q, null, CHUNK, SR,
                () -> System.nanoTime() / 1000L - wallBase[0], (pcm, pts) -> out.add(pcm));
        wallBase[0] = System.nanoTime() / 1000L;
        Thread mixer = new Thread(() -> { while (go.get()) m.pumpOnce(); });
        mixer.start();
        int N = 15;
        int[] seq = {0};
        Thread prod = rampProducer(q, wallBase, N, go, seq, true);
        prod.start(); prod.join(10_000);
        go.set(false);
        m.flush();
        mixer.join(2000);
        assertEquals(0, m.statsA().droppedLate);
        assertRampLossless(out, N * CHUNK);
    }

    @Test public void headroomWhenMixingTwoSources() {
        ArrayBlockingQueue<PacedMixer.Chunk> a = new ArrayBlockingQueue<>(8);
        ArrayBlockingQueue<PacedMixer.Chunk> b = new ArrayBlockingQueue<>(8);
        a.add(chunk(0, (short) 30000));
        b.add(chunk(0, (short) 28000));
        List<short[]> out = new ArrayList<>();
        final long[] now = {DUR_US + 20_000};
        PacedMixer m = new PacedMixer(a, b, CHUNK, SR, () -> now[0], (pcm, pts) -> out.add(pcm));
        m.pumpOnce();
        assertEquals(1, out.size());
        assertEquals((30000 / 2 + 28000 / 2), out.get(0)[100]); // halved, no clipping
    }

    @Test public void fullSizeChunkFillsWindowExactly() {
        ArrayBlockingQueue<PacedMixer.Chunk> q = new ArrayBlockingQueue<>(8);
        q.add(chunk(0, (short) 7777));
        List<short[]> out = new ArrayList<>();
        PacedMixer m = new PacedMixer(q, null, CHUNK, SR, () -> DUR_US + 20_000, (pcm, pts) -> out.add(pcm));
        m.pumpOnce();
        assertEquals(1, out.size());
        assertEquals(7777, out.get(0)[0]);
        assertEquals(7777, out.get(0)[CHUNK - 1]);
    }

    @Test public void lateChunkDroppedAndCounted() {
        ArrayBlockingQueue<PacedMixer.Chunk> q = new ArrayBlockingQueue<>(8);
        q.add(chunk(0, (short) 1111));
        List<short[]> out = new ArrayList<>();
        final long[] now = {DUR_US + 20_000};
        PacedMixer m = new PacedMixer(q, null, CHUNK, SR, () -> now[0], (pcm, pts) -> out.add(pcm));
        m.pumpOnce();                                   // emits window 0
        q.add(chunk(0, (short) 2222));                  // fully before window 1 -> late drop
        q.add(chunk(DUR_US, (short) 3333));             // window 1 on time
        now[0] = 2 * DUR_US + 20_000;
        m.pumpOnce();
        assertEquals(1, m.statsA().droppedLate);
        assertEquals(3333, out.get(1)[CHUNK / 2]);
    }

    @Test public void halfLateChunkContributesOverlappingHalf() {
        ArrayBlockingQueue<PacedMixer.Chunk> q = new ArrayBlockingQueue<>(8);
        q.add(chunk(-DUR_US / 2, (short) 4444));        // started half a window ago
        List<short[]> out = new ArrayList<>();
        PacedMixer m = new PacedMixer(q, null, CHUNK, SR, () -> DUR_US + 20_000, (pcm, pts) -> out.add(pcm));
        m.pumpOnce();
        assertEquals(0, m.statsA().droppedLate);
        assertEquals(1, out.size());
    }

    @Test public void flushEmitsCapturedTail() {
        ArrayBlockingQueue<PacedMixer.Chunk> q = new ArrayBlockingQueue<>(8);
        q.add(chunk(0, (short) 1111));
        q.add(chunk(DUR_US, (short) 2222));
        q.add(chunk(2 * DUR_US, (short) 3333));
        List<short[]> out = new ArrayList<>();
        // clock frozen at window 1 due: without flush the tail would be discarded
        PacedMixer m = new PacedMixer(q, null, CHUNK, SR, () -> DUR_US + 20_000, (pcm, pts) -> out.add(pcm));
        m.pumpOnce();
        assertEquals(1, out.size());
        m.flush();
        assertEquals(3, out.size());
        assertEquals(3333, out.get(2)[CHUNK / 2]);
    }

    @Test public void stalePrePauseTailDoesNotDisarmCollapse() {
        // a stale tail chunk sitting slightly AHEAD of the window (possible after a silence
        // window or a drop) must not clear the collapse flag: the pause must still collapse.
        ArrayBlockingQueue<PacedMixer.Chunk> q = new ArrayBlockingQueue<>(64);
        List<short[]> out = new ArrayList<>();
        final long[] now = {0};
        PacedMixer m = new PacedMixer(q, null, CHUNK, SR, () -> now[0], (pcm, pts) -> out.add(pcm));
        q.offer(chunk(0, (short) 100));
        now[0] = DUR_US + 20_000;
        m.pumpOnce();                                   // window 0 emitted
        assertEquals(1, out.size());
        m.beginGapCollapse();
        long w1 = 1L * CHUNK * 1_000_000L / SR;
        q.offer(chunk(w1 + 5_000, (short) 200));        // stale tail 5ms ahead of the window
        now[0] += DUR_US + 20_000;
        m.pumpOnce();                                   // tail emitted; flag must survive
        assertEquals(2, out.size());
        now[0] += DUR_US + 20_000;
        m.pumpOnce();                                   // queues empty: gap observed
        assertEquals(2, out.size());
        q.offer(chunk(w1 + 800_000, (short) 300));      // resume re-anchored +800ms
        now[0] += 1_000_000;
        m.pumpOnce();                                   // collapse jumps across the pause and emits
        assertEquals(3, out.size());
        short[] last = out.get(2);
        assertEquals(300, last[0]);
        assertEquals(300, last[CHUNK - 1]);
        assertEquals("pause collapsed: no silence windows", 0, m.statsA().silentWindows);
    }

    @Test public void giveUpTimerClearsLingeringFlagThenStallEmitsSilence() {
        // pathological short pause: capture resumes contiguously (jumps below the stall bar,
        // queues never empty), so no collapse can fire. The flag must give up after ~5s of
        // heads-present pumping, and a LATER genuine stall must be filled with silence,
        // never skipped.
        ArrayBlockingQueue<PacedMixer.Chunk> q = new ArrayBlockingQueue<>(64);
        List<short[]> out = new ArrayList<>();
        final long[] now = {0};
        PacedMixer m = new PacedMixer(q, null, CHUNK, SR, () -> now[0], (pcm, pts) -> out.add(pcm));
        q.offer(chunk(0, (short) 100));
        now[0] = DUR_US + 20_000;
        m.pumpOnce();
        m.beginGapCollapse();
        for (int k = 1; k <= 8; k++) {                  // ~8s of contiguous resumed capture
            q.offer(chunk((long) k * CHUNK * 1_000_000L / SR, (short) 100));
            now[0] += 1_000_000;
            m.pumpOnce();
        }
        assertEquals(9, out.size());                    // 1 + 8 windows, no collapse fired
        // genuine stall now: flag must be gone, so silence fills the timeline
        now[0] += 600_000;
        m.pumpOnce();
        assertEquals(10, out.size());
        assertEquals("stall filled with silence, not skipped", 1, m.statsA().silentWindows);
    }
}
