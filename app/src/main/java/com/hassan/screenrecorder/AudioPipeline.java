package com.hassan.screenrecorder;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.media.MediaRecorder;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.ArrayBlockingQueue;

/**
 * Records mic and/or internal playback (AudioPlaybackCapture, Android 10+),
 * mixes them in a wall-clock-paced window loop (PacedMixer), optionally applies a
 * stateful mild expander to the mic, and encodes AAC 44100 Hz mono.
 * Timing design: readers stamp every full chunk with its capture wall time; the mixer
 * emits one window per wall-clock window, so output duration tracks real time and a
 * stalled source can never compress or starve another. Device-only class; the pacing
 * and mixing logic runs in JVM tests.
 */
public final class AudioPipeline {
    public static final int SAMPLE_RATE = 44100;
    private static final int CHUNK = 2048;                 // 46.4 ms mono
    static final String[] MIC_SOURCE_NAMES = {"الميكروفون العادي", "ميكروفون التعرف على الصوت", "ميكروفون الكاميرا", "الميكروفون الخام دون معالجة"};
    static int sourceConstant(int choice) {
        switch (choice) {
            case 1: return MediaRecorder.AudioSource.VOICE_RECOGNITION;
            case 2: return MediaRecorder.AudioSource.CAMCORDER;
            case 3: return MediaRecorder.AudioSource.UNPROCESSED;
            default: return MediaRecorder.AudioSource.MIC;
        }
    }
    /** Chosen mic source and a spoken note when the phone could not use it. UNPROCESSED needs explicit device support. */
    static final class SourcePlan {
        final int choice; final String note;
        SourcePlan(int choice, String note) { this.choice = choice; this.note = note; }
    }
    static SourcePlan planSource(int choice, boolean unprocessedSupported) {
        if (choice < 0 || choice > 3) choice = 0;
        if (choice == 3 && !unprocessedSupported)
            return new SourcePlan(0, "هذا الهاتف لا يدعم الميكروفون الخام، سيُستخدم الميكروفون العادي");
        return new SourcePlan(choice, null);
    }
    private volatile int micChoice = 0;
    private volatile int kbps = 128;
    volatile String sourceNote;       // spoken by the service when the chosen source could not be used
    volatile int usedMicChoice = 0;
    public void configure(int micChoice, int kbps, String initialNote) {
        this.micChoice = micChoice; this.kbps = kbps == 96 ? 96 : 128; this.sourceNote = initialNote; this.usedMicChoice = micChoice;
    }
    private static final int QUEUE_DEPTH = 64;             // ~3 s of capture
    private static final int BUFFER_MS = 500;              // capture jitter absorption + overrun slack

    public interface Callback {
        void onFormat(MediaFormat format);
        void onPacket(ByteBuffer data, MediaCodec.BufferInfo info);
        void onError(String message);
    }

    private final boolean useInternal, useMic, denoise;
    private final long basePtsUs;
    private final Callback callback;
    private AacEncoder encoder;
    private EncoderFeed feed;
    private java.util.function.LongSupplier shiftSupplier;
    private volatile boolean teardownIncomplete;
    private volatile String mixThreadDied;

    /** Supplies the video pause shift (us) so audio PTS uses the same rebased timebase. */
    public void setShiftSupplier(java.util.function.LongSupplier s) { this.shiftSupplier = s; }

    private volatile boolean micBoostOn;
    public void setMicBoost(boolean on) { micBoostOn = on; }
    private volatile int internalGainPct = 100, micGainPct = 100;

    /** Per-source level in percent (100 = unchanged), applied before the mix. */
    public void setGains(int internalPct, int micPct) { internalGainPct = internalPct; micGainPct = micPct; }

    public boolean teardownIncomplete() { return teardownIncomplete; }
    private PcmSource internalSource, micSource;
    private ArrayBlockingQueue<PacedMixer.Chunk> internalQueue, micQueue;
    private PacedMixer mixer;
    private Thread mixThread;
    private volatile boolean running;
    private long wallBaseUs;
    private final java.util.List<PcmSource> allSources = new java.util.ArrayList<>();
    private volatile int pauseResumeCount;

    private static final class PcmSource {
        AudioRecord rec;
        Thread thread;
        final boolean stereo;
        PcmSource(boolean stereo) { this.stereo = stereo; }
        volatile boolean alive = true;
        volatile String died;      // non-null when the reader thread crashed
        volatile long produced;
        volatile long overflowDrops; // chunks dropped because the queue was full
        boolean isMic;
        // read-side counters for the capture report (written only by the reader thread)
        volatile long reads, shortReads, zeroReads, negReads, framesRead, maxGapMs;
        volatile long rawPeak, outPeak, measuredSamples;
        volatile double rawSquares, outSquares;
        volatile long rawZeroRuns, rawZeroMaxMs, outZeroRuns, outZeroMaxMs;
        volatile long firstReadNs, lastReadNs;
    }

    public AudioPipeline(boolean useInternal, boolean useMic, boolean denoise, long basePtsUs, Callback cb) {
        this.useInternal = useInternal;
        this.useMic = useMic;
        this.denoise = denoise;
        this.basePtsUs = basePtsUs;
        this.callback = cb;
    }

    public void start(MediaProjection projection, long wallBaseUs) throws IOException {
        this.wallBaseUs = wallBaseUs;
        MediaFormat af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 1);
        af.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        af.setInteger(MediaFormat.KEY_BIT_RATE, kbps * 1000);
        af.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384);
        MediaCodec codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        codec.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        codec.start();
        encoder = new MediaCodecEncoder(codec);
        running = true;
        internalQueue = useInternal ? new ArrayBlockingQueue<>(QUEUE_DEPTH) : null;
        micQueue = useMic ? new ArrayBlockingQueue<>(QUEUE_DEPTH) : null;
        if (useInternal) internalSource = openInternal(projection);
        if (useMic) micSource = openMic();
        if (internalSource == null && micSource == null) {
            throw new IOException("تعذر فتح أي مصدر صوت");
        }
        mixer = new PacedMixer(internalQueue, micQueue, CHUNK, SAMPLE_RATE,
                () -> System.nanoTime() / 1000L - wallBaseUs, this::feed);
        mixThread = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);
            try {
                while (running) mixer.pumpOnce();
                mixer.flush();        // emit the captured tail instead of discarding it
                if (feed != null) feed.finish();
            } catch (Throwable t) {
                // never die silently: surface as a recording failure instead of truncated audio
                mixThreadDied = String.valueOf(t);
                callback.onError("خطأ في معالجة الصوت أثناء التسجيل");
            }
        }, "audio-mix");
        mixThread.start();
    }

    private PcmSource openInternal(MediaProjection projection) {
        PcmSource s = tryOpenInternal(projection, AudioFormat.CHANNEL_IN_STEREO, true);
        if (s == null) s = tryOpenInternal(projection, AudioFormat.CHANNEL_IN_MONO, false);
        return s;
    }

    private static int bufferBytes(boolean stereo) {
        int channels = stereo ? 2 : 1;
        int min = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                stereo ? AudioFormat.CHANNEL_IN_STEREO : AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT);
        int want = SAMPLE_RATE * channels * 2 * BUFFER_MS / 1000;
        return Math.max(Math.max(min * 4, min), want);
    }

    private PcmSource tryOpenInternal(MediaProjection projection, int channelMask, boolean stereo) {
        try {
            AudioPlaybackCaptureConfiguration cfg = new AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build();
            AudioFormat fmt = new AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(channelMask)
                    .build();
            AudioRecord rec = new AudioRecord.Builder()
                    .setAudioPlaybackCaptureConfig(cfg)
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(bufferBytes(stereo))
                    .build();
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                rec.release();
                return null;
            }
            PcmSource s = spawn(rec, internalQueue, false, stereo);
            return s;
        } catch (Exception e) {
            return null;
        }
    }

    private PcmSource openMic() {
        try {
            AudioRecord rec = null;
            int choice = micChoice;
            if (choice != 0) {
                try {
                    rec = new AudioRecord(sourceConstant(choice), SAMPLE_RATE,
                            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferBytes(false));
                    if (rec.getState() != AudioRecord.STATE_INITIALIZED) { rec.release(); rec = null; }
                } catch (Exception e) { rec = null; }
                if (rec == null) {
                    sourceNote = "تعذر فتح " + MIC_SOURCE_NAMES[choice] + "، سيُستخدم الميكروفون العادي";
                    usedMicChoice = 0;
                }
            }
            if (rec == null) {
                rec = new AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferBytes(false));
                if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                    rec.release();
                    return null;
                }
            }
            return spawn(rec, micQueue, true, false);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Reader thread: accumulates exact full chunks (CHUNK mono samples after any
     * downmix). AudioRecord delivers a CONTIGUOUS sample stream, so chunks are stamped
     * by sample count from a single wall-clock anchor (first chunk's estimated start),
     * not by per-read completion time: scheduling jitter in read() then has zero effect
     * on placement, and the captured stream is preserved sample-for-sample. Any crash is
     * recorded in died instead of killing the thread silently. The queue is bounded; a
     * full queue drops the newest chunk and counts it.
     */
    private PcmSource spawn(AudioRecord rec, ArrayBlockingQueue<PacedMixer.Chunk> queue, boolean isMic, boolean stereo) {
        PcmSource s = new PcmSource(stereo); // immutable before capture thread starts
        s.rec = rec;
        s.isMic = isMic;
        synchronized (allSources) { allSources.add(s); }
        Denoiser denoiser = (isMic && denoise) ? new Denoiser(SAMPLE_RATE) : null;
        final MicBoost boost = isMic && micBoostOn ? new MicBoost(SAMPLE_RATE) : null;
        final ZeroRuns rawZ = new ZeroRuns(SAMPLE_RATE), outZ = new ZeroRuns(SAMPLE_RATE);
        s.thread = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
            try {
                rec.startRecording();
                final int frameSamples = CHUNK * (s.stereo ? 2 : 1); // shorts per full chunk
                final long chunkDurUs = CHUNK * 1_000_000L / SAMPLE_RATE;
                short[] acc = new short[frameSamples];
                int filled = 0;
                long firstPts = -1;   // wall-clock estimate of the very first sample
                long seq = 0;         // chunks completed; placement is seq * duration from anchor
                while (s.alive) {
                    int want = frameSamples - filled;
                    int n = rec.read(acc, filled, want);
                    long nowNs = System.nanoTime();   // report counters only, no behavior change
                    s.reads++;
                    if (s.firstReadNs == 0) s.firstReadNs = nowNs;
                    else { long gap = (nowNs - s.lastReadNs) / 1_000_000L; if (gap > s.maxGapMs) s.maxGapMs = gap; }
                    s.lastReadNs = nowNs;
                    if (n < 0) { s.negReads++; s.died = "اقرأ-خطأ-" + n; break; } // DEAD_OBJECT etc.: flag, don't spin
                    if (n == 0) { s.zeroReads++; continue; }
                    if (n < want) s.shortReads++;
                    s.framesRead += n / (s.stereo ? 2 : 1);
                    filled += n;
                    if (filled < frameSamples) continue;
                    long nowWall = System.nanoTime() / 1000L - wallBaseUs;
                    if (firstPts < 0) firstPts = nowWall - chunkDurUs;
                    short[] mono = s.stereo ? AudioMix.downmixToMono(acc) : acc.clone();
                    rawZ.feed(mono, mono.length);
                    for(short v:mono){s.rawPeak=Math.max(s.rawPeak,Math.abs((int)v));s.rawSquares+=(double)v*v;}
                    s.measuredSamples+=mono.length;
                    if (denoiser != null) mono = denoiser.process(mono);
                    mono = boost != null ? boost.process(mono, micGainPct) : AudioMix.applyGain(mono, isMic ? micGainPct : internalGainPct);
                    outZ.feed(mono, mono.length);
                    for(short v:mono){s.outPeak=Math.max(s.outPeak,Math.abs((int)v));s.outSquares+=(double)v*v;}
                    s.rawZeroRuns = rawZ.runs; s.rawZeroMaxMs = rawZ.longestMs();
                    s.outZeroRuns = outZ.runs; s.outZeroMaxMs = outZ.longestMs();
                    if (queue.offer(new PacedMixer.Chunk(firstPts + seq * CHUNK * 1_000_000L / SAMPLE_RATE, mono))) s.produced++;
                    else s.overflowDrops++;
                    seq++;
                    filled = 0;
                }
                // flush the partial tail chunk so the last fraction of a window is not lost
                if (filled > 0) {
                    short[] tail;
                    if (s.stereo) {
                        short[] part = new short[filled];
                        System.arraycopy(acc, 0, part, 0, filled);
                        tail = AudioMix.downmixToMono(part);
                    } else {
                        tail = new short[filled];
                        System.arraycopy(acc, 0, tail, 0, filled);
                    }
                    if (tail.length > 0 && firstPts >= 0) {
                        if (denoiser != null) tail = denoiser.process(tail);
                        tail = boost != null ? boost.process(tail, micGainPct) : AudioMix.applyGain(tail, isMic ? micGainPct : internalGainPct);
                        if (queue.offer(new PacedMixer.Chunk(firstPts + seq * CHUNK * 1_000_000L / SAMPLE_RATE, tail))) s.produced++;
                        else s.overflowDrops++;
                    }
                }
            } catch (Throwable t) {
                s.died = String.valueOf(t);
            } finally {
                try { rec.stop(); } catch (Exception ignored) { }
                try { rec.release(); } catch (Exception ignored) { }
            }
        }, isMic ? "pcm-mic" : "pcm-internal");
        s.thread.start();
        return s;
    }

    /**
     * Encodes one mixed window. The EncoderFeed is created on the first window with its
     * wall-clock position as the PTS base, so the encoded audio starts where capture
     * actually started (the AudioRecord startup latency), not at zero. Every window is
     * passed its video-style target (capture wall minus the pause shift); the feed keeps
     * the sample-count clock between windows and re-anchors to the target only beyond half
     * a window, so pause jumps, compensated drops and long-run drift never accumulate into
     * A/V skew. The feed slices to the codec's real buffer capacity and never drops a
     * sample silently; any bounded-retry drop is counted and the clock advances past it.
     */
    private void feed(short[] pcm, long windowPtsUs) {
        if (feed == null) feed = new EncoderFeed(encoder, packetSink, windowPtsUs, SAMPLE_RATE);
        long target = windowPtsUs - (shiftSupplier == null ? 0 : shiftSupplier.getAsLong());
        feed.feed(pcm, 0, pcm.length, target);
    }

    private final EncoderFeed.PacketSink packetSink = new EncoderFeed.PacketSink() {
        @Override public void onFormat(Object format) { callback.onFormat((MediaFormat) format); }
        @Override public void onPacket(java.nio.ByteBuffer data, PacketInfo pi) {
            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
            bi.set(pi.offset, pi.size, pi.ptsUs, pi.flags);
            callback.onPacket(data, bi);
        }
        @Override public void onError(String message) { callback.onError(message); }
    };

    /** Pause capture: stop readers (their partial tails flush into the queues, which the
     *  mixer keeps draining), then collapse only the truly empty pause gap. */
    public void pause() {
        pauseResumeCount++;
        kill(internalSource); internalSource = null;
        kill(micSource); micSource = null;
        if (mixer != null) mixer.beginGapCollapse(); // only explicit pause collapses the timeline
    }

    public void resume(MediaProjection projection) {
        if (useInternal && internalSource == null) internalSource = openInternal(projection);
        if (useMic && micSource == null) micSource = openMic();
    }

    public long samplesCaptured() { return feed == null ? 0 : feed.samplesFed(); }

    public boolean capturedSilenceOnly() { return samplesCaptured() > 0 && !(feed != null && feed.anyAudible); }

    public long encoderDroppedSamples() { return feed == null ? 0 : feed.droppedSamples; }

    public boolean hasInternal() { return internalSource != null; }
    public boolean hasMic() { return micSource != null; }

    /** Human-readable per-source diagnostics for the finished recording. */
    public String diagnosticSummary() {
        StringBuilder sb = new StringBuilder();
        appendDiag(sb, "نظام", internalSource, mixer == null ? null : mixer.statsA());
        appendDiag(sb, "ميك", micSource, mixer == null ? null : mixer.statsB());
        if (feed != null && feed.droppedSamples > 0) sb.append(" مشفر-مسقط=").append(feed.droppedSamples);
        if (teardownIncomplete) sb.append(" تفريغ-غير-مكتمل!");
        if (mixThreadDied != null) sb.append(" توقف-معالجة!");
        return sb.toString().trim();
    }

    private static void appendDiag(StringBuilder sb, String name, PcmSource s, PacedMixer.Stats st) {
        if (s == null && st == null) return;
        sb.append(name).append(": ");
        sb.append("مقاطع=").append(s == null ? 0 : s.produced);
        if (s != null && s.overflowDrops > 0) sb.append(" فائض-مسقط=").append(s.overflowDrops);
        if (st != null) sb.append(" مستهلك=").append(st.consumed).append(" متأخر=").append(st.droppedLate);
        if (s != null && s.died != null) sb.append(" توقف-قارئ!");
        sb.append(" | ");
    }

    /** Counters for the manual-share capture report. Sums every reader this recording opened
     *  (pause/resume replaces readers, so the live source fields alone would miss earlier ones). */
    public RecordingReport.Snapshot reportSnapshot() {
        RecordingReport.Snapshot r = new RecordingReport.Snapshot();
        r.liveDenoiseOnMic = useMic && denoise;
        r.micSourceName = useMic ? MIC_SOURCE_NAMES[usedMicChoice] + " (" + usedMicChoice + ")" : "";
        r.audioKbps = kbps;
        r.micGainPct = micGainPct; r.micBoost = micBoostOn;
        r.hasInternal = useInternal;
        r.hasMic = useMic;
        r.pauseResumeCount = pauseResumeCount;
        RecordingReport.Src sys = new RecordingReport.Src(); sys.name = "system";
        RecordingReport.Src mic = new RecordingReport.Src(); mic.name = "mic";
        java.util.List<PcmSource> copy;
        synchronized (allSources) { copy = new java.util.ArrayList<>(allSources); }
        for (PcmSource p : copy) {
            RecordingReport.Src d = p.isMic ? mic : sys;
            d.opens++;
            d.stereo |= p.stereo;
            d.produced += p.produced; d.overflowDrops += p.overflowDrops;
            d.reads += p.reads; d.shortReads += p.shortReads; d.zeroReads += p.zeroReads; d.negReads += p.negReads;
            d.framesRead += p.framesRead;
            d.rawPeak = Math.max(d.rawPeak,p.rawPeak); d.outPeak = Math.max(d.outPeak,p.outPeak);
            d.measuredSamples += p.measuredSamples; d.rawSquares += p.rawSquares; d.outSquares += p.outSquares;
            if (p.firstReadNs != 0) d.readSpanMs += (p.lastReadNs - p.firstReadNs) / 1_000_000L;
            d.maxGapMs = Math.max(d.maxGapMs, p.maxGapMs);
            d.rawZeroRuns += p.rawZeroRuns; d.rawZeroMaxMs = Math.max(d.rawZeroMaxMs, p.rawZeroMaxMs);
            d.outZeroRuns += p.outZeroRuns; d.outZeroMaxMs = Math.max(d.outZeroMaxMs, p.outZeroMaxMs);
            d.died |= p.died != null;
        }
        if (mixer != null) {
            sys.consumed = mixer.statsA().consumed; sys.droppedLate = mixer.statsA().droppedLate;
            mic.consumed = mixer.statsB().consumed; mic.droppedLate = mixer.statsB().droppedLate;
            r.silentWindows = mixer.statsA().silentWindows + mixer.statsB().silentWindows;
        }
        if (sys.opens > 0) r.sources.add(sys);
        if (mic.opens > 0) r.sources.add(mic);
        if (feed != null) {
            r.rebaseCount = feed.rebaseCount;
            r.encoderDroppedSamples = feed.droppedSamples;
            r.samplesFedToEncoder = feed.samplesFed();
            r.audibleSeen = feed.anyAudible;
        }
        r.teardownIncomplete = teardownIncomplete;
        r.mixThreadDied = mixThreadDied != null;
        return r;
    }

    public boolean hadReaderDeath() {
        return (internalSource != null && internalSource.died != null)
                || (micSource != null && micSource.died != null);
    }

    public boolean hadProcessingDeath() { return mixThreadDied != null; }

    private void kill(PcmSource s) {
        if (s == null) return;
        s.alive = false;
        if (s.thread != null) {
            try { s.thread.join(1500); } catch (InterruptedException ignored) { }
        }
    }

    public void stop() {
        running = false;
        kill(internalSource);
        kill(micSource);
        if (mixer != null) mixer.stop();
        if (mixThread != null) {
            try { mixThread.join(5000); } catch (InterruptedException ignored) { }
            if (mixThread.isAlive()) {
                try { mixThread.join(3000); } catch (InterruptedException ignored) { }
            }
            if (mixThread.isAlive()) {
                // hard stop: bounded loops exit at the next 50ms step, then the thread ends
                if (feed != null) feed.abort();
                mixThread.interrupt();
                try { mixThread.join(1500); } catch (InterruptedException ignored) { }
            }
            if (mixThread.isAlive()) {
                // never release a codec a live thread may still touch: leak it, flag it
                teardownIncomplete = true;
                return;
            }
        }
        try { if (encoder != null) encoder.stop(); } catch (Exception ignored) { }
        try { if (encoder != null) encoder.release(); } catch (Exception ignored) { }
    }
}
