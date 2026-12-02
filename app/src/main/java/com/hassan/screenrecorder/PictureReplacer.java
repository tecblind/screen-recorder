package com.hassan.screenrecorder;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;

/** New copy of a saved recording where the whole video shows the user's own picture instead of the
 *  recorded screen; the recording's audio track is copied untouched. The picture is drawn once into a
 *  frame, converted to YUV, and fed to a H.264 encoder at a low frame rate with exact timestamps.
 *  DEVICE-ONLY: the MediaCodec path has never run in a JVM test. Only picture placement and the colour
 *  conversion are unit-tested. The original is only read, and a result that fails the checks is deleted. */
public final class PictureReplacer {
    private PictureReplacer() {}

    static final long FRAME_US = 100_000L;   // 10 frames per second: the picture is still

    /** Frame count for a duration, at least 2 so the encoder always produces a stream. */
    static long frameCount(long durationUs) { return Math.max(2, durationUs / FRAME_US); }

    /** Draw the picture onto a w x h frame as the plan says. srcScale is the bitmap's sample factor. */
    static Bitmap compose(Bitmap img, PicturePlan p, int w, int h, int sample) {
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.drawColor(Color.BLACK);
        Matrix m = new Matrix();
        float s = (float) (p.scale * sample);
        m.postScale(s, s);
        m.postTranslate((float) p.left, (float) p.top);
        c.drawBitmap(img, m, new Paint(Paint.FILTER_BITMAP_FLAG));
        return out;
    }

    /** Pixel size of the picture without decoding it; {0,0} when unreadable. */
    public static int[] imageSize(Context ctx, Uri image) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream in = ctx.getContentResolver().openInputStream(image)) {
            if (in == null) return new int[] {0, 0};
            BitmapFactory.decodeStream(in, null, o);
        } catch (Exception e) {
            return new int[] {0, 0};
        }
        return new int[] {Math.max(0, o.outWidth), Math.max(0, o.outHeight)};
    }

    /** Video width, height and duration (us) of a recording; {0,0,0} when unreadable. */
    public static long[] videoInfo(Context ctx, Uri rec) {
        MediaExtractor ex = new MediaExtractor();
        try (ParcelFileDescriptor p = ctx.getContentResolver().openFileDescriptor(rec, "r")) {
            if (p == null) return new long[3];
            ex.setDataSource(p.getFileDescriptor());
            int t = PostProcessor.findTrack(ex, "video/");
            if (t < 0) return new long[3];
            MediaFormat f = ex.getTrackFormat(t);
            return new long[] {f.getInteger(MediaFormat.KEY_WIDTH), f.getInteger(MediaFormat.KEY_HEIGHT),
                    f.containsKey(MediaFormat.KEY_DURATION) ? f.getLong(MediaFormat.KEY_DURATION) : 0};
        } catch (Exception e) {
            return new long[3];
        } finally {
            ex.release();
        }
    }

    public static Uri replace(Context ctx, Uri rec, Uri image, boolean fill, double zoom, double offX, double offY, PictureRange range,
                              String outName, PostProcessor.Progress progress) throws IOException {
        Uri out = PostProcessor.createVideoOutput(ctx, outName);
        try {
            long srcDur = range.whole() ? run(ctx, rec, image, fill, zoom, offX, offY, out, progress)
                    : runPartial(ctx, rec, image, fill, zoom, offX, offY, range, out, progress);
            if (!VideoCompressor.durationsMatch(srcDur, VideoCompressor.probeEnd(ctx, out))) {
                throw new IOException("مدة النسخة غير مطابقة وحُذفت. الأصل لم يتغير");
            }
            return out;
        } catch (Throwable e) {
            PostProcessor.deleteOrphanOutput(ctx, out);
            if (e instanceof IOException) throw (IOException) e;
            throw new IOException("فشل تغيير الصورة. الأصل لم يتغير");
        }
    }

    private static long run(Context ctx, Uri rec, Uri image, boolean fill, double zoom, double offX, double offY, Uri out,
                            PostProcessor.Progress progress) throws IOException {
        MediaExtractor vex = new MediaExtractor(), aex = new MediaExtractor();
        ParcelFileDescriptor inV = ctx.getContentResolver().openFileDescriptor(rec, "r");
        ParcelFileDescriptor inA = ctx.getContentResolver().openFileDescriptor(rec, "r");
        ParcelFileDescriptor outFd = PostProcessor.openOutRw(ctx, out);
        MediaCodec enc = null;
        MediaMuxer muxer = null;
        boolean muxerStarted = false, muxerStopped = false;
        try {
            if (inV == null || inA == null || outFd == null) throw new IOException("تعذر فتح الملف");
            vex.setDataSource(inV.getFileDescriptor());
            aex.setDataSource(inA.getFileDescriptor());
            int vt = PostProcessor.findTrack(vex, "video/");
            if (vt < 0) throw new IOException("لا يوجد فيديو في هذا التسجيل");
            MediaFormat vf = vex.getTrackFormat(vt);
            if (vf.containsKey(MediaFormat.KEY_ROTATION) && vf.getInteger(MediaFormat.KEY_ROTATION) != 0) {
                throw new IOException("دوران هذا التسجيل غير مدعوم عند تغيير الصورة");
            }
            long srcDur = vf.containsKey(MediaFormat.KEY_DURATION) ? vf.getLong(MediaFormat.KEY_DURATION) : 0;
            if (srcDur <= 0) throw new IOException("مدة التسجيل غير معروفة");
            int w = vf.getInteger(MediaFormat.KEY_WIDTH) & ~1, h = vf.getInteger(MediaFormat.KEY_HEIGHT) & ~1;
            int[] sz = imageSize(ctx, image);
            if (sz[0] <= 0) throw new IOException("تعذر قراءة الصورة");
            PicturePlan plan = PicturePlan.of(fill, zoom, offX, offY, w, h, sz[0], sz[1]);
            int sample = 1;
            while (sz[0] / (sample * 2) >= w && sz[1] / (sample * 2) >= h) sample *= 2;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            Bitmap img;
            try (InputStream in = ctx.getContentResolver().openInputStream(image)) {
                img = in == null ? null : BitmapFactory.decodeStream(in, null, o);
            }
            if (img == null) throw new IOException("تعذر قراءة الصورة");
            Bitmap frame = compose(img, plan, w, h, sample);
            img.recycle();
            int[] px = new int[w * h];
            frame.getPixels(px, 0, w, 0, 0, w, h);
            frame.recycle();
            byte[][] yuv = Yuv.planes(px, w, h);

            int at = PostProcessor.findTrack(aex, "audio/");
            MediaFormat af = null;
            if (at >= 0) { aex.selectTrack(at); af = aex.getTrackFormat(at); }

            MediaFormat ef = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h);
            ef.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            ef.setInteger(MediaFormat.KEY_BIT_RATE, 1_500_000);
            ef.setInteger(MediaFormat.KEY_FRAME_RATE, 10);
            ef.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            enc.configure(ef, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            enc.start();
            muxer = new MediaMuxer(outFd.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);

            progress.onMessage("جاري تغيير الصورة");
            long total = frameCount(srcDur), sent = 0, written = 0, lastPts = -1;
            long lastProgressMs = System.currentTimeMillis(), lastMoveMs = lastProgressMs;
            MediaCodec.BufferInfo eInfo = new MediaCodec.BufferInfo(), aInfo = new MediaCodec.BufferInfo();
            ByteBuffer abuf = ByteBuffer.allocateDirect(1 << 18);
            boolean inDone = false, encDone = false, audioDone = af == null;
            int vTrack = -1, aTrack = -1;
            while (!encDone) {
                boolean moved = false;
                if (!inDone) {
                    int i = enc.dequeueInputBuffer(0);
                    if (i >= 0) {
                        if (sent >= total) {
                            enc.queueInputBuffer(i, 0, 0, sent * FRAME_US, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inDone = true;
                        } else {
                            Image im = enc.getInputImage(i);
                            if (im == null) throw new IOException("المشفر لا يدعم هذا الإدخال");
                            fillImage(im, yuv, w, h);
                            enc.queueInputBuffer(i, 0, w * h * 3 / 2, sent * FRAME_US, 0);
                            sent++;
                        }
                        moved = true;
                    }
                }
                int e = enc.dequeueOutputBuffer(eInfo, 10_000);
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
                        lastPts = eInfo.presentationTimeUs;
                        written++;
                        while (!audioDone && aex.getSampleTime() >= 0 && aex.getSampleTime() <= lastPts) {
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
                if (moved) lastMoveMs = now;
                else if (now - lastMoveMs > 30_000) throw new IOException("أُلغيت العملية لعدم إحراز تقدم. الأصل لم يتغير");
                if (now - lastProgressMs > 5000) {
                    progress.onMessage("جاري تغيير الصورة: " + Math.min(99, sent * 100 / total) + " بالمئة");
                    lastProgressMs = now;
                }
            }
            if (!muxerStarted || written == 0) throw new IOException("ما اتكتبش فيديو في النسخة");
            while (!audioDone && aex.getSampleTime() >= 0) {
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
            return srcDur;
        } finally {
            if (muxer != null) {
                if (muxerStarted && !muxerStopped) { try { muxer.stop(); } catch (Exception ignored) { } }
                try { muxer.release(); } catch (Exception ignored) { }
            }
            if (enc != null) { try { enc.stop(); } catch (Exception ignored) { } try { enc.release(); } catch (Exception ignored) { } }
            vex.release();
            aex.release();
            PostProcessor.closeQuietly(inV);
            PostProcessor.closeQuietly(inA);
            PostProcessor.closeQuietly(outFd);
        }
    }

    private static byte[][] buildYuv(Context ctx, Uri image, boolean fill, double zoom, double offX, double offY, int w, int h) throws IOException {
        int[] sz = imageSize(ctx, image);
        if (sz[0] <= 0) throw new IOException("تعذر قراءة الصورة");
        PicturePlan plan = PicturePlan.of(fill, zoom, offX, offY, w, h, sz[0], sz[1]);
        int sample = 1;
        while (sz[0] / (sample * 2) >= w && sz[1] / (sample * 2) >= h) sample *= 2;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        Bitmap img;
        try (InputStream in = ctx.getContentResolver().openInputStream(image)) {
            img = in == null ? null : BitmapFactory.decodeStream(in, null, o);
        }
        if (img == null) throw new IOException("تعذر قراءة الصورة");
        Bitmap frame = compose(img, plan, w, h, sample);
        img.recycle();
        int[] px = new int[w * h];
        frame.getPixels(px, 0, w, 0, 0, w, h);
        frame.recycle();
        return Yuv.planes(px, w, h);
    }

    /** Part of the recording gets the picture; every other frame is decoded and re-encoded as it was
     *  (same size, 4 Mbps). Frame times are the recording's own. DEVICE-ONLY, never run in a JVM test. */
    private static long runPartial(Context ctx, Uri rec, Uri image, boolean fill, double zoom, double offX, double offY,
                                   PictureRange range, Uri out, PostProcessor.Progress progress) throws IOException {
        MediaExtractor vex = new MediaExtractor(), aex = new MediaExtractor();
        ParcelFileDescriptor inV = ctx.getContentResolver().openFileDescriptor(rec, "r");
        ParcelFileDescriptor inA = ctx.getContentResolver().openFileDescriptor(rec, "r");
        ParcelFileDescriptor outFd = PostProcessor.openOutRw(ctx, out);
        MediaCodec dec = null, enc = null;
        MediaMuxer muxer = null;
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
                throw new IOException("دوران هذا التسجيل غير مدعوم عند تغيير الصورة");
            }
            long srcDur = vf.containsKey(MediaFormat.KEY_DURATION) ? vf.getLong(MediaFormat.KEY_DURATION) : 0;
            if (srcDur <= 0) throw new IOException("مدة التسجيل غير معروفة");
            int w = vf.getInteger(MediaFormat.KEY_WIDTH) & ~1, h = vf.getInteger(MediaFormat.KEY_HEIGHT) & ~1;
            byte[][] yuv = buildYuv(ctx, image, fill, zoom, offX, offY, w, h);
            int at = PostProcessor.findTrack(aex, "audio/");
            MediaFormat af = null;
            if (at >= 0) { aex.selectTrack(at); af = aex.getTrackFormat(at); }

            MediaFormat ef = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h);
            ef.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            ef.setInteger(MediaFormat.KEY_BIT_RATE, 4_000_000);
            ef.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
            ef.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            enc.configure(ef, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            enc.start();
            vf.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            dec = MediaCodec.createDecoderByType(vf.getString(MediaFormat.KEY_MIME));
            dec.configure(vf, null, null, 0);
            dec.start();
            muxer = new MediaMuxer(outFd.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);

            progress.onMessage("جاري تغيير الصورة في الجزء المحدد");
            MediaCodec.BufferInfo dInfo = new MediaCodec.BufferInfo(), eInfo = new MediaCodec.BufferInfo(), aInfo = new MediaCodec.BufferInfo();
            ByteBuffer abuf = ByteBuffer.allocateDirect(1 << 18);
            boolean inDone = false, decEos = false, eosSent = false, encDone = false, audioDone = af == null;
            int vTrack = -1, aTrack = -1, held = -1;
            long frames = 0, written = 0, lastPts = -1, lastProgressMs = System.currentTimeMillis(), lastMoveMs = lastProgressMs;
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
                if (held < 0 && !decEos) {
                    int o = dec.dequeueOutputBuffer(dInfo, 0);
                    if (o >= 0) {
                        if ((dInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) decEos = true;
                        if (dInfo.size > 0) held = o; else dec.releaseOutputBuffer(o, false);
                        moved = true;
                    }
                }
                if (held >= 0) {
                    int ei = enc.dequeueInputBuffer(0);
                    if (ei >= 0) {
                        Image dst = enc.getInputImage(ei);
                        if (dst == null) throw new IOException("المشفر لا يدعم هذا الإدخال");
                        if (range.contains(dInfo.presentationTimeUs)) fillImage(dst, yuv, w, h);
                        else {
                            Image src = dec.getOutputImage(held);
                            if (src == null || src.getWidth() < w || src.getHeight() < h) throw new IOException("أبعاد الفيديو المفكوك غير متوقعة");
                            copyImage(src, dst, w, h);
                            src.close();
                        }
                        enc.queueInputBuffer(ei, 0, w * h * 3 / 2, dInfo.presentationTimeUs, 0);
                        dec.releaseOutputBuffer(held, false);
                        held = -1;
                        frames++;
                        moved = true;
                    }
                }
                if (decEos && held < 0 && !eosSent) {
                    int ei = enc.dequeueInputBuffer(0);
                    if (ei >= 0) { enc.queueInputBuffer(ei, 0, 0, Math.max(0, lastPts) + 1, MediaCodec.BUFFER_FLAG_END_OF_STREAM); eosSent = true; moved = true; }
                }
                int e = enc.dequeueOutputBuffer(eInfo, 0);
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
                        lastPts = eInfo.presentationTimeUs;
                        written++;
                        while (!audioDone && aex.getSampleTime() >= 0 && aex.getSampleTime() <= lastPts) {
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
                if (moved) lastMoveMs = now;
                else if (now - lastMoveMs > 30_000) throw new IOException("أُلغيت العملية لعدم إحراز تقدم. الأصل لم يتغير");
                else { try { Thread.sleep(5); } catch (InterruptedException ignored) { } }
                if (now - lastProgressMs > 5000) {
                    progress.onMessage("جاري تغيير الصورة: " + Math.min(99, Math.max(0, lastPts * 100 / srcDur)) + " بالمئة");
                    lastProgressMs = now;
                }
            }
            if (!muxerStarted || written == 0) throw new IOException("ما اتكتبش فيديو في النسخة");
            while (!audioDone && aex.getSampleTime() >= 0) {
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
            return srcDur;
        } finally {
            if (muxer != null) {
                if (muxerStarted && !muxerStopped) { try { muxer.stop(); } catch (Exception ignored) { } }
                try { muxer.release(); } catch (Exception ignored) { }
            }
            if (dec != null) { try { dec.stop(); } catch (Exception ignored) { } try { dec.release(); } catch (Exception ignored) { } }
            if (enc != null) { try { enc.stop(); } catch (Exception ignored) { } try { enc.release(); } catch (Exception ignored) { } }
            vex.release();
            aex.release();
            PostProcessor.closeQuietly(inV);
            PostProcessor.closeQuietly(inA);
            PostProcessor.closeQuietly(outFd);
        }
    }

    /** Copy a decoded frame into the encoder's Image plane by plane, honouring both sides' strides. */
    static void copyImage(Image src, Image dst, int w, int h) {
        Image.Plane[] sp = src.getPlanes(), dp = dst.getPlanes();
        for (int k = 0; k < 3; k++) {
            int pw = k == 0 ? w : w / 2, ph = k == 0 ? h : h / 2;
            ByteBuffer sb = sp[k].getBuffer(), db = dp[k].getBuffer();
            int srs = sp[k].getRowStride(), sps = sp[k].getPixelStride(), drs = dp[k].getRowStride(), dps = dp[k].getPixelStride();
            for (int r = 0; r < ph; r++) for (int c = 0; c < pw; c++) db.put(r * drs + c * dps, sb.get(r * srs + c * sps));
        }
    }

    /** Copy planar YUV into the encoder's Image honouring row and pixel strides. */
    static void fillImage(Image im, byte[][] yuv, int w, int h) {
        Image.Plane[] pl = im.getPlanes();
        for (int k = 0; k < 3; k++) {
            int pw = k == 0 ? w : w / 2, ph = k == 0 ? h : h / 2;
            ByteBuffer b = pl[k].getBuffer();
            int rs = pl[k].getRowStride(), ps = pl[k].getPixelStride();
            byte[] src = yuv[k];
            for (int r = 0; r < ph; r++) {
                int base = r * rs;
                if (ps == 1) { b.position(base); b.put(src, r * pw, pw); }
                else for (int c = 0; c < pw; c++) b.put(base + c * ps, src[r * pw + c]);
            }
        }
    }
}
