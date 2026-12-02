package com.hassan.screenrecorder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;

/**
 * Local, manual-share diagnostic text for one original recording. Counters only: no audio,
 * no URIs, no paths, no device or account identifiers. One small file per recording in
 * app-private storage, deleted with the recording's list entry, bounded to MAX_FILES.
 * The text reports what was counted; it never states a cause, and zero counters do not
 * prove nothing was lost (several paths are not measured, see the NOT-MEASURED line).
 */
public final class RecordingReport {
    static final int MAX_FILES = 50;
    static final String DIR = "reports";

    /** Aggregated reader counters for one kind of source (system or mic), summed over pause/resume. */
    public static final class Src {
        public String name;
        public int opens;            // times a reader was started (pause/resume starts a new one)
        public boolean stereo;
        public long produced, overflowDrops, reads, shortReads, zeroReads, negReads;
        public long framesRead;      // sample frames returned by AudioRecord.read
        public long readSpanMs;      // sum over readers of (last read return - first read return)
        public long rawPeak,outPeak,measuredSamples;
        public double rawSquares,outSquares;
        public long rawZeroRuns, rawZeroMaxMs, outZeroRuns, outZeroMaxMs; // exact-zero runs of 1 ms or more: as captured, and after live denoise and gain
        public long maxGapMs;        // longest time between two consecutive read returns
        public long consumed, droppedLate;
        public boolean died;
    }

    public static final class Snapshot {
        public int versionCode;
        public String versionName = "";
        public long durationMs;
        public boolean liveDenoiseOnMic;
        public String micSourceName = "";
        public int audioKbps;
        public int micGainPct; public boolean micBoost;
        public boolean hasInternal, hasMic;
        public List<Src> sources = new java.util.ArrayList<>();
        public long silentWindows, rebaseCount, encoderDroppedSamples, pendingDrops;
        public long samplesFedToEncoder;
        public boolean teardownIncomplete, mixThreadDied, audibleSeen;
        public int pauseResumeCount;
        public long createdMs;       // recording session start, epoch ms; lets a report be paired with a file
    }

    private RecordingReport() { }

    public static String build(Snapshot s) {
        StringBuilder b = new StringBuilder();
        b.append("Screen Recorder capture report\n");
        b.append("build=").append(s.versionName).append(" code=").append(s.versionCode).append('\n');
        if (s.createdMs > 0) {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
            f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            b.append("recording_started_utc=").append(f.format(new java.util.Date(s.createdMs))).append('\n');
        }
        b.append("saved_duration_s=").append(String.format(Locale.US, "%.1f", s.durationMs / 1000.0)).append('\n');
        b.append("encoder_clock_samples=").append(s.samplesFedToEncoder)
                .append(" (=").append(String.format(Locale.US, "%.1f", s.samplesFedToEncoder / 44100.0)).append(" s)\n");
        b.append("mic_gain_percent=").append(s.micGainPct).append(" mic_boost=").append(s.micBoost).append('\n');
        if (s.audioKbps > 0) b.append("audio_kbps=").append(s.audioKbps).append('\n');
        if (s.micSourceName != null && !s.micSourceName.isEmpty()) b.append("mic_source=").append(s.micSourceName).append('\n');
        b.append("live_denoise_on_mic=").append(s.liveDenoiseOnMic ? "yes" : "no").append('\n');
        b.append("sources: system=").append(s.hasInternal ? "yes" : "no")
                .append(" mic=").append(s.hasMic ? "yes" : "no")
                .append(" pause_resume=").append(s.pauseResumeCount).append('\n');
        for (Src r : s.sources) {
            b.append(r.name).append(": opens=").append(r.opens)
                    .append(" stereo=").append(r.stereo ? "yes" : "no")
                    .append(" reads=").append(r.reads)
                    .append(" short_reads=").append(r.shortReads)
                    .append(" zero_reads=").append(r.zeroReads)
                    .append(" negative_reads=").append(r.negReads)
                    .append(" frames_read=").append(r.framesRead)
                    .append(" (=").append(String.format(Locale.US, "%.1f", r.framesRead / 44100.0)).append(" s)")
                    .append(" read_span_s=").append(String.format(Locale.US, "%.1f", r.readSpanMs / 1000.0))
                    .append(" max_gap_ms=").append(r.maxGapMs)
                    .append(" chunks=").append(r.produced)
                    .append(" queue_overflow_drops=").append(r.overflowDrops)
                    .append(" mixed=").append(r.consumed)
                    .append(" late_drops=").append(r.droppedLate)
                    .append(" raw_pcm_peak=").append(r.rawPeak).append(" out_pcm_peak=").append(r.outPeak)
                    .append(" raw_pcm_rms=").append(r.measuredSamples>0?Math.sqrt(r.rawSquares/r.measuredSamples):0)
                    .append(" out_pcm_rms=").append(r.measuredSamples>0?Math.sqrt(r.outSquares/r.measuredSamples):0)
                    .append(" measured_samples=").append(r.measuredSamples)
                    .append(" zero_runs_1ms_raw=").append(r.rawZeroRuns).append(" longest_raw_ms=").append(r.rawZeroMaxMs)
                    .append(" zero_runs_1ms_out=").append(r.outZeroRuns).append(" longest_out_ms=").append(r.outZeroMaxMs)
                    .append(" reader_died=").append(r.died ? "yes" : "no").append('\n');
        }
        b.append("silent_windows_inserted=").append(s.silentWindows).append('\n');
        b.append("clock_rebases=").append(s.rebaseCount).append('\n');
        b.append("encoder_dropped_samples=").append(s.encoderDroppedSamples).append('\n');
        b.append("before_start_drops=").append(s.pendingDrops).append('\n');
        b.append("teardown_incomplete=").append(s.teardownIncomplete ? "yes" : "no")
                .append(" mix_thread_died=").append(s.mixThreadDied ? "yes" : "no")
                .append(" audible_seen=").append(s.audibleSeen ? "yes" : "no").append('\n');
        b.append("notes: encoder_clock_samples is the encoder's sample clock; it counts samples fed plus clock slots ")
                .append("skipped when a window was dropped, so it is not a count of audio actually encoded. ")
                .append("max_gap_ms is the longest interval between two read() returns; it includes the reader's own ")
                .append("processing and excludes startup, so it is not by itself a device delay measure.\n");
        b.append("NOT-MEASURED: codec output quality, device-side audio path before AudioRecord, ")
                .append("video-side timing. Counters are observations, not a cause; ")
                .append("zero values do not rule out loss.\n");
        return b.toString();
    }

    // ---- storage (app-private, bounded, tied to the list entry) ----

    static String fileName(String uri) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(uri.getBytes(StandardCharsets.UTF_8));
            StringBuilder h = new StringBuilder("report_");
            for (int i = 0; i < 8; i++) h.append(String.format("%02x", d[i]));
            return h.append(".txt").toString();
        } catch (Exception e) {
            return "report_" + Integer.toHexString(uri.hashCode()) + ".txt";
        }
    }

    static synchronized void save(File base, String uri, String text) throws java.io.IOException {
        File dir = new File(base, DIR);
        dir.mkdirs();
        File f = new File(dir, fileName(uri));
        File tmp = new File(dir, f.getName() + ".tmp");
        try (java.io.FileOutputStream os = new java.io.FileOutputStream(tmp)) {
            os.write(text.getBytes(StandardCharsets.UTF_8));
            os.getFD().sync();
        }
        if (!tmp.renameTo(f)) { f.delete(); if (!tmp.renameTo(f)) { tmp.delete(); throw new java.io.IOException("rename"); } }
        trim(dir, MAX_FILES);
    }

    static synchronized String load(File base, String uri) {
        File f = new File(new File(base, DIR), fileName(uri));
        if (!f.isFile()) return null;
        try {
            return new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        } catch (Exception e) { return null; }
    }

    static synchronized void delete(File base, String uri) {
        new File(new File(base, DIR), fileName(uri)).delete();
    }

    static void trim(File dir, int max) {
        File[] fs = dir.listFiles((d, n) -> n.startsWith("report_") && n.endsWith(".txt"));
        if (fs == null || fs.length <= max) return;
        java.util.Arrays.sort(fs, (a, c) -> Long.compare(a.lastModified(), c.lastModified()));
        for (int i = 0; i < fs.length - max; i++) fs[i].delete();
    }
}
