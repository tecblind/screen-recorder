package com.hassan.screenrecorder;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.os.Bundle;
import android.view.Surface;
import java.io.IOException;
import java.nio.ByteBuffer;

/** H.264 encoder with Surface input. Device-only; not JVM-testable. */
public final class VideoEncoder {
    private final MediaCodec codec;
    private final Surface inputSurface;
    private final Callback callback;
    private volatile boolean draining;
    private volatile boolean stopping;
    private Thread drainThread;

    public interface Callback {
        void onFormat(MediaFormat format);
        /** Return false to drop this packet (pause cut). Presentation time may be adjusted in the copy passed in. */
        void onPacket(ByteBuffer data, MediaCodec.BufferInfo info);
        void onError(String message);
    }

    public VideoEncoder(int width, int height, int bitRate, Callback cb) throws IOException {
        this(width,height,bitRate,30,cb);
    }
    public VideoEncoder(int width, int height, int bitRate, int fps, Callback cb) throws IOException {
        this.callback = cb;
        MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_BIT_RATE, bitRate);
        int requested = fps == 0 ? 30 : fps;
        int actual = requested;
        f.setInteger(MediaFormat.KEY_FRAME_RATE, actual);
        f.setFloat("max-fps-to-encoder", actual);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        try {
            android.util.Range<Double> rates=codec.getCodecInfo().getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
                .getVideoCapabilities().getSupportedFrameRatesFor(width,height);
            actual=Math.max(1,(int)Math.floor(rates.clamp((double)requested)));
            f.setInteger(MediaFormat.KEY_FRAME_RATE,actual);f.setFloat("max-fps-to-encoder",actual);
        } catch(Exception ignored) { }
        codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        inputSurface = codec.createInputSurface();
    }

    public Surface getInputSurface() { return inputSurface; }

    public void start() {
        codec.start();
        draining = true;
        drainThread = new Thread(this::drainLoop, "video-drain");
        drainThread.start();
    }

    /** Ask the encoder to emit a keyframe at the next frame (used on resume after a pause cut). */
    public void requestSyncFrame() {
        try {
            Bundle b = new Bundle();
            b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
            codec.setParameters(b);
        } catch (Exception ignored) { }
    }

    private void drainLoop() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        int idleRounds = 0;
        // Keep draining briefly after stop is requested so buffered tail frames are written,
        // not silently dropped; ~500 ms of idle output ends the drain.
        while (draining || idleRounds < 5) {
            int idx;
            try {
                idx = codec.dequeueOutputBuffer(info, 100_000);
            } catch (Exception e) {
                if (!stopping) callback.onError("خطأ في تشفير الفيديو");
                return;
            }
            if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                callback.onFormat(codec.getOutputFormat());
                continue;
            }
            if (idx < 0) {
                if (stopping) idleRounds++;
                continue;
            }
            idleRounds = 0;
            ByteBuffer buf = codec.getOutputBuffer(idx);
            if (buf != null && info.size > 0) {
                buf.position(info.offset);
                buf.limit(info.offset + info.size);
                callback.onPacket(buf, info);
            }
            codec.releaseOutputBuffer(idx, false);
            if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return;
        }
    }

    public void stop() {
        stopping = true;
        // signal EOS on the input surface so the encoder flushes its tail promptly and the
        // drain thread exits on the EOS packet instead of relying on the idle heuristic
        try { codec.signalEndOfInputStream(); } catch (Exception ignored) { }
        if (drainThread != null) {
            try { drainThread.join(3000); } catch (InterruptedException ignored) { }
            if (drainThread.isAlive()) {
                try { drainThread.join(1500); } catch (InterruptedException ignored) { }
            }
        }
        draining = false;
        try { codec.stop(); } catch (Exception ignored) { }
        try { codec.release(); } catch (Exception ignored) { }
        try { inputSurface.release(); } catch (Exception ignored) { }
    }
}
