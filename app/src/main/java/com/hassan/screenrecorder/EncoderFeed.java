package com.hassan.screenrecorder;

import java.nio.ByteBuffer;

/**
 * Feeds PCM windows into an AAC encoder without ever silently dropping samples.
 * Each window is sliced to whatever the encoder's input buffers actually hold; every
 * slice is queued with a PTS derived from the cumulative fed-sample count, so the
 * encoded timeline equals the input sample count exactly, whatever buffer capacity
 * the device codec chooses. A window remainder is dropped only after a bounded retry
 * budget, and every such drop is counted and surfaced in the recording diagnostics.
 * Pure against the AacEncoder interface: JVM-tested with a small-buffer fake codec.
 */
public final class EncoderFeed {
    public interface PacketSink {
        void onFormat(Object format);
        void onPacket(ByteBuffer data, PacketInfo info);
        void onError(String message);
    }

    private static final long PER_SLICE_BUDGET_NS = 1_000_000_000L; // max wait per slice
    private static final long DEQUEUE_STEP_US = 50_000;
    /** Rebases to the wall target only beyond half a window, so per-window rounding never jitters PTS. */
    private static final long REBASE_THRESHOLD_US = 23_000;

    private final AacEncoder encoder;
    private final PacketSink sink;
    private final AudioClock clock;
    private final long perSliceBudgetNs;
    public volatile long droppedWindows;
    public volatile long droppedSamples;
    public volatile boolean anyAudible;
    public volatile long rebaseCount;
    private volatile boolean aborted;
    private long lastQueuedPts = -1;

    public EncoderFeed(AacEncoder encoder, PacketSink sink, long basePtsUs, int sampleRate) {
        this(encoder, sink, basePtsUs, sampleRate, PER_SLICE_BUDGET_NS);
    }

    EncoderFeed(AacEncoder encoder, PacketSink sink, long basePtsUs, int sampleRate, long perSliceBudgetNs) {
        this.encoder = encoder;
        this.sink = sink;
        this.clock = new AudioClock(basePtsUs, sampleRate);
        this.perSliceBudgetNs = perSliceBudgetNs;
    }

    public long samplesFed() { return clock.samplesCaptured(); }

    /** Aborts in-flight and future feeds: bounded wait loops exit at the next 50ms step. */
    public void abort() { aborted = true; }

    /** Feeds one window completely, in as many encoder-buffer slices as it takes. */
    public void feed(short[] pcm, int offset, int count) {
        feed(pcm, offset, count, -1);
    }

    /**
     * Feeds one window tied to its wall-clock target (video-style pts: capture wall minus
     * the pause shift). The sample-count clock stays the authority between rebases; when it
     * drifts from the wall target by more than half a window (a pause jump, a compensated
     * drop) the base is re-anchored to the target, so audio and video keep the same timebase
     * for the whole recording, not just its start. PTS stays monotonic across a rebase.
     */
    public void feed(short[] pcm, int offset, int count, long targetPtsUs) {
        if (aborted) {
            // teardown in progress: the window would vanish silently - count it instead
            droppedWindows++;
            droppedSamples += count;
            return;
        }
        try {
            feedInner(pcm, offset, count, targetPtsUs);
        } catch (Exception e) {
            // a codec error must surface, never kill the caller thread silently
            sink.onError("خطأ في ترميز الصوت");
        }
    }

    private void feedInner(short[] pcm, int offset, int count, long targetPtsUs) {
        if (targetPtsUs >= 0) {
            long peek = clock.peekPts();
            if (Math.abs(targetPtsUs - peek) > REBASE_THRESHOLD_US) { clock.rebase(targetPtsUs); rebaseCount++; }
            if (lastQueuedPts >= 0 && clock.peekPts() <= lastQueuedPts) {
                clock.rebase(lastQueuedPts + 1);   // monotonic, never backwards
            }
        }
        int pos = offset;
        int end = offset + count;
        while (pos < end && !aborted) {
            int in = waitForInput();
            if (in < 0) {
                // bounded budget exhausted: drop the remainder, counted, and ADVANCE the
                // clock so later windows keep their wall position (a hole, not compression)
                droppedWindows++;
                droppedSamples += (end - pos);
                clock.advance(end - pos);
                return;
            }
            ByteBuffer buf = encoder.getInputBuffer(in);
            int capacity = buf == null ? 0 : buf.remaining();
            int samples = Math.min(end - pos, capacity / 2);
            if (samples <= 0) {
                // defensive: a zero-capacity buffer must not spin the loop
                encoder.queueInputBuffer(in, 0, 0, clock.nextPts(0), 0);
                continue;
            }
            buf.clear();
            for (int i = 0; i < samples; i++) {
                short v = pcm[pos + i];
                buf.putShort(v);
                if (v > 100 || v < -100) anyAudible = true;
            }
            long pts = clock.nextPts(samples);
            encoder.queueInputBuffer(in, 0, samples * 2, pts, 0);
            lastQueuedPts = pts;
            pos += samples;
        }
        if (pos < end) {
            // abort landed mid-window: account the remainder instead of losing it silently
            droppedWindows++;
            droppedSamples += (end - pos);
        }
        drain(new PacketInfo());
    }

    private int waitForInput() {
        long deadline = System.nanoTime() + perSliceBudgetNs;
        while (System.nanoTime() < deadline && !aborted) {
            try {
                int in = encoder.dequeueInputBuffer(DEQUEUE_STEP_US);
                if (in >= 0) return in;
            } catch (Exception e) {
                return -1;
            }
        }
        return -1;
    }

    /** Signals EOS, then drains until the EOS packet is emitted. */
    public void finish() {
        PacketInfo info = new PacketInfo();
        try {
            int in = encoder.dequeueInputBuffer(500_000);
            if (in >= 0) {
                encoder.queueInputBuffer(in, 0, 0, clock.nextPts(0), AacEncoder.FLAG_END_OF_STREAM);
            }
        } catch (Exception ignored) { }
        for (int round = 0; round < 40 && !aborted; round++) {
            if (drainUntilEos(info)) return;
            try { Thread.sleep(25); } catch (InterruptedException ignored) { }
        }
    }

    private void drain(PacketInfo info) {
        try {
            while (true) {
                int idx = encoder.dequeueOutputBuffer(info, 0);
                if (idx == AacEncoder.INFO_OUTPUT_FORMAT_CHANGED) { sink.onFormat(encoder.getOutputFormat()); continue; }
                if (idx < 0) return;
                emit(idx, info);
            }
        } catch (Exception e) {
            sink.onError("خطأ في تشفير الصوت");
        }
    }

    private boolean drainUntilEos(PacketInfo info) {
        try {
            while (true) {
                int idx = encoder.dequeueOutputBuffer(info, 0);
                if (idx == AacEncoder.INFO_OUTPUT_FORMAT_CHANGED) { sink.onFormat(encoder.getOutputFormat()); continue; }
                if (idx < 0) return false;
                boolean eos = (info.flags & AacEncoder.FLAG_END_OF_STREAM) != 0;
                emit(idx, info);
                if (eos) return true;
            }
        } catch (Exception e) {
            return true;
        }
    }

    private void emit(int idx, PacketInfo info) {
        ByteBuffer buf = encoder.getOutputBuffer(idx);
        try {
            if (buf != null && info.size > 0 && (info.flags & AacEncoder.FLAG_CODEC_CONFIG) == 0) {
                buf.position(info.offset);
                buf.limit(info.offset + info.size);
                sink.onPacket(buf, info);
            }
        } finally {
            encoder.releaseOutputBuffer(idx, false);
        }
    }
}
