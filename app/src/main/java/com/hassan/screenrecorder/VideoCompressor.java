package com.hassan.screenrecorder;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.view.Surface;
import java.io.IOException;
import java.nio.ByteBuffer;

/** Smaller copy of a saved recording: the video is decoded straight onto a new H.264 encoder's input
 *  surface at a lower bitrate (same size), and the audio track is copied untouched. DEVICE-ONLY:
 *  the JVM cannot run MediaCodec, so this path has never run in a test. Safety comes from the
 *  design: a new file is created, the original is only read, and a result that fails the checks at
 *  the end (video samples present, duration close to the original) is deleted. */
public final class VideoCompressor {
    private VideoCompressor() {}

    /** Pure check used on the finished copy: duration within 3% (or 0.5 s) of the original. */
    static boolean durationsMatch(long originalUs, long copyUs) {
        long tol = Math.max(500_000L, originalUs / 33);
        return copyUs > 0 && Math.abs(originalUs - copyUs) <= tol;
    }

    public static Uri compress(Context ctx, Uri in, String outName, long targetBps, PostProcessor.Progress progress) throws IOException {
        Uri out = PostProcessor.createVideoOutput(ctx, outName);
        try {
            long srcDur = run(ctx, in, out, targetBps, progress);
            long copyDur = probeVideoEndUs(ctx, out);
            if (!durationsMatch(srcDur, copyDur)) {
                throw new IOException("مدة النسخة المضغوطة غير مطابقة وحُذفت. الأصل لم يتغير");
            }
            return out;
        } catch (Throwable e) {
            PostProcessor.deleteOrphanOutput(ctx, out);
            if (e instanceof IOException) throw (IOException) e;
            throw new IOException("فشل ضغط التسجيل. الأصل لم يتغير");
        }
    }

    private static long run(Context ctx, Uri in, Uri out, long targetBps, PostProcessor.Progress progress) throws IOException {
        MediaExtractor vex = new MediaExtractor(), aex = new MediaExtractor();
        ParcelFileDescriptor inV = ctx.getContentResolver().openFileDescriptor(in, "r");
        ParcelFileDescriptor inA = ctx.getContentResolver().openFileDescriptor(in, "r");
        ParcelFileDescriptor outFd = PostProcessor.openOutRw(ctx, out);
        MediaCodec dec = null, enc = null;
        MediaMuxer muxer = null;
        Surface surface = null;
        boolean muxerStarted = false, muxerStopped = false;
        try {
            if (inV == null || inA == null || outFd == null) throw new IOException("تعذر فتح الملف");
            vex.setDataSource(inV.getFileDescriptor());
            aex.setDataSource(inA.getFileDescriptor());
            int vt = PostProcessor.findTrack(vex, "video/");
            if (vt < 0) throw new IOException("لا يوجد فيديو في هذا التسجيل");
            vex.selectTrack(vt);
            MediaFormat vf = vex.getTrackFormat(vt);
            if (vf.containsKey(MediaFormat.KEY_ROTATION) && vf.getInteger(MediaFormat.KEY_ROTATION) != 0) {
                throw new IOException("دوران هذا التسجيل غير مدعوم عند الضغط");
            }
            long srcDur = vf.containsKey(MediaFormat.KEY_DURATION) ? vf.getLong(MediaFormat.KEY_DURATION) : 0;
            int w = vf.getInteger(MediaFormat.KEY_WIDTH), h = vf.getInteger(MediaFormat.KEY_HEIGHT);
            int at = PostProcessor.findTrack(aex, "audio/");
            MediaFormat af = null;
            if (at >= 0) { aex.selectTrack(at); af = aex.getTrackFormat(at); }

            MediaFormat ef = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h);
            ef.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            ef.setInteger(MediaFormat.KEY_BIT_RATE, (int) Math.min(targetBps, Integer.MAX_VALUE));
            ef.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
            ef.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            enc.configure(ef, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            surface = enc.createInputSurface();
            enc.start();
            dec = MediaCodec.createDecoderByType(vf.getString(MediaFormat.KEY_MIME));
            dec.configure(vf, surface, null, 0);
            dec.start();
            muxer = new MediaMuxer(outFd.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);

            progress.onMessage("جاري ضغط الفيديو");
            MediaCodec.BufferInfo dInfo = new MediaCodec.BufferInfo(), eInfo = new MediaCodec.BufferInfo();
            ByteBuffer abuf = ByteBuffer.allocateDirect(1 << 18);
            MediaCodec.BufferInfo aInfo = new MediaCodec.BufferInfo();
            boolean inDone = false, decDone = false, encDone = false, audioDone = af == null;
            int vTrack = -1, aTrack = -1;
            long lastVideoPts = -1, lastProgressMs = System.currentTimeMillis(), lastMovementMs = System.currentTimeMillis();
            long videoFrames = 0;
            while (!encDone) {
                boolean moved = false;
                if (!inDone) {
                    int i = dec.dequeueInputBuffer(0);
                    if (i >= 0) {
                        ByteBuffer ib = dec.getInputBuffer(i);
                        int n = vex.readSampleData(ib, 0);
                        if (n < 0) { dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true; }
                        else { dec.queueInputBuffer(i, 0, n, vex.getSampleTime(), 0); vex.advance(); }
                        moved = true;
                    }
                }
                if (!decDone) {
                    int o = dec.dequeueOutputBuffer(dInfo, 0);
                    if (o >= 0) {
                        boolean eos = (dInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                        boolean render = dInfo.size > 0;
                        if (render) dec.releaseOutputBuffer(o, dInfo.presentationTimeUs * 1000L);
                        else dec.releaseOutputBuffer(o, false);
                        if (eos) { enc.signalEndOfInputStream(); decDone = true; }
                        moved = true;
                    }
                }
                int e = enc.dequeueOutputBuffer(eInfo, decDone ? 10_000 : 0);
                if (e == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    vTrack = muxer.addTrack(enc.getOutputFormat());
                    if (af != null) aTrack = muxer.addTrack(af);
                    muxer.start();
                    muxerStarted = true;
                    moved = true;
                } else if (e >= 0) {
                    ByteBuffer eb = enc.getOutputBuffer(e);
                    boolean config = (eInfo.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
                    if (!config && eInfo.size > 0 && muxerStarted) {
                        muxer.writeSampleData(vTrack, eb, eInfo);
                        lastVideoPts = eInfo.presentationTimeUs;
                        videoFrames++;
                        while (!audioDone && aex.getSampleTime() >= 0 && aex.getSampleTime() <= lastVideoPts) {
                            aInfo.size = aex.readSampleData(abuf, 0);
                            if (aInfo.size < 0) { audioDone = true; break; }
                            aInfo.offset = 0;
                            aInfo.presentationTimeUs = aex.getSampleTime();
                            aInfo.flags = aex.getSampleFlags();
                            muxer.writeSampleData(aTrack, abuf, aInfo);
                            aex.advance();
                        }
                    }
                    encDone = (eInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    enc.releaseOutputBuffer(e, false);
                    moved = true;
                }
                long now = System.currentTimeMillis();
                if (moved) lastMovementMs = now;
                else if (now - lastMovementMs > 30_000) throw new IOException("أُلغي الضغط لعدم إحراز تقدم. الأصل لم يتغير");
                if (now - lastProgressMs > 5000 && srcDur > 0) {
                    progress.onMessage("جاري ضغط الفيديو: " + Math.min(99, Math.max(0, lastVideoPts * 100 / srcDur)) + " بالمئة");
                    lastProgressMs = now;
                }
            }
            if (!muxerStarted || videoFrames == 0) throw new IOException("ما اتكتبش فيديو في النسخة المضغوطة");
            while (!audioDone && aex.getSampleTime() >= 0) {   // audio that outlasts the last video frame
                aInfo.size = aex.readSampleData(abuf, 0);
                if (aInfo.size < 0) break;
                aInfo.offset = 0;
                aInfo.presentationTimeUs = aex.getSampleTime();
                aInfo.flags = aex.getSampleFlags();
                muxer.writeSampleData(aTrack, abuf, aInfo);
                aex.advance();
            }
            muxer.stop();
            muxerStopped = true;
            return srcDur > 0 ? srcDur : lastVideoPts;
        } finally {
            if (muxer != null) {
                if (muxerStarted && !muxerStopped) { try { muxer.stop(); } catch (Exception ignored) { } }
                try { muxer.release(); } catch (Exception ignored) { }
            }
            if (dec != null) { try { dec.stop(); } catch (Exception ignored) { } try { dec.release(); } catch (Exception ignored) { } }
            if (enc != null) { try { enc.stop(); } catch (Exception ignored) { } try { enc.release(); } catch (Exception ignored) { } }
            if (surface != null) surface.release();
            vex.release();
            aex.release();
            PostProcessor.closeQuietly(inV);
            PostProcessor.closeQuietly(inA);
            PostProcessor.closeQuietly(outFd);
        }
    }

    /** Last video sample time of the finished copy, in microseconds; 0 when unreadable. */
    static long probeEnd(Context ctx, Uri uri) { return probeVideoEndUs(ctx, uri); }

    private static long probeVideoEndUs(Context ctx, Uri uri) {
        MediaExtractor ex = new MediaExtractor();
        try (ParcelFileDescriptor p = ctx.getContentResolver().openFileDescriptor(uri, "r")) {
            if (p == null) return 0;
            ex.setDataSource(p.getFileDescriptor());
            int t = PostProcessor.findTrack(ex, "video/");
            if (t < 0) return 0;
            MediaFormat f = ex.getTrackFormat(t);
            return f.containsKey(MediaFormat.KEY_DURATION) ? f.getLong(MediaFormat.KEY_DURATION) : 0;
        } catch (Exception e) {
            return 0;
        } finally {
            ex.release();
        }
    }
}
