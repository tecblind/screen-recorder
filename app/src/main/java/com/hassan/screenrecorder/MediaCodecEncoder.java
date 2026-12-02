package com.hassan.screenrecorder;

import android.media.MediaCodec;
import java.nio.ByteBuffer;

/** Production AacEncoder backed by MediaCodec. All android types stay behind this class. */
public final class MediaCodecEncoder implements AacEncoder {
    private final MediaCodec codec;
    private final MediaCodec.BufferInfo scratch = new MediaCodec.BufferInfo();

    public MediaCodecEncoder(MediaCodec codec) { this.codec = codec; }

    @Override public int dequeueInputBuffer(long timeoutUs) { return codec.dequeueInputBuffer(timeoutUs); }
    @Override public ByteBuffer getInputBuffer(int index) { return codec.getInputBuffer(index); }
    @Override public void queueInputBuffer(int index, int offset, int size, long ptsUs, int flags) {
        codec.queueInputBuffer(index, offset, size, ptsUs, flags);
    }
    @Override public int dequeueOutputBuffer(PacketInfo info, long timeoutUs) {
        int idx = codec.dequeueOutputBuffer(scratch, timeoutUs);
        if (idx >= 0) {
            info.offset = scratch.offset;
            info.size = scratch.size;
            info.flags = scratch.flags;
            info.ptsUs = scratch.presentationTimeUs;
        }
        return idx;
    }
    @Override public ByteBuffer getOutputBuffer(int index) { return codec.getOutputBuffer(index); }
    @Override public Object getOutputFormat() { return codec.getOutputFormat(); }
    @Override public void releaseOutputBuffer(int index, boolean render) { codec.releaseOutputBuffer(index, render); }
    @Override public void stop() { codec.stop(); }
    @Override public void release() { codec.release(); }
}
