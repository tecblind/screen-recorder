package com.hassan.screenrecorder;

import java.util.Queue;

/**
 * Real-time paced mixer preserving the capture timeline. Output windows of
 * chunkSamples are emitted at wall-clock cadence (with a small grace for capture
 * jitter); a window with no data emits SILENCE, so stalls never shorten or compress
 * the recording. The only timeline collapse is an explicit user pause, requested via
 * beginGapCollapse(), which skips exactly one gap (pause start to resume). Chunks
 * fully older than their window are dropped and counted. Pure logic with injectable
 * clock/sink: JVM-tested with real threaded producers.
 */
public final class PacedMixer {
    public interface Clock { long nowUs(); }
    public interface Sink { void accept(short[] pcm, long windowPtsUs); }

    public static final class Chunk {
        public final long ptsUs;
        public final short[] data;
        public Chunk(long ptsUs, short[] data) { this.ptsUs = ptsUs; this.data = data; }
    }

    public static final class Stats {
        public volatile long consumed;
        public volatile long droppedLate;
        public volatile long silentWindows;
    }

    private static final long GRACE_US = 12_000;      // small jitter absorbed before emitting
    private static final long STALL_THRESHOLD_US = 250_000; // genuine-stall bar, matches capture buffer

    private final Queue<Chunk> qa;   // may be null
    private final Queue<Chunk> qb;   // may be null
    private final int chunkSamples;
    private final int sampleRate;
    private final long durUs;
    private final Clock clock;
    private final Sink sink;
    private final Stats statsA = new Stats();
    private final Stats statsB = new Stats();
    private volatile boolean running = true;
    private volatile boolean collapseNextGap;   // set on explicit pause only
    private boolean gapOpen;                    // queues were seen empty since the pause
    private long collapseArmedAtUs;             // wall time the collapse was armed
    private static final long COLLAPSE_GIVE_UP_US = 5_000_000; // heads present, no jump: stop waiting
    // window grid: exact sample-count arithmetic (no per-window truncation drift)
    private long anchorPts;
    private long windowIndex;
    private long windowPts = -1;
    // remainder of a chunk that straddled the previous window's end: never truncate audio
    private Chunk carryA, carryB;
    private int carryOffA, carryOffB;

    public PacedMixer(Queue<Chunk> a, Queue<Chunk> b, int chunkSamples, int sampleRate,
                      Clock clock, Sink sink) {
        this.qa = a; this.qb = b;
        this.chunkSamples = chunkSamples; this.sampleRate = sampleRate;
        this.durUs = chunkSamples * 1_000_000L / sampleRate;
        this.clock = clock; this.sink = sink;
    }

    public Stats statsA() { return statsA; }
    public Stats statsB() { return statsB; }
    public void stop() { running = false; }

    /** Explicit user pause: the gap until capture resumes collapses out of the file.
     *  Any carry-over belongs to pre-pause audio and is stale after the jump: clear it. */
    public void beginGapCollapse() {
        carryA = null; carryOffA = 0;
        carryB = null; carryOffB = 0;
        gapOpen = false;
        collapseArmedAtUs = clock.nowUs();
        collapseNextGap = true;
    }

    /** One iteration; sleeps internally. Call in a loop from a dedicated thread. */
    public void pumpOnce() { pump(false); }

    /** Sets the current window exactly and re-anchors the sample-count grid. */
    private void setWindow(long pts) {
        anchorPts = pts;
        windowIndex = 0;
        windowPts = pts;
    }

    /** Advances one window on the exact sample grid: n * chunkSamples * 1e6 / rate from the
     *  anchor, so no truncation error accumulates across windows (the 21-minute rebase bug). */
    private void advanceWindow() {
        windowIndex++;
        windowPts = anchorPts + windowIndex * chunkSamples * 1_000_000L / sampleRate;
    }

    /**
     * After stop(): emit every remaining window up to the last queued chunk, without
     * waiting for due time, so the recorded tail is not discarded.
     */
    public void flush() {
        while (hasPending()) {
            boolean queuesEmpty = (qa == null || qa.isEmpty()) && (qb == null || qb.isEmpty());
            if (queuesEmpty && (carryA != null || carryB != null)) {
                int na = carryA == null ? 0 : carryA.data.length - carryOffA;
                int nb = carryB == null ? 0 : carryB.data.length - carryOffB;
                short[] tail = new short[Math.max(na, nb)];
                for (int i = 0; i < tail.length; i++) {
                    int a = i < na ? carryA.data[carryOffA+i] : 0;
                    int b = i < nb ? carryB.data[carryOffB+i] : 0;
                    tail[i] = (short) (i < na && i < nb ? a/2+b/2 : a+b);
                }
                sink.accept(tail, windowPts);
                carryA = null; carryB = null; carryOffA = carryOffB = 0;
                return;
            }
            pump(true);
        }
    }

    private boolean hasPending() {
        if (carryA != null || carryB != null) return true;
        if (qa != null && !qa.isEmpty()) return true;
        return qb != null && !qb.isEmpty();
    }

    private void pump(boolean force) {
        Chunk ha = qa == null ? null : qa.peek();
        Chunk hb = qb == null ? null : qb.peek();
        if (ha == null && hb == null && (collapseNextGap || (carryA == null && carryB == null))) {
            if (collapseNextGap) { gapOpen = true; sleep(3); return; }  // explicit pause: emit nothing
            if (windowPts < 0) { sleep(3); return; }     // capture not started
            // No data anywhere: either a genuine capture stall (emit silence once the
            // stall bar passes) or in-process delivery lag (wait for it, bounded).
            if (!force && clock.nowUs() < windowPts + durUs + STALL_THRESHOLD_US) { sleep(3); return; }
            sink.accept(new short[chunkSamples], windowPts); // stalled sources: silence, timeline kept
            statsA.silentWindows++;
            advanceWindow();
            return;
        }
        if (windowPts < 0) setWindow(Math.min(headPts(ha), headPts(hb)));

        if (collapseNextGap) {
            // Pre-pause tail chunks still queued: emit them first. The collapse fires only
            // once the gap is real: queues were seen empty (gapOpen), or the resumed capture
            // re-anchored ahead of the current window beyond the stall bar. A stale tail
            // sitting slightly ahead of the window must NOT disarm the collapse (pts
            // arithmetic alone proves nothing). The flag is dropped only after capture has
            // been visibly running (heads present) with no collapsible jump for a while -
            // never while the queues are empty, so a long pause still collapses.
            long next = Math.min(headPts(ha), headPts(hb));
            if (next > windowPts && (gapOpen || next - windowPts > STALL_THRESHOLD_US)) {
                carryA = null; carryB = null; carryOffA = carryOffB = 0;
                setWindow(next);
                collapseNextGap = false;
                gapOpen = false;
            } else if (clock.nowUs() - collapseArmedAtUs > COLLAPSE_GIVE_UP_US) {
                collapseNextGap = false;
                gapOpen = false;
            }
        }

        long windowEnd = windowPts + durUs;
        if (!force && clock.nowUs() < windowEnd + GRACE_US) {
            sleep(3);
            return;
        }

        // Different capture sources have different phase and delivery latency. A carry
        // is only the START of this window, not proof that its remaining samples arrived.
        // Wait for coverage of both enabled streams, bounded by the existing stall bar.
        // Otherwise every off-phase chunk delivered a little late leaves a repeated gap.
        if (!force && clock.nowUs() < windowEnd + STALL_THRESHOLD_US
                && (!covers(qa, carryA, carryOffA, windowEnd) || !covers(qb, carryB, carryOffB, windowEnd))) {
            sleep(3);
            return;
        }
        short[] ca = collect(qa, statsA, true);
        short[] cb = collect(qb, statsB, false);
        short[] out;
        if (ca != null && cb != null) {
            out = new short[chunkSamples];
            for (int i = 0; i < chunkSamples; i++) out[i] = (short) (ca[i] / 2 + cb[i] / 2); // headroom
        } else if (ca != null) {
            out = ca;
        } else if (cb != null) {
            out = cb;
        } else {
            out = new short[chunkSamples]; // sources stalled this window: silence, timeline kept
            statsA.silentWindows++;
        }
        sink.accept(out, windowPts);
        advanceWindow();
    }

    private static long headPts(Chunk c) { return c == null ? Long.MAX_VALUE : c.ptsUs; }

    /**
     * Drains every chunk intersecting the current window into one placed buffer.
     * A chunk fully before the window is dropped and counted; a partially overlapping
     * chunk contributes only the samples that fall inside the window.
     */
    private short[] collect(Queue<Chunk> q, Stats st, boolean isA) {
        if (q == null) return null;
        short[] out = null;
        // first: place any carry-over from a chunk that straddled the previous window's end
        Chunk carry = isA ? carryA : carryB;
        int carryOff = isA ? carryOffA : carryOffB;
        if (carry != null) {
            out = new short[chunkSamples];
            int n = Math.min(chunkSamples, carry.data.length - carryOff);
            System.arraycopy(carry.data, carryOff, out, 0, n);
            if (carryOff + n < carry.data.length) {
                if (isA) { carryOffA = carryOff + n; } else { carryOffB = carryOff + n; }
            } else {
                if (isA) { carryA = null; carryOffA = 0; } else { carryB = null; carryOffB = 0; }
            }
        }
        while (true) {
            Chunk head = q.peek();
            if (head == null) break;
            if (head.ptsUs >= windowPts + durUs) break;              // future window
            int srcSkip = (int) Math.round(Math.max(0, windowPts - head.ptsUs) * sampleRate / 1_000_000.0);
            int dst = (int) Math.round(Math.max(0, head.ptsUs - windowPts) * sampleRate / 1_000_000.0);
            // Rounding can push a chunk stamped within half a sample BEFORE the window end
            // to dst == chunkSamples: it belongs to the NEXT window, so leave it queued.
            // Consuming it here would discard 2048 samples whole (the eaten-chunk defect).
            if (dst >= chunkSamples) break;
            q.poll();
            if (srcSkip >= head.data.length) { // entirely before this window: genuinely late
                st.droppedLate++;
                continue;
            }
            if (out == null) out = new short[chunkSamples];
            int n = Math.min(chunkSamples - dst, head.data.length - srcSkip);
            System.arraycopy(head.data, srcSkip, out, dst, n);
            if (srcSkip + n < head.data.length) {
                // straddles the window end: keep the remainder for the next window
                if (isA) { carryA = head; carryOffA = srcSkip + n; }
                else { carryB = head; carryOffB = srcSkip + n; }
            }
            st.consumed++;
        }
        return out;
    }

    private boolean covers(Queue<Chunk> q, Chunk carry, int carryOff, long endUs) {
        if (q == null) return true;
        // One-sample tolerance absorbs integer microsecond stamp rounding.
        long tolerance = (1_000_000L + sampleRate - 1) / sampleRate;
        if (carry != null && windowPts + (carry.data.length - carryOff) * 1_000_000L / sampleRate >= endUs - tolerance) return true;
        for (Chunk c : q) {
            if (c.ptsUs + c.data.length * 1_000_000L / sampleRate >= endUs - tolerance) return true;
        }
        return false;
    }

    private static void sleep(long ms) {
        try { Thread.sleep(Math.max(1, ms)); } catch (InterruptedException ignored) { }
    }
}
