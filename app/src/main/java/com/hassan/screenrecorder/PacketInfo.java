package com.hassan.screenrecorder;

/** Android-free mirror of MediaCodec.BufferInfo so the encode feed is JVM-testable. */
public final class PacketInfo {
    public int offset;
    public int size;
    public int flags;
    public long ptsUs;
}
