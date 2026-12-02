package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import org.junit.Test;

/**
 * Executable characterization of the mixer's window-boundary arithmetic.
 * Chunk stamps use the production formula (AudioPipeline: firstPts + seq*CHUNK*1e6/SR,
 * floor division) unless a test says otherwise.
 *
 * Findings pinned here:
 *  1. Single-source production stamping (uniform floor grid, same origin as the mixer
 *     anchor) is SAMPLE-PERFECT, including across an explicit pause/re-anchor:
 *     zero drops, zero inserted zeros, exact length.
 *  2. DEFECT (characterized): a chunk stamped in the last ~half sample (~10.4us at
 *     44.1k) BEFORE a window boundary gets dst = round(...) == chunkSamples and is
 *     polled and DISCARDED whole (counted droppedLate): 2048 samples (46ms) gone,
 *     its window emitted as silence. Unreachable from the anchor source's own stamps
 *     (phase-locked at 0), but SYSTEMATIC for the second source in mixed recording
 *     when its constant phase offset lands in the 10.4us danger zone: then EVERY
 *     chunk of that source is eaten and that source contributes nothing.
 *  3. A benign constant phase offset for the second source (outside the danger zone)
 *     is carried perfectly: constant dst, carry chain intact, zero drops.
 *  4. Stamp jitter (non-production stress) yields only bounded click-class artifacts:
 *     inserted zero-runs and skipped/duplicated samples bounded by the jitter delta;
 *     window count and total emitted length stay exact.
 */
public class PacedMixerFractionalTest {
    private static final int SR = 44100;
    private static final int CHUNK = 2048;
    private static final int MOD = 30000;

    /** Production stamp: firstPts + seq*CHUNK*1e6/SR, floor division (AudioPipeline). */
    private static PacedMixer.Chunk counterChunk(long firstPts, int k) {
        short[] d = new short[CHUNK];
        long g0 = (long) k * CHUNK;
        for (int i = 0; i < CHUNK; i++) d[i] = (short) (1 + (int) ((g0 + i) % MOD));
        return new PacedMixer.Chunk(firstPts + (long) k * CHUNK * 1_000_000L / SR, d);
    }

    private static PacedMixer.Chunk jitterChunk(long baseUs, int k, long jitterUs) {
        short[] d = new short[CHUNK];
        long g0 = (long) k * CHUNK;
        for (int i = 0; i < CHUNK; i++) d[i] = (short) (1 + (int) ((g0 + i) % MOD));
        return new PacedMixer.Chunk(baseUs + Math.round(g0 * 1_000_000.0 / SR) + jitterUs, d);
    }

    private static long jitter20(int k) { return ((k * 37L) % 41L) - 20L; } // +-20us ~ +-0.88 samples

    private static final class Result {
        int anomalies;
        int zeroRuns;
        int maxZeroRun;
        long totalSamples;
        long finalG;
    }

    private static Result scan(List<short[]> windows, long globalStart, int maxSlip) {
        Result r = new Result();
        long g = globalStart;
        for (short[] win : windows) {
            r.totalSamples += win.length;
            int i = 0;
            while (i < win.length) {
                if (win[i] == 0) {
                    int z = 0;
                    while (i < win.length && win[i] == 0) { i++; z++; }
                    r.zeroRuns++;
                    if (z > r.maxZeroRun) r.maxZeroRun = z;
                    assertTrue("inserted zero-run beyond bound: " + z, z <= maxSlip);
                    r.anomalies++;
                    continue;
                }
                int actual = win[i] - 1;
                int d = (int) ((actual - (g % MOD)) % MOD);
                if (d < 0) d += MOD;
                if (d > MOD / 2) d -= MOD;
                assertTrue("junction jump beyond bound: " + d + " at g=" + g,
                        Math.abs(d) <= maxSlip);
                if (d != 0) r.anomalies++;
                g += d + 1;
                i++;
            }
        }
        r.finalG = g;
        return r;
    }

    private static PacedMixer mixerOver(java.util.Queue<PacedMixer.Chunk> qa,
                                        java.util.Queue<PacedMixer.Chunk> qb,
                                        List<short[]> out, long base) {
        return new PacedMixer(qa, qb, CHUNK, SR, () -> base + 9_000_000L,
                (pcm, pts) -> out.add(pcm));
    }

    @Test
    public void uniformStampGridHasZeroDiscontinuities() {
        final int N = 300;
        ArrayBlockingQueue<PacedMixer.Chunk> q = new ArrayBlockingQueue<>(N + 2);
        List<short[]> out = new ArrayList<>();
        long base = System.nanoTime() / 1000L;
        for (int k = 0; k < N; k++) q.offer(counterChunk(base, k));
        PacedMixer m = mixerOver(q, null, out, base);
        m.flush();
        assertEquals(0, m.statsA().droppedLate);
        assertEquals(0, m.statsA().silentWindows);
        assertEquals(N, out.size());
        Result r = scan(out, 0, 0);
        assertEquals((long) N * CHUNK, r.totalSamples);
        assertEquals("no discontinuities on a uniform grid", 0, r.anomalies);
        assertEquals("no inserted zeros on a uniform grid", 0, r.zeroRuns);
        assertEquals((long) N * CHUNK, r.finalG);
    }

    @Test
    public void reanchorAfterPauseIsSamplePerfect() {
        final int PRE = 100, POST = 100;
        ArrayBlockingQueue<PacedMixer.Chunk> q = new ArrayBlockingQueue<>(PRE + POST + 2);
        List<short[]> out = new ArrayList<>();
        long base = System.nanoTime() / 1000L;
        for (int k = 0; k < PRE; k++) q.offer(counterChunk(base, k));
        PacedMixer m = mixerOver(q, null, out, base);
        m.flush();
        assertEquals(PRE, out.size());

        m.beginGapCollapse();
        m.pumpOnce(); // observe empty queues -> gapOpen
        // resumed capture: new reader run anchored at its own firstPts, 3s later
        long resumeBase = base + (long) PRE * CHUNK * 1_000_000L / SR + 3_000_000L;
        for (int k = 0; k < POST; k++) q.offer(counterChunk(resumeBase, k));
        m.flush();
        assertEquals("collapse emits exactly the post-pause windows", PRE + POST, out.size());
        assertEquals(0, m.statsA().droppedLate);
        assertEquals(0, m.statsA().silentWindows);
        // post-pause windows form their own perfect run anchored at resumeBase
        Result post = scan(out.subList(PRE, out.size()), 0, 0);
        assertEquals(0, post.anomalies);
        assertEquals((long) POST * CHUNK, post.finalG);
    }

    /** REGRESSION for the eaten-chunk defect: a chunk stamped 5us before the window
     *  end must be left queued and placed whole in the NEXT window, never discarded. */
    @Test
    public void chunkStampedWithinHalfSampleBeforeWindowEndIsPreserved() {
        ArrayBlockingQueue<PacedMixer.Chunk> q = new ArrayBlockingQueue<>(4);
        List<short[]> out = new ArrayList<>();
        long base = System.nanoTime() / 1000L;
        q.offer(counterChunk(base, 0));
        long wEnd0 = base + CHUNK * 1_000_000L / SR; // window 0 end, as advanceWindow computes
        q.offer(new PacedMixer.Chunk(wEnd0 - 5, counterChunk(base, 1).data)); // 5us before boundary
        q.offer(counterChunk(base, 2));
        PacedMixer m = mixerOver(q, null, out, base);
        m.flush();
        assertEquals("no chunk eaten", 0, m.statsA().droppedLate);
        assertEquals(0, m.statsA().silentWindows);
        assertEquals("three windows, all data", 3, out.size());
        Result r = scan(out, 0, 0);
        assertEquals("sample-perfect across the boundary", 0, r.anomalies);
        assertEquals(3L * CHUNK, r.finalG);
        assertEquals((short) (1 + (int) ((2L * CHUNK) % MOD)), out.get(2)[0]);
    }

    /** REGRESSION, systematic form: the non-anchor source whose constant phase offset
     *  (mod the window duration) lands just under a whole window used to have EVERY
     *  chunk eaten. Now each of its chunks is placed whole, one window later. */
    @Test
    public void mixedSourceInEdgePhaseIsPreserved() {
        final int N = 50;
        ArrayBlockingQueue<PacedMixer.Chunk> qa = new ArrayBlockingQueue<>(N + 2);
        ArrayBlockingQueue<PacedMixer.Chunk> qb = new ArrayBlockingQueue<>(N + 2);
        List<short[]> out = new ArrayList<>();
        long base = System.nanoTime() / 1000L;
        for (int k = 0; k < N; k++) qa.offer(counterChunk(base, k));
        long oneWindow = CHUNK * 1_000_000L / SR;
        // B one window minus 5us late == 5us before every window end: the old danger zone
        for (int k = 0; k < N; k++) qb.offer(counterChunk(base + oneWindow - 5, k));
        PacedMixer m = mixerOver(qa, qb, out, base);
        m.flush();
        assertEquals(0, m.statsA().droppedLate);
        assertEquals("no chunk of the edge-phased source eaten", 0, m.statsB().droppedLate);
        assertEquals(N, m.statsA().consumed);
        assertEquals("every chunk of the second source consumed", N, m.statsB().consumed);
        assertEquals("second source lands one window later: N+1 windows", N + 1, out.size());
    }

    /** Benign constant phase (source 20us LATE): outside the danger zone, the carry
     *  chain absorbs the offset; zero drops, full consumption. */
    @Test
    public void mixedSourceWithBenignPhaseIsCarriedPerfectly() {
        final int N = 50;
        ArrayBlockingQueue<PacedMixer.Chunk> qa = new ArrayBlockingQueue<>(N + 2);
        ArrayBlockingQueue<PacedMixer.Chunk> qb = new ArrayBlockingQueue<>(N + 2);
        List<short[]> out = new ArrayList<>();
        long base = System.nanoTime() / 1000L;
        for (int k = 0; k < N; k++) qa.offer(counterChunk(base, k));
        for (int k = 0; k < N; k++) qb.offer(counterChunk(base + 20, k)); // 20us late: benign
        PacedMixer m = mixerOver(qa, qb, out, base);
        m.flush();
        assertEquals(0, m.statsA().droppedLate);
        assertEquals(0, m.statsB().droppedLate);
        assertEquals(N, m.statsA().consumed);
        assertEquals(N, m.statsB().consumed);
    }

    /** Non-production stress: +-20us stamp jitter. Artifacts bounded by the jitter
     *  delta (<= 2 samples); window count and emitted length exact. */
    @Test
    public void fractionalJitterNeverLosesLengthSlipBoundedPerBoundary() {
        final int N = 300;
        ArrayBlockingQueue<PacedMixer.Chunk> q = new ArrayBlockingQueue<>(N + 2);
        List<short[]> out = new ArrayList<>();
        long base = System.nanoTime() / 1000L;
        for (int k = 0; k < N; k++) q.offer(jitterChunk(base, k, jitter20(k)));
        PacedMixer m = mixerOver(q, null, out, base);
        m.flush();
        assertEquals(0, m.statsA().droppedLate);
        assertEquals(0, m.statsA().silentWindows);
        assertTrue("only a partial tail may add a window", out.size() == N || out.size() == N+1);
        Result r = scan(out, 0, 2); // 40us worst delta ~ 1.76 samples -> bound 2
        assertTrue("length preserved within stamp jitter", Math.abs(r.totalSamples - (long) N * CHUNK) <= 2);
        assertTrue("net drift bounded, finalG=" + r.finalG,
                Math.abs(r.finalG - (long) N * CHUNK) <= 2);
    }
}
