package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Deque;
import org.junit.Test;

/**
 * Executable reproduction of the competing audio-loss paths under a device-realistic
 * codec: fixed small input-buffer pool, fixed output slots, encoder delay, and
 * consumption that only proceeds while an output slot is free. Bounds which loss
 * paths are structural and which require device timing.
 */
public class EncoderBackpressureTest {
    private static final int SR = 44100;
    private static final int WINDOW = 2048;

    /** Fixed-pool codec: consumption frees inputs and produces output (after the
     *  delay); a full output pool stops consumption, which stops input freeing. */
    private static class PoolCodec implements AacEncoder {
        private final boolean[] inFree;
        private final int inSamples;
        private final int outSlots;
        private final int delaySamples;
        private int consumed;
        private final Deque<PacketInfo> pending = new ArrayDeque<>();
        private ByteBuffer backing;

        PoolCodec(int inputBuffers, int inSamples, int outSlots, int delaySamples) {
            this.inFree = new boolean[inputBuffers];
            java.util.Arrays.fill(inFree, true);
            this.inSamples = inSamples;
            this.outSlots = outSlots;
            this.delaySamples = delaySamples;
            this.backing = ByteBuffer.allocate(inSamples * 2);
        }

        @Override public synchronized int dequeueInputBuffer(long timeoutUs) {
            for (int i = 0; i < inFree.length; i++) if (inFree[i]) return i;
            return -1;
        }
        @Override public synchronized ByteBuffer getInputBuffer(int index) {
            backing.clear();
            return backing;
        }
        @Override public synchronized void queueInputBuffer(int index, int offset, int size, long ptsUs, int flags) {
            if ((flags & FLAG_END_OF_STREAM) != 0) return;
            inFree[index] = false; // held until consumed
            tryConsume();
        }
        private void tryConsume() {
            // consume held inputs while an output slot is free; each consumed input
            // fills part of the encoder delay, then yields one output packet
            for (int i = 0; i < inFree.length; i++) {
                if (inFree[i]) continue;
                if (pending.size() >= outSlots) return;   // backpressure: hold input
                consumed += inSamples;
                inFree[i] = true;
                if (consumed > delaySamples) {
                    PacketInfo pi = new PacketInfo();
                    pi.size = 200;
                    pending.add(pi);
                }
            }
        }
        @Override public synchronized int dequeueOutputBuffer(PacketInfo info, long timeoutUs) {
            PacketInfo pi = pending.poll();
            if (pi == null) return -1;
            info.size = pi.size; info.flags = 0;
            // freeing an output slot lets consumption resume
            tryConsume();
            return 0;
        }
        @Override public synchronized ByteBuffer getOutputBuffer(int index) {
            return ByteBuffer.allocate(256);
        }
        @Override public Object getOutputFormat() { return null; }
        @Override public void releaseOutputBuffer(int index, boolean render) { }
        @Override public void stop() { }
        @Override public void release() { }
    }

    /** Codec that never grants an input buffer: the budget-exhaustion path. */
    private static class StarvingCodec implements AacEncoder {
        @Override public int dequeueInputBuffer(long timeoutUs) { return -1; }
        @Override public ByteBuffer getInputBuffer(int index) { return null; }
        @Override public void queueInputBuffer(int index, int offset, int size, long ptsUs, int flags) { }
        @Override public int dequeueOutputBuffer(PacketInfo info, long timeoutUs) { return -1; }
        @Override public ByteBuffer getOutputBuffer(int index) { return null; }
        @Override public Object getOutputFormat() { return null; }
        @Override public void releaseOutputBuffer(int index, boolean render) { }
        @Override public void stop() { }
        @Override public void release() { }
    }

    /** Fixed-pool codec with hooks: optional throw on the Nth queued slice and an
     *  optional callback on the first queued slice (used to land an abort mid-window). */
    private static class HookCodec implements AacEncoder {
        private final boolean[] inFree;
        private final int inSamples;
        private final ByteBuffer backing;
        Runnable onFirstQueue;
        int throwOnQueued = -1;
        int queued;
        HookCodec(int inputBuffers, int inSamples) {
            this.inFree = new boolean[inputBuffers];
            java.util.Arrays.fill(inFree, true);
            this.inSamples = inSamples;
            this.backing = ByteBuffer.allocate(inSamples * 2);
        }
        @Override public synchronized int dequeueInputBuffer(long timeoutUs) {
            for (int i = 0; i < inFree.length; i++) if (inFree[i]) return i;
            return -1;
        }
        @Override public synchronized ByteBuffer getInputBuffer(int index) {
            backing.clear();
            return backing;
        }
        @Override public synchronized void queueInputBuffer(int index, int offset, int size, long ptsUs, int flags) {
            if ((flags & FLAG_END_OF_STREAM) != 0) return;
            inFree[index] = false;
            queued++;
            if (queued == throwOnQueued) throw new RuntimeException("codec died");
            if (onFirstQueue != null) { Runnable r = onFirstQueue; onFirstQueue = null; r.run(); }
        }
        @Override public synchronized int dequeueOutputBuffer(PacketInfo info, long timeoutUs) { return -1; }
        @Override public synchronized ByteBuffer getOutputBuffer(int index) { return null; }
        @Override public Object getOutputFormat() { return null; }
        @Override public void releaseOutputBuffer(int index, boolean render) { }
        @Override public void stop() { }
        @Override public void release() { }
    }

    /** Sink that counts packets/errors and can throw on the Nth packet. */
    private static final class RecordingSink implements EncoderFeed.PacketSink {
        int packets;
        int errors;
        int throwOnPacket = -1;
        @Override public void onFormat(Object format) { }
        @Override public void onPacket(ByteBuffer data, PacketInfo info) {
            packets++;
            if (packets == throwOnPacket) throw new RuntimeException("sink died");
        }
        @Override public void onError(String message) { errors++; }
    }

    /** Codec that grants exactly one buffer then blocks: abort mid-window target. */
    private static class OneShotCodec implements AacEncoder {
        boolean granted;
        ByteBuffer backing = ByteBuffer.allocate(WINDOW * 2);
        @Override public int dequeueInputBuffer(long timeoutUs) {
            if (granted) return -1;
            granted = true;
            return 0;
        }
        @Override public ByteBuffer getInputBuffer(int index) { backing.clear(); return backing; }
        @Override public void queueInputBuffer(int index, int offset, int size, long ptsUs, int flags) { }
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
        @Override public void onError(String message) { fail("unexpected: " + message); }
    };

    /** Scenario A: instant-consumption codec with small buffers and encoder delay.
     *  Bounds the structure: without adverse TIMING, no samples are lost. */
    @Test
    public void smallBuffersWithEncoderDelayLoseNothing() {
        PoolCodec codec = new PoolCodec(4, 1024, 4, 4096);
        EncoderFeed feed = new EncoderFeed(codec, NULL_SINK, 0, SR, 300_000_000L);
        for (int w = 0; w < 20; w++) feed.feed(window(w * WINDOW), 0, WINDOW);
        assertEquals(0, feed.droppedSamples);
        assertEquals(0, feed.droppedWindows);
        // every queued sample accounted: fed clock == emitted window total
        assertEquals(20L * WINDOW, feed.samplesFed());
    }

    /** Scenario B: input starved past the slice budget. The remainder IS dropped,
     *  counted, and the clock advances past it، so the AAC track omits the hole
     *  with no written gap; whether later packets show shifted PTS depends on the
     *  device's encoder (unverified). This is the reviewer's path 2, executed. */
    @Test
    public void starvedInputDropsCountedAndAdvancesClock() {
        StarvingCodec codec = new StarvingCodec();
        EncoderFeed feed = new EncoderFeed(codec, NULL_SINK, 0, SR, 120_000_000L); // 120ms budget
        long t0 = System.nanoTime();
        feed.feed(window(0), 0, WINDOW);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertEquals(WINDOW, feed.droppedSamples);
        assertEquals(1, feed.droppedWindows);
        assertTrue("budget not bounded: " + ms + "ms", ms < 1000);
        // clock advanced past the hole: the NEXT window's pts is shifted later by one window
        PoolCodec ok = new PoolCodec(4, 1024, 4, 0);
        // same feed now pointed at a working codec is not supported; assert clock state instead
        assertEquals(WINDOW, feed.samplesFed()); // dropped samples counted in the clock
    }

    /** Scenario C (reviewer path 3 at unit level), fixed behavior: a window offered
     *  after abort() is COUNTED as dropped (surfaces in diagnostics), never silently
     *  discarded. The aborted feed queues nothing further. */
    @Test
    public void abortCountsDiscardedWindow() {
        OneShotCodec codec = new OneShotCodec(); // one buffer of full-window capacity, then blocks
        EncoderFeed feed = new EncoderFeed(codec, NULL_SINK, 0, SR, 120_000_000L);
        feed.feed(window(0), 0, WINDOW);
        assertEquals(0, feed.droppedSamples);
        feed.abort();
        feed.feed(window(WINDOW), 0, WINDOW);
        assertEquals("post-abort window must be counted, not silently dropped", WINDOW, feed.droppedSamples);
        assertEquals(1, feed.droppedWindows);
        assertEquals("aborted feed queues no further samples", WINDOW, feed.samplesFed());
    }

    /** Abort landing mid-window (teardown thread calls abort() while feed() is queueing):
     *  the unqueued remainder is accounted, not silently lost. */
    @Test
    public void midWindowAbortCountsRemainder() {
        HookCodec codec = new HookCodec(4, 1024); // two slices per window
        EncoderFeed feed = new EncoderFeed(codec, NULL_SINK, 0, SR, 300_000_000L);
        codec.onFirstQueue = feed::abort;         // teardown lands after slice 1
        feed.feed(window(0), 0, WINDOW);
        assertEquals("abort mid-window: remainder counted", WINDOW - 1024, feed.droppedSamples);
        assertEquals(1, feed.droppedWindows);
        assertEquals("only the first slice was queued", 1024, feed.samplesFed());
    }

    /** Codec dies mid-stream: feed() must surface onError and never kill the caller
     *  thread (the 0.2.5 silent-death path). An encoder error is not a budget drop. */
    @Test
    public void codecThrowMidstreamSurfacesOnError() {
        HookCodec codec = new HookCodec(4, WINDOW); // one slice per window
        codec.throwOnQueued = 2;                  // second window's queue call throws
        RecordingSink sink = new RecordingSink();
        EncoderFeed feed = new EncoderFeed(codec, sink, 0, SR, 300_000_000L);
        feed.feed(window(0), 0, WINDOW);          // fine
        feed.feed(window(WINDOW), 0, WINDOW);     // codec throws inside
        assertEquals("codec failure must surface as onError", 1, sink.errors);
        assertEquals("an encoder error is not a counted budget drop", 0, feed.droppedSamples);
    }

    /** Sink (muxer side) dies mid-stream: the throw surfaces as onError through the
     *  same wrapper, instead of killing the mix thread silently. */
    @Test
    public void sinkThrowMidstreamSurfacesOnError() {
        PoolCodec codec = new PoolCodec(4, WINDOW, 4, 0); // one packet per window
        RecordingSink sink = new RecordingSink();
        sink.throwOnPacket = 2;
        EncoderFeed feed = new EncoderFeed(codec, sink, 0, SR, 300_000_000L);
        feed.feed(window(0), 0, WINDOW);
        feed.feed(window(WINDOW), 0, WINDOW);
        assertEquals(2, sink.packets); // second onPacket attempted, threw
        assertEquals("sink failure must surface as onError", 1, sink.errors);
    }
}
