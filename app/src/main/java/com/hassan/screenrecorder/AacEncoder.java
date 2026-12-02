package com.hassan.screenrecorder;

import java.nio.ByteBuffer;

/** Minimal android-free encoder surface so the feed path is JVM-testable with a fake codec. */
public interface AacEncoder {
    int INFO_TRY_AGAIN_LATER = -1;
    int INFO_OUTPUT_FORMAT_CHANGED = -2;
    int FLAG_CODEC_CONFIG = 2;
    int FLAG_END_OF_STREAM = 4;

    int dequeueInputBuffer(long timeoutUs);
    ByteBuffer getInputBuffer(int index);
    void queueInputBuffer(int index, int offset, int size, long ptsUs, int flags);
    int dequeueOutputBuffer(PacketInfo info, long timeoutUs);
    ByteBuffer getOutputBuffer(int index);
    Object getOutputFormat();
    void releaseOutputBuffer(int index, boolean render);
    void stop();
    void release();
}
