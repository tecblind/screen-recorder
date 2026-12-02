package com.hassan.screenrecorder;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import java.io.FileDescriptor;
import java.io.IOException;
import java.nio.ByteBuffer;

/** MediaMuxer wrapper for the processing paths: counts samples per track, keeps each track's
 *  timestamps strictly increasing, and turns a native stop() failure into a clear IOException.
 *  A track that never received a sample fails with a fixed reason instead of a vague muxer error. */
final class CountingMuxer {
    private final MediaMuxer m;
    private final long[] last = {Long.MIN_VALUE, Long.MIN_VALUE, Long.MIN_VALUE, Long.MIN_VALUE};
    private final int[] count = new int[4];
    private int tracks;

    CountingMuxer(FileDescriptor fd) throws IOException {
        m = new MediaMuxer(fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
    }

    int addTrack(MediaFormat f) {
        int i = m.addTrack(f);
        tracks = Math.max(tracks, i + 1);
        return i;
    }

    void start() { m.start(); }

    void writeSampleData(int track, ByteBuffer buf, MediaCodec.BufferInfo info) {
        if (track >= 0 && track < 4 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
            if (last[track] != Long.MIN_VALUE && info.presentationTimeUs <= last[track]) {
                info.presentationTimeUs = last[track] + 1;
            }
            last[track] = info.presentationTimeUs;
            count[track]++;
        }
        m.writeSampleData(track, buf, info);
    }

    int samples(int track) { return track >= 0 && track < 4 ? count[track] : 0; }

    void stop() throws IOException {
        for (int i = 0; i < tracks && i < 4; i++) {
            if (count[i] == 0) throw new IOException("لم يُكتب أي مقطع في الملف الناتج");
        }
        try {
            m.stop();
        } catch (RuntimeException e) {
            throw new IOException("تعذر إنهاء حفظ الملف الناتج", e);
        }
    }

    void release() { m.release(); }
}
