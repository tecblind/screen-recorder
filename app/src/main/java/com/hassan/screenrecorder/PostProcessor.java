package com.hassan.screenrecorder;

import android.content.ContentValues;
import android.content.Context;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Post-recording processing:
 *  - denoise: video passes through untouched; audio decoded, expanded, re-encoded.
 *  - cutSilence: silent ranges removed from BOTH audio and video (video re-encoded,
 *    frames inside removed ranges are dropped and kept frames re-timestamped).
 * Device-only paths; range logic comes from the JVM-tested SilenceDetector.
 */
public final class PostProcessor {
    public interface Progress { void onMessage(String msg); }

    /** Short fixed stage code of the running job; logged with a failure so the log says WHERE it stopped. */
    private static final ThreadLocal<String> STAGE = ThreadLocal.withInitial(() -> "");
    static String stage() { return STAGE.get(); }
    static void stage(String s) { STAGE.set(s); }

    /** Percent reports. The bar callback gets every 1% step; the spoken text goes out at most once per
     *  SAY_GAP_NS and always carries the latest value, so a stale number is skipped instead of queued. */
    static final long SAY_GAP_NS = 2_000_000_000L;
    static volatile java.util.function.IntConsumer percentSink;
    static final class Pct {
        final Progress p; volatile String label; int last = -1; final long gapNs; long lastSayNs; boolean said;
        Pct(Progress p, String label) { this(p, label, SAY_GAP_NS); }
        Pct(Progress p, String label, long gapNs) { this.p = p; this.label = label; this.gapNs = gapNs; }
        synchronized void set(double f) {
            if (f < 0) f = 0; if (f > 1) f = 1;
            int step = (int) Math.floor(f * 100 + 1e-6);
            if (step <= last) return;
            last = step;
            java.util.function.IntConsumer sink = percentSink;
            if (sink != null) sink.accept(step);
            long now = System.nanoTime();
            if (!said || step >= 100 || now - lastSayNs >= gapNs) {
                said = true; lastSayNs = now;
                p.onMessage(label + ": " + step + " بالمئة");
            }
        }
    }
    // per job thread, so two jobs running in parallel never mix stages or percent
    private static final ThreadLocal<Pct> ACTIVE = new ThreadLocal<>();
    private static final ThreadLocal<double[]> ENDS = ThreadLocal.withInitial(() -> new double[] {0.25, 0.5});
    /** st 0 = analysis, 1 = audio pass, 2 = video write; f is the fraction inside that stage. */
    static void pct(int st, double f) {
        Pct x = ACTIVE.get();
        if (x == null) return;
        double[] e = ENDS.get();
        double a = st == 0 ? 0 : st == 1 ? e[0] : e[1], b = st == 0 ? e[0] : st == 1 ? e[1] : 1.0;
        x.set(a + (b - a) * f);
    }
    interface Frac { void at(double f); }

    /** The recording has nothing to remove: a neutral outcome, not a failure. */
    public static final class NothingToRemove extends IOException {
        NothingToRemove(String m) { super(m); }
    }

    /** Muxer output must be opened read+write; some Android versions fail the final stop() on a write-only descriptor. */
    static ParcelFileDescriptor openOutRw(Context ctx, Uri out) throws IOException {
        try {
            ParcelFileDescriptor rw = ctx.getContentResolver().openFileDescriptor(out, "rw");
            if (rw != null) return rw;
        } catch (Exception ignored) { }
        return ctx.getContentResolver().openFileDescriptor(out, "w");
    }

    static final class AudioPacket {
        byte[] data;
        long pts;
        int flags;
    }

    /** Decodes the audio track to mono PCM. Returns null when the file has no audio. */
    /** Sink for streamed PCM windows; len is in samples. */
    interface PcmSink {
        void accept(short[] buf, int len) throws IOException;
    }

    /**
     * Streams decoded mono PCM to sink in decoder-sized windows; returns the exact
     * total sample count. No whole-file buffer is retained by this method.
     * 0 when the file has no audio track or cannot be opened.
     */
    static long streamDecodePcm(Context ctx, Uri in, PcmSink sink) throws IOException {
        return streamDecodePcm(ctx, in, sink, null);
    }

    static long streamDecodePcm(Context ctx, Uri in, PcmSink sink, Frac frac) throws IOException {
        MediaExtractor ex = new MediaExtractor();
        try (ParcelFileDescriptor pfd = ctx.getContentResolver().openFileDescriptor(in, "r")) {
            if (pfd == null) return 0;
            try {
                ex.setDataSource(pfd.getFileDescriptor());
                int track = findTrack(ex, "audio/");
                if (track < 0) return 0;
                ex.selectTrack(track);
                MediaFormat fmt = ex.getTrackFormat(track);
                final long durUs = fmt.containsKey(MediaFormat.KEY_DURATION) ? fmt.getLong(MediaFormat.KEY_DURATION) : 0;
                if (!supportedAudioFormat(fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT),
                        fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE))) {
                    throw new IOException("صيغة الصوت غير مدعومة في هذا الملف");
                }
                MediaCodec dec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
                dec.configure(fmt, null, null, 0);
                dec.start();
                try {
                    MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                    boolean inputDone = false, outputDone = false;
                    long total = 0;
                    while (!outputDone) {
                        if (!inputDone) {
                            int inIdx = dec.dequeueInputBuffer(100_000);
                            if (inIdx >= 0) {
                                ByteBuffer buf = dec.getInputBuffer(inIdx);
                                int size = ex.readSampleData(buf, 0);
                                if (size < 0) {
                                    dec.queueInputBuffer(inIdx, 0, 0, 0,
                                            MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                    inputDone = true;
                                } else {
                                    dec.queueInputBuffer(inIdx, 0, size, ex.getSampleTime(), 0);
                                    ex.advance();
                                }
                            }
                        }
                        int outIdx = dec.dequeueOutputBuffer(info, 100_000);
                        if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            // never ignore a format change: a mid-stream rate/channel
                            // switch would silently corrupt speed or channel layout
                            MediaFormat nf = dec.getOutputFormat();
                            if (!supportedAudioFormat(nf.getInteger(MediaFormat.KEY_CHANNEL_COUNT),
                                    nf.getInteger(MediaFormat.KEY_SAMPLE_RATE))) {
                                throw new IOException("تغيرت صيغة الصوت أثناء القراءة؛ الصيغة غير مدعومة");
                            }
                        } else if (outIdx >= 0) {
                            if (info.size > 0) {
                                ByteBuffer buf = dec.getOutputBuffer(outIdx);
                                buf.position(info.offset);
                                short[] chunk = new short[info.size / 2];
                                buf.order(java.nio.ByteOrder.LITTLE_ENDIAN)
                                        .asShortBuffer().get(chunk);
                                sink.accept(chunk, chunk.length);
                                if (frac != null && durUs > 0) frac.at(Math.min(1.0, info.presentationTimeUs / (double) durUs));
                                total += chunk.length;
                            }
                            dec.releaseOutputBuffer(outIdx, false);
                            if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                outputDone = true;
                            }
                        }
                    }
                    return total;
                } finally {
                    try { dec.stop(); } catch (Exception ignored) { }
                    dec.release();
                }
            } finally {
                ex.release();
            }
        }
    }

    /** Detects silence and re-encodes without it. Returns the output MediaStore URI. */
    public static Uri cutSilence(Context ctx, Uri in, String outName, Progress progress) throws IOException {
        sweepStaleSpills(ctx);
        stage("scan");
        ENDS.set(new double[] {0.25, 0.5});
        ACTIVE.set(new Pct(progress, "جاري البحث عن مقاطع الصمت"));
        progress.onMessage("جاري البحث عن مقاطع الصمت");
        // pass 1: bounded frame-RMS only; the whole PCM never materializes in memory
        RmsAccumulator acc = new RmsAccumulator(AudioPipeline.SAMPLE_RATE);
        long totalSamples = streamDecodePcm(ctx, in, (buf, len) -> acc.accept(buf, 0, len), f -> pct(0, f));
        if (totalSamples == 0) throw new IOException("لا يوجد صوت في هذا التسجيل");
        SilenceDetector det = SilenceDetector.defaults(AudioPipeline.SAMPLE_RATE);
        List<SilenceDetector.Range> keep = det.keepRangesFromRms(acc.finish(), totalSamples);
        long totalUs = totalSamples * 1_000_000L / AudioPipeline.SAMPLE_RATE;
        if (keep.size() == 1 && keep.get(0).startUs == 0 && keep.get(0).endUs >= totalUs) {
            throw new NothingToRemove("لا يوجد صمت واضح لإزالته في هذا التسجيل");
        }
        ACTIVE.get().label = "جاري إزالة الصمت من الصوت والفيديو";
        progress.onMessage("جاري إزالة الصمت من الصوت والفيديو");
        return cutWithKeep(ctx, in, outName, keep, totalSamples, totalUs);
    }

    /** Length of the recording's decoded audio in microseconds (one streaming pass, nothing kept). */
    public static long audioDurationUs(Context ctx, Uri in) throws IOException {
        long n = streamDecodePcm(ctx, in, (buf, len) -> { });
        return n * 1_000_000L / AudioPipeline.SAMPLE_RATE;
    }

    /** User-chosen cut (keep or remove one time range) into a NEW file; the original is untouched.
     *  Same audio/video engine as the silence cut. */
    public static Uri trim(Context ctx, Uri in, String outName, Progress progress,
                           int mode, long startUs, long endUs) throws IOException {
        sweepStaleSpills(ctx);
        long totalSamples = streamDecodePcm(ctx, in, (buf, len) -> { });
        if (totalSamples == 0) throw new IOException("لا يوجد صوت في هذا التسجيل");
        long totalUs = totalSamples * 1_000_000L / AudioPipeline.SAMPLE_RATE;
        TrimPlan plan = TrimPlan.of(mode, startUs, endUs, totalUs);   // re-validated against the real length
        progress.onMessage("جاري قص المدى المطلوب من الصوت والفيديو");
        return cutWithKeep(ctx, in, outName, plan.keep, totalSamples, totalUs);
    }

    /** Playback speed change into a NEW file; the original is untouched. Audio is time-stretched
     *  (same pitch) and video timestamps are scaled, with no video re-encode. Device-only. */
    public static Uri speed(Context ctx, Uri in, String outName, Progress progress, double speed) throws IOException {
        sweepStaleSpills(ctx);
        AacSpill spill = AacSpill.create(spillDir(ctx));
        try {
            AacEncoder enc = new AacEncoder(spill.openWriter());
            try {
                TimeStretch ts = new TimeStretch(speed, enc::accept);
                long total = streamDecodePcm(ctx, in, (buf, len) -> ts.feed(buf, 0, len));
                if (total == 0) throw new IOException("لا يوجد صوت في هذا التسجيل");
                ts.finish();
                enc.finish();
            } finally {
                enc.close();
            }
            progress.onMessage("جاري عمل نسخة بالسرعة الجديدة");
            Uri out = createVideoOutput(ctx, outName);
            try {
                remuxSpeed(in, out, ctx, spill, speed);
            } catch (Exception e) {
                deleteOrphanOutput(ctx, out);
                throw e instanceof IOException ? (IOException) e : new IOException("فشل تغيير السرعة. الأصل لم يتغير");
            }
            return out;
        } finally {
            spill.release();
        }
    }

    private static void remuxSpeed(Uri in, Uri out, Context ctx, AacSpill spill, double speed) throws IOException {
        MediaExtractor ex = new MediaExtractor();
        ParcelFileDescriptor inFd = ctx.getContentResolver().openFileDescriptor(in, "r");
        if (inFd == null) { ex.release(); throw new IOException("تعذر فتح التسجيل الأصلي"); }
        ParcelFileDescriptor outFd = null;
        CountingMuxer muxer = null;
        AacSpill.Reader audio = null;
        boolean stopped = false;
        try {
            audio = spill.openReader();
            ex.setDataSource(inFd.getFileDescriptor());
            int vTrack = findTrack(ex, "video/");
            if (vTrack < 0) throw new IOException("لا يوجد فيديو في هذا التسجيل");
            ex.selectTrack(vTrack);
            MediaFormat vFormat = ex.getTrackFormat(vTrack);
            MediaFormat aacFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, AudioPipeline.SAMPLE_RATE, 1);
            aacFormat.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            aacFormat.setInteger(MediaFormat.KEY_BIT_RATE, 96_000);
            aacFormat.setByteBuffer("csd-0", ByteBuffer.wrap(AAC_LC_44K_MONO_ASC.clone()));
            outFd = openOutRw(ctx, out);
            if (outFd == null) throw new IOException("تعذر فتح ملف الإخراج");
            muxer = new CountingMuxer(outFd.getFileDescriptor());
            long audioOffsetUs = Math.round(scanAudioStartUs(ex, vTrack) / speed);
            int vIdx = muxer.addTrack(vFormat);
            int aIdx = muxer.addTrack(aacFormat);
            muxer.start();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            ByteBuffer buf = ByteBuffer.allocateDirect(1 << 20);
            long lastV = -1;
            while (true) {
                info.size = ex.readSampleData(buf, 0);
                if (info.size < 0) break;
                long vPts = SpeedPlan_scale(ex.getSampleTime(), speed);
                if (vPts <= lastV) vPts = lastV + 1;   // timestamps must stay strictly increasing
                lastV = vPts;
                info.presentationTimeUs = vPts;
                info.flags = ex.getSampleFlags();
                muxer.writeSampleData(vIdx, buf, info);
                while (audio.peek() != null && audio.peek().pts + audioOffsetUs <= vPts) {
                    writeAudio(muxer, aIdx, audio.peek(), audioOffsetUs);
                    audio.advance();
                }
                ex.advance();
            }
            while (audio.peek() != null) {
                writeAudio(muxer, aIdx, audio.peek(), audioOffsetUs);
                audio.advance();
            }
            muxer.stop();
            stopped = true;
        } finally {
            if (muxer != null) {
                if (!stopped) { try { muxer.stop(); } catch (Exception ignored) { } }
                try { muxer.release(); } catch (Exception ignored) { }
            }
            ex.release();
            if (audio != null) audio.closeQuietly();
            closeQuietly(inFd);
            closeQuietly(outFd);
        }
    }

    static long SpeedPlan_scale(long ptsUs, double speed) { return Math.round(ptsUs / speed); }

    private static Uri cutWithKeep(Context ctx, Uri in, String outName, List<SilenceDetector.Range> keep,
                                   long totalSamples, long totalUs) throws IOException {
        // pass 2: stream only the kept samples into the AAC encoder
        KeepCursor cursor = new KeepCursor(keep, AudioPipeline.SAMPLE_RATE);
        AacSpill spill = AacSpill.create(spillDir(ctx));
        try {
            AacEncoder enc = new AacEncoder(spill.openWriter());
            try {
                long[] base = {0};
                stage("audio_pass");
                long pass2 = streamDecodePcm(ctx, in, (buf, len) -> {
                    cursor.feedWindow(buf, base[0], len, enc::accept);
                    base[0] += len;
                }, f -> pct(1, f));
                // exact sample conservation across the two decode passes
                if (pass2 != totalSamples) {
                    throw new IOException("تعذر قراءة الصوت بشكل متطابق؛ لم يتغير التسجيل الأصلي");
                }
                enc.finish();
            } finally {
                enc.close();
            }
            stage("out_create");
            Uri out = createVideoOutput(ctx, outName);
            try {
                stage("video_cut");
                remuxVideo(in, out, ctx, keep, spill, totalUs);
            } catch (Exception e) {
                deleteOrphanOutput(ctx, out);
                throw e;
            }
            return out;
        } finally {
            spill.release();
        }
    }

    /** Where this run's spilled AAC packets live (app-private cache, never user-visible). */
    private static java.io.File spillDir(Context ctx) {
        return new java.io.File(ctx.getCacheDir(), AacSpill.DIR_NAME);
    }

    /** Removes spill files a crashed or killed run left behind; never touches this process's live runs. */
    private static void sweepStaleSpills(Context ctx) {
        try {
            AacSpill.sweepStale(spillDir(ctx));
        } catch (RuntimeException ignored) {
            // housekeeping must never block processing
        }
    }

    /** Mild noise reduction on the audio track; video copied untouched. */
    public static Uri denoise(Context ctx, Uri in, String outName, Progress progress) throws IOException {
        sweepStaleSpills(ctx);
        stage("scan");
        ENDS.set(new double[] {0.4, 0.8});
        ACTIVE.set(new Pct(progress, "جاري تحليل مستوى الضوضاء"));
        progress.onMessage("جاري تحليل مستوى الضوضاء");
        // pass 1: whole-recording loudness levels from the bounded RMS array
        RmsAccumulator acc = new RmsAccumulator(AudioPipeline.SAMPLE_RATE);
        long totalSamples = streamDecodePcm(ctx, in, (buf, len) -> acc.accept(buf, 0, len), f -> pct(0, f));
        if (totalSamples == 0) throw new IOException("لا يوجد صوت في هذا التسجيل");
        double[] levels = AudioMix.expansionLevels(acc.finish());
        ACTIVE.get().label = "جاري تقليل الضوضاء من الصوت";
        progress.onMessage("جاري تقليل الضوضاء من الصوت");
        // pass 2: frame-aligned gate streams into the AAC encoder; gain state never
        // resets per block (thresholds are fixed) and frames are never split
        ExpansionGate gate = new ExpansionGate(AudioPipeline.SAMPLE_RATE, levels[0], levels[1]);
        AacSpill spill = AacSpill.create(spillDir(ctx));
        try {
            AacEncoder enc = new AacEncoder(spill.openWriter());
            try {
                stage("audio_pass");
                long pass2 = streamDecodePcm(ctx, in, (buf, len) -> gate.accept(buf, 0, len, enc::accept), f -> pct(1, f));
                if (pass2 != totalSamples) {
                    throw new IOException("تعذر قراءة الصوت بشكل متطابق؛ لم يتغير التسجيل الأصلي");
                }
                gate.finish(enc::accept);
                enc.finish();
            } finally {
                enc.close();
            }
            stage("out_create");
            Uri out = createVideoOutput(ctx, outName);
            try {
                stage("video_copy");
                ACTIVE.get().label = "جاري حفظ النسخة الجديدة";
                remuxVideo(in, out, ctx, null, spill,
                        totalSamples * 1_000_000L / AudioPipeline.SAMPLE_RATE); // null ranges = passthrough
            } catch (Exception e) {
                deleteOrphanOutput(ctx, out);
                throw e;
            }
            return out;
        } finally {
            spill.release();
        }
    }

    /** A failed process must not leave a pending MediaStore row the sweep would adopt. */
    static void deleteOrphanOutput(Context ctx, Uri out) {
        try { ctx.getContentResolver().delete(out, null, null); } catch (Exception ignored) { }
    }

    /**
     * Streaming PCM -> AAC encoder. Input arrives in arbitrary windows; packets are
     * written straight to the run's {@link AacSpill} (disk), never accumulated in memory.
     * PTS is the exact fed-sample count, so cut and denoise output audio both start at 0
     * with no drift. close() always releases the codec; the caller releases the spill.
     */
    private static final class AacEncoder {
        private final MediaCodec enc;
        private final AacSpill.Writer sink;
        private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        private long pos; // samples fed so far

        AacEncoder(AacSpill.Writer sink) throws IOException {
            this.sink = sink;
            MediaFormat af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC,
                    AudioPipeline.SAMPLE_RATE, 1);
            af.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            af.setInteger(MediaFormat.KEY_BIT_RATE, 96_000);
            MediaCodec c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            try {
                c.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                c.start();
            } catch (RuntimeException e) {
                // a half-built encoder is never handed to the caller's try, so release here
                try { c.release(); } catch (Exception ignored) { }
                throw e;
            }
            enc = c;
        }

        void accept(short[] buf, int off, int len) throws IOException {
            long deadline = System.nanoTime() + 5_000_000_000L;
            int i = off;
            int end = off + len;
            while (i < end) {
                drain();
                int inIdx = enc.dequeueInputBuffer(100_000);
                if (inIdx < 0) {
                    if (System.nanoTime() > deadline) throw new IOException("تعذر إدخال الصوت إلى المرمز");
                    continue;
                }
                ByteBuffer b = enc.getInputBuffer(inIdx);
                b.clear();
                int n = Math.min(b.remaining() / 2, end - i);
                for (int k = 0; k < n; k++) b.putShort(buf[i + k]);
                enc.queueInputBuffer(inIdx, 0, n * 2, pos * 1_000_000L / AudioPipeline.SAMPLE_RATE, 0);
                pos += n;
                i += n;
            }
        }

        /** Drains the codec to EOS, then seals the spill (trailer + flush + close). */
        void finish() throws IOException {
            long deadline = System.nanoTime() + 5_000_000_000L;
            while (true) {
                int inIdx = enc.dequeueInputBuffer(100_000);
                if (inIdx >= 0) {
                    enc.queueInputBuffer(inIdx, 0, 0, pos * 1_000_000L / AudioPipeline.SAMPLE_RATE,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                    break;
                }
                if (System.nanoTime() > deadline) throw new IOException("تعذر إنهاء ترميز الصوت");
            }
            boolean eosSeen = false;
            long drainDeadline = System.nanoTime() + 5_000_000_000L;
            while (!eosSeen) {
                int outIdx = enc.dequeueOutputBuffer(info, 100_000);
                if (outIdx >= 0) {
                    collect(outIdx);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) eosSeen = true;
                } else if (System.nanoTime() > drainDeadline) {
                    throw new IOException("تعذر إنهاء ترميز الصوت");
                }
            }
            sink.finish();
        }

        private void drain() throws IOException {
            int outIdx;
            while ((outIdx = enc.dequeueOutputBuffer(info, 10_000)) >= 0) collect(outIdx);
        }

        private void collect(int outIdx) throws IOException {
            try {
                if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    ByteBuffer buf = enc.getOutputBuffer(outIdx);
                    if (buf == null) throw new IOException("تعذر قراءة حزمة الصوت المرمّزة");
                    byte[] data = new byte[info.size];
                    buf.position(info.offset);
                    buf.get(data);
                    sink.write(data, data.length, info.presentationTimeUs, info.flags);
                }
            } finally {
                // the output buffer is always returned, even when the disk write failed
                enc.releaseOutputBuffer(outIdx, false);
            }
        }

        void close() {
            try { enc.stop(); } catch (Exception ignored) { }
            enc.release();
        }
    }

    /**
     * Writes the final MP4: video frames (all, or only those inside keep ranges,
     * re-encoded with continuous timestamps) plus the processed AAC packets.
     */
    private static void remuxVideo(Uri in, Uri out, Context ctx, List<SilenceDetector.Range> keep,
                                   AacSpill spill, long audioTotalUs) throws IOException {
        MediaExtractor ex = new MediaExtractor();
        ParcelFileDescriptor inFd = ctx.getContentResolver().openFileDescriptor(in, "r");
        if (inFd == null) {
            ex.release();
            throw new IOException("تعذر فتح التسجيل الأصلي");
        }
        ParcelFileDescriptor outFd = null;
        CountingMuxer muxer = null;
        AacSpill.Reader audio = null;
        boolean muxerStopped = false;
        java.io.File tmp = null;
        try {
            audio = spill.openReader();
            ex.setDataSource(inFd.getFileDescriptor());
            int vTrack = findTrack(ex, "video/");
            if (vTrack < 0) throw new IOException("لا يوجد فيديو في هذا التسجيل");
            ex.selectTrack(vTrack);
            MediaFormat vFormat = ex.getTrackFormat(vTrack);
            int width = vFormat.getInteger(MediaFormat.KEY_WIDTH);
            int height = vFormat.getInteger(MediaFormat.KEY_HEIGHT);

            MediaFormat aacFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC,
                    AudioPipeline.SAMPLE_RATE, 1);
            aacFormat.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            aacFormat.setInteger(MediaFormat.KEY_BIT_RATE, 96_000);
            aacFormat.setByteBuffer("csd-0", ByteBuffer.wrap(AAC_LC_44K_MONO_ASC.clone()));

            // Write to a normal cache file (always seekable and read+write), then copy to the final place.
            stage("mux_open");
            tmp = java.io.File.createTempFile("mux", ".mp4", ctx.getCacheDir());
            outFd = ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_WRITE
                    | ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE);
            muxer = new CountingMuxer(outFd.getFileDescriptor());

            if (keep == null) {
                // Passthrough: video keeps its original PTS, so the re-encoded audio
                // (0-based) shifts by the original audio track's start offset to stay
                // on the same timeline instead of resetting to 0.
                long audioOffsetUs = scanAudioStartUs(ex, vTrack);
                final long vDurUs = vFormat.containsKey(MediaFormat.KEY_DURATION) ? vFormat.getLong(MediaFormat.KEY_DURATION) : 0;
                int vTrackIdx = muxer.addTrack(vFormat);
                int aTrackIdx = muxer.addTrack(aacFormat);
                muxer.start();
                MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                ByteBuffer buf = ByteBuffer.allocateDirect(1 << 20);
                while (true) {
                    info.size = ex.readSampleData(buf, 0);
                    if (info.size < 0) break;
                    info.presentationTimeUs = ex.getSampleTime();
                    if (vDurUs > 0) pct(2, Math.min(1.0, info.presentationTimeUs / (double) vDurUs));
                    info.flags = ex.getSampleFlags();
                    muxer.writeSampleData(vTrackIdx, buf, info);
                    long vPts = info.presentationTimeUs;
                    while (audio.peek() != null && audio.peek().pts + audioOffsetUs <= vPts) {
                        writeAudio(muxer, aTrackIdx, audio.peek(), audioOffsetUs);
                        audio.advance();
                    }
                    ex.advance();
                }
                // peek() is null only after the spill's trailer verified; a short or corrupt
                // file throws here, so the muxer is never finalized as a good file
                while (audio.peek() != null) {
                    writeAudio(muxer, aTrackIdx, audio.peek(), audioOffsetUs);
                    audio.advance();
                }
            } else {
                reencodeCut(ex, vTrack, vFormat, width, height, keep, muxer, aacFormat, audio,
                        audioTotalUs);
            }
            // Success path: a failed finalize MUST propagate so the derivative is never
            // published as a good file; the finally below only cleans up after failure.
            stage("mux_stop");
            muxer.stop();
            muxerStopped = true;
        } finally {
            if (muxer != null) {
                if (!muxerStopped) {
                    try { muxer.stop(); } catch (Exception ignored) { }
                }
                try { muxer.release(); } catch (Exception ignored) { }
            }
            ex.release();
            if (audio != null) audio.closeQuietly();
            closeQuietly(inFd);
            closeQuietly(outFd);
            if (tmp != null && !muxerStopped) tmp.delete();
        }
        if (tmp != null) {
            try {
                stage("copy_out");
                copyFileTo(ctx, tmp, out);
            } finally {
                tmp.delete();
            }
        }
    }

    static void copyFileTo(Context ctx, java.io.File src, Uri out) throws IOException {
        try (java.io.InputStream is = new java.io.FileInputStream(src);
             java.io.OutputStream os = ctx.getContentResolver().openOutputStream(out, "w")) {
            if (os == null) throw new IOException("تعذر فتح ملف الإخراج");
            byte[] b = new byte[64 * 1024];
            int n;
            while ((n = is.read(b)) > 0) os.write(b, 0, n);
        }
    }

    static void closeQuietly(ParcelFileDescriptor fd) {
        if (fd != null) {
            try { fd.close(); } catch (Exception ignored) { }
        }
    }

    private static void writeAudio(CountingMuxer muxer, int track, AudioPacket p) {
        writeAudio(muxer, track, p, 0);
    }

    private static void writeAudio(CountingMuxer muxer, int track, AudioPacket p, long offsetUs) {
        MediaCodec.BufferInfo i = new MediaCodec.BufferInfo();
        i.set(0, p.data.length, p.pts + offsetUs, p.flags);
        muxer.writeSampleData(track, ByteBuffer.wrap(p.data), i);
    }

    /** All video sample PTS in container order; rewinds the extractor afterwards. */
    private static long[] scanVideoPts(MediaExtractor ex) {
        java.util.ArrayList<Long> pts = new java.util.ArrayList<>();
        while (true) {
            long t = ex.getSampleTime();
            if (t < 0) break;
            pts.add(t);
            ex.advance();
        }
        ex.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        long[] out = new long[pts.size()];
        for (int i = 0; i < out.length; i++) out[i] = pts.get(i);
        return out;
    }

    /** First audio packet PTS: the audio track's own start offset on the shared
     *  timeline. Keep ranges are computed in decoded-PCM sample time, which starts at
     *  this offset, so ranges shift by it before being applied to video frames. */
    private static long scanAudioStartUs(MediaExtractor ex, int vTrack) {
        int aTrack = findTrack(ex, "audio/");
        if (aTrack < 0) return 0; // cut path already rejected recordings without audio
        ex.unselectTrack(vTrack);
        ex.selectTrack(aTrack);
        long t = ex.getSampleTime();
        ex.unselectTrack(aTrack);
        ex.selectTrack(vTrack);
        ex.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        return Math.max(0, t);
    }

    /** Justified codec tail tolerance: about 4 AAC frames (1024 samples at 44100 Hz is
     *  ~23 ms each) plus container write skew. Grounded in the codec frame size, not an
     *  arbitrary trim. */
    static final long CODEC_TAIL_TOLERANCE_US = 100_000;
    /** AudioSpecificConfig for AAC-LC, 44.1 kHz, mono (object 2, rate index 4, channel config 1). The muxer's MP4
     *  writer needs it for the audio track; a format built without it can fail at stop(). */
    static final byte[] AAC_LC_44K_MONO_ASC = {0x12, 0x08};

    /** True when the video's last frame is accounted for by the audio timeline: audio
     *  that ends long BEFORE the video means the screen tail has no sound data at all
     *  (truncated capture), and cutting it would silently drop real content. */
    static boolean tailAccounted(long videoLastPtsUs, long audioEndOnVideoTimelineUs) {
        return videoLastPtsUs - audioEndOnVideoTimelineUs <= CODEC_TAIL_TOLERANCE_US;
    }

    /** True only for the exact PCM shape this pipeline can handle without reinterpretation. */
    static boolean supportedAudioFormat(int channels, int sampleRate) {
        return channels == 1 && sampleRate == AudioPipeline.SAMPLE_RATE;
    }

    /** Decode + feed the model-planned frames + re-encode with exact mapped PTS.
     *  Repeat carries are served from ONE retained pixel copy (bounded: a single
     *  frame); the walk never waits for a source position the decoder already passed,
     *  and EOS is only reached when the feeder served the ENTIRE plan. */
    private static void reencodeCut(MediaExtractor ex, int vTrack, MediaFormat vFormat,
                                    int width, int height, List<SilenceDetector.Range> keep,
                                    CountingMuxer muxer, MediaFormat aacFormat,
                                    AacSpill.Reader audio, long audioTotalUs) throws IOException {
        long[] framePts = scanVideoPts(ex);
        long audioOffsetUs = scanAudioStartUs(ex, vTrack);
        // keep ranges are in audio sample time; shift onto the video timeline
        java.util.ArrayList<SilenceDetector.Range> videoKeep = new java.util.ArrayList<>();
        for (SilenceDetector.Range r : keep) {
            videoKeep.add(new SilenceDetector.Range(r.startUs + audioOffsetUs, r.endUs + audioOffsetUs));
        }
        // Video track end, from the container; unknown or implausible means we cannot account for a tail.
        long videoEndUs = vFormat.containsKey(MediaFormat.KEY_DURATION)
                ? vFormat.getLong(MediaFormat.KEY_DURATION) : -1;
        if (videoEndUs < framePts[framePts.length - 1]) videoEndUs = -1;
        if (videoEndUs < 0) {
            stage("tail_unknown");
            throw new IOException("لا يمكن قص هذا التسجيل: نهاية الفيديو غير معروفة. التسجيل الأصلي محفوظ كما هو");
        }
        long audioEndUs = audioOffsetUs + audioTotalUs;
        if (!tailAccounted(videoEndUs, audioEndUs)) {
            // Screen video often runs past the last audio packet. That tail has no audio data to judge, so it is
            // never cut: the last kept range is extended to the video end, or the tail is added as its own kept
            // range when the audio's own ending was trimmed as silence. Nothing is removed from the picture here.
            stage("tail_kept");
            int li = videoKeep.size() - 1;
            SilenceDetector.Range lastR = videoKeep.get(li);
            if (lastR.endUs >= audioEndUs - CODEC_TAIL_TOLERANCE_US) {
                videoKeep.set(li, new SilenceDetector.Range(lastR.startUs, videoEndUs));
            } else {
                videoKeep.add(new SilenceDetector.Range(audioEndUs, videoEndUs));
            }
        }
        List<CutTimeline.OutFrame> plan = CutTimeline.plan(framePts, videoKeep);
        if (plan.isEmpty()) {
            stage("plan_empty");
            // all frames fell outside the keep ranges; publishing would produce a
            // video-less file reported as success
            throw new IOException("لم يتبقَّ فيديو ضمن المقاطع المحفوظة");
        }
        long totalOutUs = CutTimeline.totalKeptUs(videoKeep);
        final long cutDurUs = videoEndUs;
        MediaCodec dec = null;
        MediaCodec enc = null;
        stage("video_codec");
        try {
            dec = MediaCodec.createDecoderByType(vFormat.getString(MediaFormat.KEY_MIME));
            dec.configure(vFormat, null, null, 0);
            dec.start();
            MediaFormat encFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
            encFormat.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            encFormat.setInteger(MediaFormat.KEY_BIT_RATE, 6_000_000);
            encFormat.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
            encFormat.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            enc.configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            enc.start();

            stage("video_loop");
            CutFeeder feeder = new CutFeeder(plan);
            byte[] retainedFrame = null;      // one bounded slot: last live-fed frame
            long retainedPts = Long.MIN_VALUE;

            MediaCodec.BufferInfo dInfo = new MediaCodec.BufferInfo();
            boolean decInputDone = false, decOutputDone = false;
            final EncDrain drain = new EncDrain(muxer, aacFormat, audio);
            long lastProgressNs = System.nanoTime();

            while (!drain.done) {
                if (System.nanoTime() - lastProgressNs > 30_000_000_000L) {
                    throw new IOException("تعذر إنهاء ترميز الفيديو: توقف المرمز عن الاستجابة");
                }
                int before = drain.events;
                if (!decInputDone) {
                    int inIdx = dec.dequeueInputBuffer(10_000);
                    if (inIdx >= 0) {
                        drain.events++;
                        ByteBuffer buf = dec.getInputBuffer(inIdx);
                        int size = ex.readSampleData(buf, 0);
                        if (size < 0) {
                            dec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            decInputDone = true;
                        } else {
                            dec.queueInputBuffer(inIdx, 0, size, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                if (!decOutputDone) {
                    int outIdx = dec.dequeueOutputBuffer(dInfo, 10_000);
                    if (outIdx >= 0) {
                        drain.events++;
                        boolean eos = (dInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                        if (dInfo.size > 0 && cutDurUs > 0) pct(2, Math.min(1.0, dInfo.presentationTimeUs / (double) cutDurUs));
                        if (dInfo.size > 0) {
                            for (CutFeeder.Feed f : feeder.onFrame(dInfo.presentationTimeUs)) {
                                if (f.fromRetained) {
                                    if (retainedFrame == null || retainedPts != f.srcPtsUs) {
                                        throw new IOException("تعذر استرجاع صورة الفيديو المطلوبة");
                                    }
                                    feedEncoder(enc, drain, retainedFrame, width, height, f.outPtsUs);
                                } else {
                                    Image src = dec.getOutputImage(outIdx);
                                    if (src == null) throw new IOException("no decoder image");
                                    try {
                                        retainedFrame = imageToBytes(src, width, height);
                                        retainedPts = f.srcPtsUs;
                                        feedEncoder(enc, drain, retainedFrame, width, height, f.outPtsUs);
                                    } finally {
                                        src.close();
                                    }
                                }
                            }
                        }
                        dec.releaseOutputBuffer(outIdx, false);
                        if (eos) {
                            decOutputDone = true;
                            // carries still due after the final frame (dead-zone tails)
                            for (CutFeeder.Feed f : feeder.onEndOfStream()) {
                                if (retainedFrame == null || retainedPts != f.srcPtsUs) {
                                    throw new IOException("تعذر استرجاع صورة الفيديو المطلوبة");
                                }
                                feedEncoder(enc, drain, retainedFrame, width, height, f.outPtsUs);
                            }
                            // never report success with planned frames unserved
                            if (!feeder.complete()) {
                                throw new IOException("تعذر معالجة كل إطارات الفيديو المطلوبة");
                            }
                            // EOS at the total kept duration: the final frame holds
                            // exactly to the end of the kept audio, no longer
                            long deadline = System.nanoTime() + 5_000_000_000L;
                            int inIdx;
                            // the encoder only frees an input slot once its output is taken: drain while waiting
                            while ((inIdx = enc.dequeueInputBuffer(10_000)) < 0) {
                                drain.drainOnce(enc, 0);
                                if (System.nanoTime() > deadline) {
                                    throw new IOException("تعذر إنهاء ترميز الفيديو");
                                }
                            }
                            enc.queueInputBuffer(inIdx, 0, 0, totalOutUs,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        }
                    }
                }
                drain.drainOnce(enc, 10_000);
                if (drain.events != before) lastProgressNs = System.nanoTime();
            }
            if (!drain.muxerStarted) throw new IOException("لم يصدر مرمز الفيديو أي مقطع");
            // drains to the verified trailer; a short or corrupt spill throws instead of ending
            while (audio.peek() != null) {
                writeAudio(muxer, drain.aIdx, audio.peek());
                audio.advance();
            }
        } finally {
            if (dec != null) {
                try { dec.stop(); } catch (Exception ignored) { }
                dec.release();
            }
            if (enc != null) {
                try { enc.stop(); } catch (Exception ignored) { }
                enc.release();
            }
        }
    }

    /** Unsupported shapes are rejected BEFORE any pixel is touched: odd or empty
     *  dimensions and non-3-plane layouts would otherwise corrupt the frame silently. */
    static void checkYuvShape(int w, int h, int planes) throws IOException {
        if (w <= 0 || h <= 0 || (w & 1) != 0 || (h & 1) != 0 || planes != 3) {
            throw new IOException("صيغة صورة الفيديو غير مدعومة");
        }
    }

    /** Only full-image frames of the expected size are supported: a crop rect smaller
     *  than the image, or a source/destination size mismatch, would shift or truncate
     *  pixels silently. Pure and JVM-tested. */
    static void checkFrameBounds(int w, int h, int cropL, int cropT, int cropR, int cropB,
                                 int expectW, int expectH) throws IOException {
        if (w != expectW || h != expectH
                || cropL != 0 || cropT != 0 || cropR != w || cropB != h) {
            throw new IOException("صيغة صورة الفيديو غير مدعومة: قص أو أبعاد مختلفة");
        }
    }

    /** The canonical frame must be exactly one I420 image of the expected size. */
    static void checkFrameLength(int frameLen, int expectW, int expectH) throws IOException {
        if (frameLen != expectW * expectH * 3 / 2) {
            throw new IOException("صيغة صورة الفيديو غير مدعومة: حجم الإطار لا يطابق");
        }
    }

    private static void checkImage(Image img, int expectW, int expectH) throws IOException {
        android.graphics.Rect c = img.getCropRect();
        checkFrameBounds(img.getWidth(), img.getHeight(), c.left, c.top, c.right, c.bottom,
                expectW, expectH);
    }

    /** Canonical tightly-packed I420 copy of a decoder Image (strides normalized). */
    private static byte[] imageToBytes(Image src, int expectW, int expectH) throws IOException {
        checkImage(src, expectW, expectH);
        int w = src.getWidth(), h = src.getHeight();
        checkYuvShape(w, h, src.getPlanes().length);
        byte[] out = new byte[w * h * 3 / 2];
        int pos = 0;
        for (int plane = 0; plane < 3; plane++) {
            Image.Plane pl = src.getPlanes()[plane];
            int rowLen = plane == 0 ? w : w / 2;
            int rows = plane == 0 ? h : h / 2;
            pos = packPlane(pl.getBuffer(), rows, rowLen, pl.getRowStride(), pl.getPixelStride(),
                    out, pos);
        }
        return out;
    }

    /** Writes a canonical I420 frame into an encoder input Image, honoring its strides. */
    private static void bytesToImage(byte[] data, Image dst, int expectW, int expectH) throws IOException {
        checkFrameLength(data.length, expectW, expectH);
        checkImage(dst, expectW, expectH);
        int w = dst.getWidth(), h = dst.getHeight();
        checkYuvShape(w, h, dst.getPlanes().length);
        int pos = 0;
        for (int plane = 0; plane < 3; plane++) {
            Image.Plane pl = dst.getPlanes()[plane];
            int rowLen = plane == 0 ? w : w / 2;
            int rows = plane == 0 ? h : h / 2;
            pos = unpackPlane(data, pos, pl.getBuffer(), rows, rowLen, pl.getRowStride(),
                    pl.getPixelStride());
        }
    }

    /** Plane -> canonical bytes. Bulk row copy when pixels are contiguous (pix == 1);
     *  per-pixel only when the stride layout truly requires it. Pure and JVM-tested. */
    static int packPlane(ByteBuffer buf, int rows, int rowLen, int stride, int pix,
                         byte[] out, int pos) throws IOException {
        if ((long) buf.remaining() < (long) (rows - 1) * stride + (long) (rowLen - 1) * pix + 1) {
            throw new IOException("صيغة صورة الفيديو غير مدعومة");
        }
        if (pix == 1) {
            byte[] row = new byte[rowLen];
            for (int r = 0; r < rows; r++) {
                buf.position(r * stride);
                buf.get(row, 0, rowLen);
                System.arraycopy(row, 0, out, pos, rowLen);
                pos += rowLen;
            }
        } else {
            for (int r = 0; r < rows; r++) {
                for (int c = 0; c < rowLen; c++) {
                    out[pos++] = buf.get(r * stride + c * pix);
                }
            }
        }
        return pos;
    }

    /** Canonical bytes -> plane; bulk when contiguous, per-pixel otherwise. JVM-tested. */
    static int unpackPlane(byte[] data, int pos, ByteBuffer buf, int rows, int rowLen,
                           int stride, int pix) throws IOException {
        if ((long) buf.remaining() < (long) (rows - 1) * stride + (long) (rowLen - 1) * pix + 1) {
            throw new IOException("صيغة صورة الفيديو غير مدعومة");
        }
        if (pix == 1) {
            for (int r = 0; r < rows; r++) {
                buf.position(r * stride);
                buf.put(data, pos, rowLen);
                pos += rowLen;
            }
        } else {
            for (int r = 0; r < rows; r++) {
                for (int c = 0; c < rowLen; c++) {
                    buf.put(r * stride + c * pix, data[pos++]);
                }
            }
        }
        return pos;
    }

    /** Takes finished output from the video encoder into the muxer, interleaving the cut audio.
     *  Called while waiting for an encoder input slot too, so the encoder can never stall on a full output queue. */
    private static final class EncDrain {
        final CountingMuxer muxer; final MediaFormat aacFormat; final AacSpill.Reader audio;
        boolean muxerStarted, done; int vIdx = -1, aIdx = -1, events;
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        EncDrain(CountingMuxer m, MediaFormat a, AacSpill.Reader r) { muxer = m; aacFormat = a; audio = r; }
        void drainOnce(MediaCodec enc, long timeoutUs) throws IOException {
            int idx = enc.dequeueOutputBuffer(info, timeoutUs);
            if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED && !muxerStarted) {
                events++;
                vIdx = muxer.addTrack(enc.getOutputFormat());
                aIdx = muxer.addTrack(aacFormat);
                muxer.start();
                muxerStarted = true;
            } else if (idx >= 0) {
                events++;
                if (muxerStarted && info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    muxer.writeSampleData(vIdx, enc.getOutputBuffer(idx), info);
                    while (audio.peek() != null && audio.peek().pts <= info.presentationTimeUs) {
                        writeAudio(muxer, aIdx, audio.peek());
                        audio.advance();
                    }
                }
                enc.releaseOutputBuffer(idx, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) done = true;
            }
        }
    }

    /** Queues one canonical I420 frame with a hard deadline; no Image ownership held. */
    private static void feedEncoder(MediaCodec enc, EncDrain drain, byte[] frame, int width, int height,
                                    long ptsUs) throws IOException {
        long deadline = System.nanoTime() + 10_000_000_000L;
        int inIdx;
        while ((inIdx = enc.dequeueInputBuffer(10_000)) < 0) {
            drain.drainOnce(enc, 0);   // taking finished output is what frees an input slot
            if (System.nanoTime() > deadline) throw new IOException("تعذر تغذية مرمز الفيديو بالإطارات");
        }
        Image dst = enc.getInputImage(inIdx);
        bytesToImage(frame, dst, width, height);
        enc.queueInputBuffer(inIdx, 0, width * height * 3 / 2, ptsUs, 0);
    }

    static int findTrack(MediaExtractor ex, String prefix) {
        for (int i = 0; i < ex.getTrackCount(); i++) {
            String mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith(prefix)) return i;
        }
        return -1;
    }

    static Uri createVideoOutput(Context ctx, String name) throws IOException {
        ContentValues v = new ContentValues();
        v.put(MediaStore.Video.Media.DISPLAY_NAME, name + ".mp4");
        v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        v.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Screen Recorder");
        v.put(MediaStore.Video.Media.IS_PENDING, 1);
        Uri uri = ctx.getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v);
        if (uri == null) throw new IOException("insert failed");
        return uri;
    }

    static void publish(Context ctx, Uri uri, String spokenName) {
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Video.Media.IS_PENDING, 0);
            ctx.getContentResolver().update(uri, v, null, null);
            RecordingStore.Entry e = new RecordingStore.Entry();
            e.uri = uri.toString();
            e.name = spokenName;
            android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
            r.setDataSource(ctx, uri);
            String d = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
            r.release();
            e.durationMs = d == null ? 0 : Long.parseLong(d);
            e.createdMs = System.currentTimeMillis();
            RecordingStore.add(ctx, e);
        } catch (Exception ignored) { }
    }
}
