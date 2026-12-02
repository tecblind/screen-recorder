package com.hassan.screenrecorder;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Disk-backed holder for the AAC packets of ONE post-process run, so the compressed
 * audio no longer has to stay in memory until the output file is written.
 *
 * File layout (big-endian, via DataOutputStream):
 *   int  MAGIC, int VERSION
 *   repeated: int size (>= 0), long ptsUs, int flags, byte[size]
 *   trailer:  int -1, int packetCount, long lastPtsUs, int END_MAGIC
 *
 * The trailer is written only by a successful {@link Writer#finish()}. A reader accepts
 * the stream ONLY when it ends with a valid trailer whose count and last PTS match what
 * was read and nothing follows it. Any other end (cut anywhere, including inside a field,
 * a missing trailer, extra bytes, a bad size, a PTS that goes backwards) is an
 * IOException, never a normal end of audio.
 *
 * Pure Java: JVM-testable without MediaCodec.
 */
final class AacSpill {
    static final int MAGIC = 0x41414353;      // "AACS"
    static final int VERSION = 1;
    static final int END_MAGIC = 0x454E4421;  // "END!"
    /** Far above any AAC-LC mono frame; rejects a corrupt size before allocating. */
    static final int MAX_PACKET_BYTES = 64 * 1024;
    static final String PREFIX = "aac_spill_";
    static final String DIR_NAME = "aac_spill";
    /** Leftovers younger than this are never swept. */
    static final long STALE_AFTER_MS = 60L * 60L * 1000L;

    /** Files of runs alive in THIS process; the sweep never touches them. */
    private static final Set<File> ACTIVE = Collections.synchronizedSet(new HashSet<File>());

    private final File file;
    private final Object lock = new Object();
    private Writer writer;
    private Reader reader;
    private boolean released;

    private AacSpill(File file) {
        this.file = file;
    }

    /** Creates and registers a fresh spill file under dir (created if needed). */
    static AacSpill create(File dir) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new IOException("تعذر إنشاء مجلد التخزين المؤقت للصوت");
        }
        File f = File.createTempFile(PREFIX, ".bin", dir);
        ACTIVE.add(f);
        return new AacSpill(f);
    }

    File file() {
        return file;
    }

    /** Opens the single writer. On failure the stream is closed and the spill stays releasable. */
    Writer openWriter() throws IOException {
        synchronized (lock) {
            if (released) throw new IOException("الملف المؤقت للصوت محذوف");
            if (writer != null) throw new IOException("الكاتب مفتوح بالفعل");
            FileOutputStream fos = new FileOutputStream(file);
            try {
                writer = new Writer(fos);
            } catch (IOException | RuntimeException e) {
                try { fos.close(); } catch (IOException ignored) { }
                throw e;
            }
            return writer;
        }
    }

    /** Opens a validating reader over the finished file. */
    Reader openReader() throws IOException {
        synchronized (lock) {
            if (released) throw new IOException("الملف المؤقت للصوت محذوف");
            if (writer == null || !writer.finished) {
                throw new IOException("ملف الصوت المؤقت لم يكتمل بعد");
            }
            FileInputStream fis = new FileInputStream(file);
            try {
                reader = new Reader(fis);
            } catch (IOException | RuntimeException e) {
                try { fis.close(); } catch (IOException ignored) { }
                throw e;
            }
            return reader;
        }
    }

    /** Closes anything still open, deletes the file, unregisters it. Safe to call repeatedly. */
    void release() {
        Writer w;
        Reader r;
        synchronized (lock) {
            released = true;
            w = writer;
            r = reader;
            writer = null;
            reader = null;
        }
        if (w != null) w.abort();
        if (r != null) r.closeQuietly();
        // a file that could not be deleted stays registered here, so the sweep never
        // races a path this process still considers its own
        boolean gone = !file.exists() || file.delete();
        if (gone) ACTIVE.remove(file);
    }

    /** Test hook and diagnostics. */
    static boolean isActive(File f) {
        return ACTIVE.contains(f);
    }

    /**
     * Deletes leftover spill files (a crash or kill skipped release()) that are not alive in
     * this process and are older than minAgeMs. Returns how many were deleted.
     */
    static int sweepStale(File dir, Set<File> active, long nowMs, long minAgeMs) {
        File[] files = dir.listFiles();
        if (files == null) return 0;
        int deleted = 0;
        for (File f : files) {
            if (!f.isFile() || !f.getName().startsWith(PREFIX)) continue;
            if (active.contains(f)) continue;
            if (nowMs - f.lastModified() < minAgeMs) continue;
            if (f.delete()) deleted++;
        }
        return deleted;
    }

    /** Sweep using this process's registry and the standard age. */
    static int sweepStale(File dir) {
        Set<File> snapshot;
        synchronized (ACTIVE) {
            snapshot = new HashSet<>(ACTIVE);
        }
        return sweepStale(dir, snapshot, System.currentTimeMillis(), STALE_AFTER_MS);
    }

    /** Buffered writer; every failure surfaces as IOException. */
    static final class Writer {
        private final DataOutputStream out;
        private int count;
        private long lastPts = -1;
        private boolean finished;
        private boolean closed;

        Writer(OutputStream raw) throws IOException {
            out = new DataOutputStream(new BufferedOutputStream(raw, 32 * 1024));
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
        }

        void write(byte[] data, int len, long ptsUs, int flags) throws IOException {
            if (finished || closed) throw new IOException("الكاتب مغلق");
            if (len < 0 || len > data.length || len > MAX_PACKET_BYTES) {
                throw new IOException("حجم حزمة صوت غير صالح: " + len);
            }
            if (ptsUs < 0 || ptsUs < lastPts) {
                throw new IOException("توقيت حزمة الصوت غير متسلسل");
            }
            out.writeInt(len);
            out.writeLong(ptsUs);
            out.writeInt(flags);
            out.write(data, 0, len);
            count++;
            lastPts = ptsUs;
        }

        int count() {
            return count;
        }

        /** Writes the trailer, flushes and closes. Any error propagates; nothing is swallowed. */
        void finish() throws IOException {
            if (finished) return;
            if (closed) throw new IOException("الكاتب مغلق");
            try {
                out.writeInt(-1);
                out.writeInt(count);
                out.writeLong(lastPts);
                out.writeInt(END_MAGIC);
                out.flush();
                closed = true;
                out.close();
                finished = true;
            } catch (IOException | RuntimeException e) {
                closed = true;
                try { out.close(); } catch (IOException ignored) { }
                throw e;
            }
        }

        /** Failure path: close without a trailer (the file is then unreadable by design). */
        void abort() {
            if (closed) return;
            closed = true;
            try { out.close(); } catch (IOException ignored) { }
        }
    }

    /** One-packet lookahead reader with full validation. */
    static final class Reader implements AutoCloseable {
        private final DataInputStream in;
        private final InputStream raw;
        private PostProcessor.AudioPacket current;
        private boolean done;
        private int count;
        private long lastPts = -1;

        Reader(InputStream raw) throws IOException {
            this.raw = raw;
            in = new DataInputStream(new BufferedInputStream(raw, 32 * 1024));
            try {
                if (readInt("رأس الملف") != MAGIC) throw new IOException("ملف الصوت المؤقت غير صالح");
                if (readInt("رأس الملف") != VERSION) throw new IOException("إصدار ملف الصوت المؤقت غير مدعوم");
                load();
            } catch (IOException | RuntimeException e) {
                closeQuietly();
                throw e;
            }
        }

        /** Next packet, or null ONLY after a valid trailer was verified. Does not advance. */
        PostProcessor.AudioPacket peek() {
            return current;
        }

        void advance() throws IOException {
            if (done) return;
            load();
        }

        int packetsRead() {
            return count;
        }

        private int readInt(String what) throws IOException {
            try {
                return in.readInt();
            } catch (EOFException e) {
                throw new IOException("ملف الصوت المؤقت مقطوع عند " + what);
            }
        }

        private long readLong(String what) throws IOException {
            try {
                return in.readLong();
            } catch (EOFException e) {
                throw new IOException("ملف الصوت المؤقت مقطوع عند " + what);
            }
        }

        private void load() throws IOException {
            int size = readInt("حقل الحجم");
            if (size == -1) {
                int expected = readInt("الخاتمة");
                long expectedLast = readLong("الخاتمة");
                int end = readInt("الخاتمة");
                if (end != END_MAGIC) throw new IOException("خاتمة ملف الصوت المؤقت تالفة");
                if (expected != count) {
                    throw new IOException("عدد حزم الصوت لا يطابق: " + count + " من " + expected);
                }
                if (expectedLast != lastPts) throw new IOException("توقيت آخر حزمة لا يطابق");
                if (in.read() != -1) throw new IOException("بيانات زائدة بعد خاتمة ملف الصوت");
                done = true;
                current = null;
                return;
            }
            if (size < 0 || size > MAX_PACKET_BYTES) {
                throw new IOException("حجم حزمة صوت تالف: " + size);
            }
            long pts = readLong("توقيت الحزمة");
            int flags = readInt("علامات الحزمة");
            if (pts < 0 || pts < lastPts) throw new IOException("توقيت حزمة الصوت غير متسلسل");
            byte[] data = new byte[size];
            try {
                in.readFully(data);
            } catch (EOFException e) {
                throw new IOException("ملف الصوت المؤقت مقطوع داخل بيانات الحزمة");
            }
            PostProcessor.AudioPacket p = new PostProcessor.AudioPacket();
            p.data = data;
            p.pts = pts;
            p.flags = flags;
            current = p;
            count++;
            lastPts = pts;
        }

        void closeQuietly() {
            try { in.close(); } catch (IOException ignored) { }
            try { raw.close(); } catch (IOException ignored) { }
        }

        @Override
        public void close() {
            closeQuietly();
        }
    }
}
