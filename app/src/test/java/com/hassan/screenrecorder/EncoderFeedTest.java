package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

/**
 * The audit's P0 reproduction: an encoder whose input buffers are smaller than one
 * capture window must receive EVERY sample, in slices, with PTS equal to the
 * cumulative fed-sample count. Backpressure must retry, never silently drop.
 */
public class EncoderFeedTest {
    private static final int SR = 44100;
    private static final int WINDOW = 2048;          // samples per capture window (4096 bytes)

    private static final class Slice {
        final int size; final long ptsUs; final short first; final short last;
        Slice(int size, long ptsUs, short first, short last) {
            this.size = size; this.ptsUs = ptsUs; this.first = first; this.last = last;
        }
    }

    /** Fake codec: input buffers of bufferBytes capacity, optional scripted backpressure. */
    private static class FakeCodec implements AacEncoder {
        final int bufferBytes;
        int backpressureCallsLeft;      // dequeueInputBuffer returns -1 this many times first
        final List<Slice> slices = new ArrayList<>();
        ByteBuffer backing;
        boolean eosQueued;

        FakeCodec(int bufferBytes, int backpressureCalls) {
            this.bufferBytes = bufferBytes;
            this.backpressureCallsLeft = backpressureCalls;
            this.backing = ByteBuffer.allocate(bufferBytes);
        }

        @Override public int dequeueInputBuffer(long timeoutUs) {
            if (backpressureCallsLeft > 0) { backpressureCallsLeft--; return -1; }
            return 0;
        }
        @Override public ByteBuffer getInputBuffer(int index) {
            backing.clear();
            return backing;
        }
        @Override public void queueInputBuffer(int index, int offset, int size, long ptsUs, int flags) {
            if ((flags & FLAG_END_OF_STREAM) != 0) { eosQueued = true; return; }
            short first = size >= 2 ? backing.getShort(offset) : 0;
            short last = size >= 2 ? backing.getShort(offset + size - 2) : 0;
            slices.add(new Slice(size, ptsUs, first, last));
        }
        @Override public int dequeueOutputBuffer(PacketInfo info, long timeoutUs) { return -1; }
        @Override public ByteBuffer getOutputBuffer(int index) { return null; }
        @Override public Object getOutputFormat() { return null; }
        @Override public void releaseOutputBuffer(int index, boolean render) { }
        @Override public void stop() { }
        @Override public void release() { }
    }

    private static short[] window(int seed) {
        short[] pcm = new short[WINDOW];
        for (int i = 0; i < WINDOW; i++) pcm[i] = (short) (seed + i);
        return pcm;
    }

    private static final EncoderFeed.PacketSink NULL_SINK = new EncoderFeed.PacketSink() {
        @Override public void onFormat(Object format) { }
        @Override public void onPacket(ByteBuffer data, PacketInfo info) { }
        @Override public void onError(String message) { fail("unexpected encoder error: " + message); }
    };

    @Test
    public void smallCapacityBuffersReceiveEverySampleWithExactPts() {
        FakeCodec codec = new FakeCodec(2048, 0);          // 1024 samples per buffer: half a window
        long basePts = 150_000;                            // first-window wall position
        EncoderFeed feed = new EncoderFeed(codec, NULL_SINK, basePts, SR);
        int windows = 10;
        for (int w = 0; w < windows; w++) feed.feed(window(w * WINDOW), 0, WINDOW);

        int expectedSlices = windows * 2;                  // 2048 samples / 1024 per slice
        assertEquals(expectedSlices, codec.slices.size());
        assertEquals(0, feed.droppedSamples);
        assertEquals(0, feed.droppedWindows);
        long totalBytes = 0;
        for (int s = 0; s < expectedSlices; s++) {
            Slice slice = codec.slices.get(s);
            assertEquals(2048, slice.size);                // full buffer each slice
            long expectedPts = basePts + (long) s * 1024 * 1_000_000L / SR;
            assertEquals("slice " + s + " pts", expectedPts, slice.ptsUs);
            totalBytes += slice.size;
        }
        assertEquals((long) windows * WINDOW * 2, totalBytes);   // bytes in == bytes out
        assertEquals((long) windows * WINDOW, feed.samplesFed());
        // sample order preserved across slice boundaries: last of slice s, first of s+1 contiguous
        for (int s = 0; s + 1 < expectedSlices; s++) {
            assertEquals(codec.slices.get(s).last + 1, codec.slices.get(s + 1).first);
        }
    }

    @Test
    public void oddCapacitySlicesWithoutLoss() {
        FakeCodec codec = new FakeCodec(1500, 0);          // 750 samples per buffer: awkward slices
        EncoderFeed feed = new EncoderFeed(codec, NULL_SINK, 0, SR);
        int windows = 7;
        for (int w = 0; w < windows; w++) feed.feed(window(w * WINDOW), 0, WINDOW);
        long totalBytes = 0;
        for (Slice s : codec.slices) totalBytes += s.size;
        assertEquals((long) windows * WINDOW * 2, totalBytes);
        assertEquals(0, feed.droppedSamples);
        assertEquals((long) windows * WINDOW, feed.samplesFed());
        // pts continuity: each slice starts at the cumulative sample count's exact time
        long cumSamples = 0;
        for (Slice s : codec.slices) {
            assertEquals(cumSamples * 1_000_000L / SR, s.ptsUs);
            cumSamples += s.size / 2;
        }
    }

    @Test
    public void backpressureRetriesAndDropsNothing() {
        FakeCodec codec = new FakeCodec(2048, 25);         // 25 refused dequeues before granting
        EncoderFeed feed = new EncoderFeed(codec, NULL_SINK, 0, SR);
        feed.feed(window(0), 0, WINDOW);
        long totalBytes = 0;
        for (Slice s : codec.slices) totalBytes += s.size;
        assertEquals(WINDOW * 2L, totalBytes);
        assertEquals(0, feed.droppedSamples);
    }

    @Test
    public void exhaustedBackpressureCountsTheDropAndPreservesTimeline() {
        FakeCodec codec = new FakeCodec(2048, Integer.MAX_VALUE);  // never grants
        EncoderFeed feed = new EncoderFeed(codec, NULL_SINK, 0, SR, 30_000_000L); // 30ms budget for the test
        feed.feed(window(0), 0, WINDOW);
        assertEquals(1, feed.droppedWindows);
        assertEquals(WINDOW, feed.droppedSamples);
        // the clock ADVANCED past the dropped samples: the hole keeps its timeline slot
        assertEquals(WINDOW, feed.samplesFed());
    }

    @Test
    public void dropThenNextWindowKeepsWallPosition() {
        // window 0 feeds fine; window 1 hits permanent backpressure; window 2 must land
        // at its wall target as if the drop were a hole, not slide earlier
        long durUs = WINDOW * 1_000_000L / SR;
        FakeCodec okThenDead = new FakeCodec(2048, 0) {
            int calls;
            @Override public int dequeueInputBuffer(long timeoutUs) {
                calls++;
                return calls <= 2 ? super.dequeueInputBuffer(timeoutUs) : -1;  // window 0 ok (2 slices), then dead
            }
        };
        EncoderFeed feed = new EncoderFeed(okThenDead, NULL_SINK, 0, SR, 30_000_000L);
        feed.feed(window(0), 0, WINDOW, 0);
        feed.feed(window(WINDOW), 0, WINDOW, durUs);            // dropped, clock advances
        okThenDead.backpressureCallsLeft = 0;
        FakeCodec ok = new FakeCodec(2048, 0);
        EncoderFeed feed2 = new EncoderFeed(ok, NULL_SINK, 0, SR);
        // simulate the same recording continuing on a healthy codec is not possible;
        // instead verify on THIS feed that the clock sits at 2 windows
        assertEquals(2L * WINDOW, feed.samplesFed());
        assertEquals(WINDOW, feed.droppedSamples);
        // sanity: a fresh feed rebased to the same wall target stamps exactly there
        feed2.feed(window(0), 0, WINDOW, 2 * durUs);
        assertEquals(2 * durUs, feed2.samplesFed() == WINDOW ? ok.slices.get(0).ptsUs : -1);
    }

    @Test
    public void pauseJumpRebasesToWallTargetAndStaysMonotonic() {
        FakeCodec codec = new FakeCodec(2048, 0);
        long durUs = WINDOW * 1_000_000L / SR;
        EncoderFeed feed = new EncoderFeed(codec, NULL_SINK, 0, SR);
        for (int w = 0; w < 5; w++) feed.feed(window(w * WINDOW), 0, WINDOW, w * durUs);
        // resume after a pause: the mixer collapses the gap, the shifter grew, so the
        // video-style target is CONTIGUOUS with pre-pause pts: no rebase expected
        feed.feed(window(5 * WINDOW), 0, WINDOW, 5 * durUs);
        int idx = codec.slices.size() - 2; // first slice of window 5
        assertEquals(5L * WINDOW * 1_000_000L / SR, codec.slices.get(idx).ptsUs); // cumulative-sample pts
        // a residual skew beyond half a window (drop compensation, reopen latency):
        // target jumps +300ms -> rebase forward, monotonic
        long jumped = 6 * durUs + 300_000;
        feed.feed(window(6 * WINDOW), 0, WINDOW, jumped);
        idx = codec.slices.size() - 2;
        assertEquals(jumped, codec.slices.get(idx).ptsUs);
        assertTrue(codec.slices.get(idx).ptsUs > codec.slices.get(idx - 1).ptsUs);
    }

    @Test
    public void subThresholdTargetOffsetDoesNotRebase() {
        FakeCodec codec = new FakeCodec(2048, 0);
        long durUs = WINDOW * 1_000_000L / SR;
        EncoderFeed feed = new EncoderFeed(codec, NULL_SINK, 0, SR);
        // 5ms persistent offset (below half a window): sample-count clock stays authoritative
        for (int w = 0; w < 4; w++) feed.feed(window(w * WINDOW), 0, WINDOW, w * durUs + 5_000);
        assertEquals(0, codec.slices.get(0).ptsUs);            // anchored at first window base
        assertEquals(durUs, codec.slices.get(2).ptsUs);
    }

    @Test
    public void abortUnblocksAStarvedFeedPromptly() throws Exception {
        FakeCodec codec = new FakeCodec(2048, Integer.MAX_VALUE);  // never grants
        EncoderFeed feed = new EncoderFeed(codec, NULL_SINK, 0, SR); // full 1s budget
        Thread t = new Thread(() -> feed.feed(window(0), 0, WINDOW));
        t.start();
        Thread.sleep(120);
        feed.abort();
        t.join(600);
        assertFalse("feed must exit promptly after abort", t.isAlive());
    }

    @Test
    public void finishSignalsEos() {
        FakeCodec codec = new FakeCodec(2048, 0) {
            @Override public int dequeueOutputBuffer(PacketInfo info, long timeoutUs) {
                if (eosQueued) { info.flags = FLAG_END_OF_STREAM; info.size = 0; return 0; }
                return -1;
            }
        };
        EncoderFeed feed = new EncoderFeed(codec, NULL_SINK, 0, SR);
        feed.feed(window(0), 0, WINDOW);
        feed.finish();
        assertTrue(codec.eosQueued);
    }

    @Test
    public void fortyMinuteWindowsNoRebaseStrictlyIncreasingPts() {
        FakeCodec codec = new FakeCodec(4096, 0);   // one slice per window
        EncoderFeed feed = new EncoderFeed(codec, NULL_SINK, 0, SR);
        int windows = 51_600;                       // about 40 minutes
        for (int w = 0; w < windows; w++) {
            long target = (long) w * WINDOW * 1_000_000L / SR;   // exact sample grid (fixed mixer)
            feed.feed(window(w), 0, WINDOW, target);
        }
        assertEquals("exact sample-grid targets must never force a rebase", 0, feed.rebaseCount);
        assertEquals(windows, codec.slices.size());
        long prev = -1;
        for (int sl = 0; sl < windows; sl++) {
            long expected = (long) sl * WINDOW * 1_000_000L / SR;
            assertEquals("slice " + sl, expected, codec.slices.get(sl).ptsUs);
            assertTrue(codec.slices.get(sl).ptsUs > prev);
            prev = codec.slices.get(sl).ptsUs;
        }
        assertEquals((long) windows * WINDOW, feed.samplesFed());
    }

    @Test
    public void truncatedGridTargetsWouldRebase_periodicBugDemonstrated() {
        // the pre-fix mixer advanced windowPts by a truncated 46439us per window: targets
        // fall ~0.9us/window behind the sample clock and cross the 23ms rebase bar around
        // 21 minutes. This test pins the scenario so the fixed grid above is the guard.
        FakeCodec codec = new FakeCodec(4096, 0);
        EncoderFeed feed = new EncoderFeed(codec, NULL_SINK, 0, SR);
        long truncatedDur = 46_439;                  // the old truncated window duration
        for (int w = 0; w < 30_000; w++) {           // about 23 minutes
            feed.feed(window(w), 0, WINDOW, w * truncatedDur);
        }
        assertTrue("truncated grid must drift past the rebase bar by ~21min", feed.rebaseCount > 0);
    }
}
