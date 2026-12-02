package com.hassan.screenrecorder;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** Pure-JVM tests of the disk spill: format, corruption handling, failure and lifecycle. */
public class AacSpillTest {
    private File dir;

    @Before
    public void setUp() throws Exception {
        dir = Files.createTempDirectory("aacspill").toFile();
    }

    @After
    public void tearDown() {
        File[] fs = dir.listFiles();
        if (fs != null) for (File f : fs) f.delete();
        dir.delete();
    }

    // ---- helpers -------------------------------------------------------------------

    private static byte[] packetData(int seed, int len) {
        byte[] b = new byte[len];
        new Random(seed).nextBytes(b);
        return b;
    }

    /** A valid spill image built with the real writer. */
    private static byte[] validImage(int n) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        AacSpill.Writer w = new AacSpill.Writer(bos);
        for (int i = 0; i < n; i++) {
            byte[] d = packetData(i, 5 + i % 7);
            w.write(d, d.length, 1000L * i, i % 2);
        }
        w.finish();
        return bos.toByteArray();
    }

    private static AacSpill.Reader reader(byte[] img) throws IOException {
        return new AacSpill.Reader(new ByteArrayInputStream(img));
    }

    /** Drains a reader the way the consumers do; returns the packets seen. */
    private static List<PostProcessor.AudioPacket> drain(AacSpill.Reader r) throws IOException {
        List<PostProcessor.AudioPacket> out = new ArrayList<>();
        while (r.peek() != null) {
            out.add(r.peek());
            r.advance();
        }
        return out;
    }

    private static void expectIo(byte[] img) {
        try {
            AacSpill.Reader r = reader(img);
            drain(r);
            fail("expected IOException for image of " + img.length + " bytes");
        } catch (IOException expected) {
            // fail loud, never a normal end of audio
        }
    }

    /** Stream that fails after a byte budget, like a full disk. */
    private static final class FailingOut extends OutputStream {
        private int budget;
        FailingOut(int budget) { this.budget = budget; }
        @Override public void write(int b) throws IOException {
            if (budget-- <= 0) throw new IOException("ENOSPC");
        }
        @Override public void write(byte[] b, int off, int len) throws IOException {
            if (budget < len) { budget = 0; throw new IOException("ENOSPC"); }
            budget -= len;
        }
    }

    // ---- round trip ----------------------------------------------------------------

    @Test
    public void roundTripPreservesEveryPacketInOrder() throws Exception {
        byte[] img = validImage(200);
        AacSpill.Reader r = reader(img);
        List<PostProcessor.AudioPacket> got = drain(r);
        assertEquals(200, got.size());
        assertEquals(200, r.packetsRead());
        for (int i = 0; i < 200; i++) {
            assertEquals(1000L * i, got.get(i).pts);
            assertEquals(i % 2, got.get(i).flags);
            assertArrayEquals(packetData(i, 5 + i % 7), got.get(i).data);
        }
    }

    @Test
    public void emptyStreamIsValidAndEndsOnlyAfterTrailer() throws Exception {
        AacSpill.Reader r = reader(validImage(0));
        assertNull(r.peek());
        assertEquals(0, r.packetsRead());
    }

    @Test
    public void peekIsStableUntilAdvance() throws Exception {
        AacSpill.Reader r = reader(validImage(3));
        PostProcessor.AudioPacket a = r.peek();
        assertTrue(a == r.peek());
        r.advance();
        assertEquals(1000L, r.peek().pts);
    }

    @Test
    public void duplicateEqualPtsIsAccepted() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        AacSpill.Writer w = new AacSpill.Writer(bos);
        w.write(new byte[]{1}, 1, 500L, 0);
        w.write(new byte[]{2}, 1, 500L, 0);
        w.finish();
        assertEquals(2, drain(reader(bos.toByteArray())).size());
    }

    // ---- truncation / corruption: every cut point must fail loud --------------------

    @Test
    public void everyTruncationPointFails() throws Exception {
        byte[] img = validImage(6);
        for (int cut = 0; cut < img.length; cut++) {
            expectIo(Arrays.copyOf(img, cut));
        }
    }

    @Test
    public void missingTrailerAtPacketBoundaryFails() throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        AacSpill.Writer w = new AacSpill.Writer(bos);
        w.write(new byte[]{9, 9}, 2, 0L, 0);
        w.abort(); // no trailer: simulates a crash after a complete packet
        try { w.finish(); fail("aborted writer must not finish"); } catch (IOException expected) { }
        // abort flushed nothing past the buffer; build the exact boundary image by hand
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(raw);
        d.writeInt(AacSpill.MAGIC); d.writeInt(AacSpill.VERSION);
        d.writeInt(2); d.writeLong(0L); d.writeInt(0); d.write(new byte[]{9, 9});
        expectIo(raw.toByteArray());
    }

    @Test
    public void partialSizeFieldFails() throws Exception {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(raw);
        d.writeInt(AacSpill.MAGIC); d.writeInt(AacSpill.VERSION);
        d.writeByte(0); d.writeByte(0); // 2 of the 4 size bytes
        expectIo(raw.toByteArray());
    }

    @Test
    public void negativeAndHugeSizesFail() throws Exception {
        for (int bad : new int[]{-2, -99, Integer.MIN_VALUE, AacSpill.MAX_PACKET_BYTES + 1, Integer.MAX_VALUE}) {
            ByteArrayOutputStream raw = new ByteArrayOutputStream();
            DataOutputStream d = new DataOutputStream(raw);
            d.writeInt(AacSpill.MAGIC); d.writeInt(AacSpill.VERSION);
            d.writeInt(bad);
            d.writeLong(0L); d.writeInt(0);
            expectIo(raw.toByteArray());
        }
    }

    @Test
    public void badMagicVersionAndEmptyFileFail() throws Exception {
        expectIo(new byte[0]);
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(raw);
        d.writeInt(0x12345678); d.writeInt(AacSpill.VERSION);
        expectIo(raw.toByteArray());
        raw.reset();
        d.writeInt(AacSpill.MAGIC); d.writeInt(99);
        expectIo(raw.toByteArray());
    }

    private static byte[] handTrailer(int packets, int claimedCount, long claimedLast, int endMagic,
                                      boolean extra) throws IOException {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(raw);
        d.writeInt(AacSpill.MAGIC); d.writeInt(AacSpill.VERSION);
        long last = -1;
        for (int i = 0; i < packets; i++) {
            d.writeInt(1); d.writeLong(10L * i); d.writeInt(0); d.writeByte(i);
            last = 10L * i;
        }
        d.writeInt(-1); d.writeInt(claimedCount); d.writeLong(claimedLast == Long.MIN_VALUE ? last : claimedLast);
        d.writeInt(endMagic);
        if (extra) d.writeByte(7);
        return raw.toByteArray();
    }

    @Test
    public void trailerCountMismatchFails() throws Exception {
        // dropped packets: file holds 2, trailer says 3 (and the reverse)
        expectIo(handTrailer(2, 3, Long.MIN_VALUE, AacSpill.END_MAGIC, false));
        expectIo(handTrailer(3, 2, Long.MIN_VALUE, AacSpill.END_MAGIC, false));
        // sanity: the same builder with matching values is accepted
        assertEquals(2, drain(reader(handTrailer(2, 2, Long.MIN_VALUE, AacSpill.END_MAGIC, false))).size());
    }

    @Test
    public void trailerLastPtsMismatchFails() throws Exception {
        expectIo(handTrailer(2, 2, 12345L, AacSpill.END_MAGIC, false));
    }

    @Test
    public void badEndMagicAndTrailingBytesFail() throws Exception {
        expectIo(handTrailer(2, 2, Long.MIN_VALUE, 0x0BADBAD0, false));
        expectIo(handTrailer(2, 2, Long.MIN_VALUE, AacSpill.END_MAGIC, true));
    }

    @Test
    public void ptsGoingBackwardsFailsOnReadAndWrite() throws Exception {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(raw);
        d.writeInt(AacSpill.MAGIC); d.writeInt(AacSpill.VERSION);
        d.writeInt(1); d.writeLong(100L); d.writeInt(0); d.writeByte(1);
        d.writeInt(1); d.writeLong(50L); d.writeInt(0); d.writeByte(2);
        d.writeInt(-1); d.writeInt(2); d.writeLong(50L); d.writeInt(AacSpill.END_MAGIC);
        expectIo(raw.toByteArray());

        AacSpill.Writer w = new AacSpill.Writer(new ByteArrayOutputStream());
        w.write(new byte[]{1}, 1, 100L, 0);
        try { w.write(new byte[]{1}, 1, 99L, 0); fail(); } catch (IOException expected) { }
        try { w.write(new byte[]{1}, 1, -5L, 0); fail(); } catch (IOException expected) { }
    }

    @Test
    public void writerRejectsOversizeAndBadLength() throws Exception {
        AacSpill.Writer w = new AacSpill.Writer(new ByteArrayOutputStream());
        try { w.write(new byte[AacSpill.MAX_PACKET_BYTES + 1], AacSpill.MAX_PACKET_BYTES + 1, 0L, 0); fail(); }
        catch (IOException expected) { }
        try { w.write(new byte[4], 5, 0L, 0); fail(); } catch (IOException expected) { }
        try { w.write(new byte[4], -1, 0L, 0); fail(); } catch (IOException expected) { }
    }

    // ---- write failure (full disk) --------------------------------------------------

    @Test
    public void diskFullDuringWritePropagates() throws Exception {
        // the buffered stream hands bytes to the sink in 32 KB chunks, so a small budget
        // fails at the first flush: header write must not hide it
        boolean failed = false;
        try {
            AacSpill.Writer w = new AacSpill.Writer(new FailingOut(10));
            for (int i = 0; i < 20000 && !failed; i++) {
                w.write(new byte[200], 200, i, 0);
            }
            w.finish();
        } catch (IOException e) {
            failed = true;
        }
        assertTrue("a full disk must surface as IOException", failed);
    }

    @Test
    public void diskFullAtFinishPropagatesAndBlocksFurtherUse() throws Exception {
        AacSpill.Writer w = new AacSpill.Writer(new FailingOut(8 + 20));
        w.write(new byte[4], 4, 0L, 0); // fits the buffer
        try { w.finish(); fail("flush of trailer must fail"); } catch (IOException expected) { }
        try { w.write(new byte[1], 1, 5L, 0); fail("writer is closed after a failure"); }
        catch (IOException expected) { }
    }

    @Test
    public void closeFailureAtFinishPropagates() throws Exception {
        OutputStream closeFails = new OutputStream() {
            @Override public void write(int b) { }
            @Override public void close() throws IOException { throw new IOException("close failed"); }
        };
        AacSpill.Writer w = new AacSpill.Writer(closeFails);
        w.write(new byte[]{1}, 1, 0L, 0);
        try { w.finish(); fail("close error must not be swallowed"); } catch (IOException expected) { }
    }

    // ---- lifecycle: files, release, sweep -------------------------------------------

    @Test
    public void fullFileRoundTripAndReleaseDeletesAndUnregisters() throws Exception {
        AacSpill s = AacSpill.create(dir);
        File f = s.file();
        assertTrue(f.exists());
        assertTrue(AacSpill.isActive(f));
        AacSpill.Writer w = s.openWriter();
        for (int i = 0; i < 50; i++) w.write(packetData(i, 30), 30, 20L * i, 0);
        w.finish();
        AacSpill.Reader r = s.openReader();
        assertEquals(50, drain(r).size());
        s.release();
        assertFalse(f.exists());
        assertFalse(AacSpill.isActive(f));
        s.release(); // idempotent
        try { s.openReader(); fail("released spill cannot be reopened"); } catch (IOException expected) { }
    }

    @Test
    public void releaseAfterFailureWithWriterOpenCleansEverything() throws Exception {
        AacSpill s = AacSpill.create(dir);
        File f = s.file();
        AacSpill.Writer w = s.openWriter();
        w.write(new byte[]{1, 2, 3}, 3, 0L, 0);
        // simulated encode failure: no finish(), caller's finally releases
        s.release();
        assertFalse(f.exists());
        assertFalse(AacSpill.isActive(f));
    }

    @Test
    public void unfinishedFileIsNeverReadable() throws Exception {
        AacSpill s = AacSpill.create(dir);
        s.openWriter().write(new byte[]{1}, 1, 0L, 0);
        try { s.openReader(); fail("reader must refuse a file whose writer never finished"); }
        catch (IOException expected) { }
        s.release();
    }

    @Test
    public void corruptedFileOnDiskFailsAndReleaseStillCleans() throws Exception {
        AacSpill s = AacSpill.create(dir);
        AacSpill.Writer w = s.openWriter();
        w.write(new byte[]{1, 2, 3}, 3, 0L, 0);
        w.finish();
        byte[] img = Files.readAllBytes(s.file().toPath());
        Files.write(s.file().toPath(), Arrays.copyOf(img, img.length - 3)); // cut the trailer
        try { drain(s.openReader()); fail(); } catch (IOException expected) { }
        s.release();
        assertFalse(s.file().exists());
    }

    @Test
    public void readerConstructorFailureClosesTheStream() throws Exception {
        final boolean[] closed = {false};
        InputStream bad = new ByteArrayInputStream(new byte[]{1, 2, 3}) {
            @Override public void close() throws IOException { closed[0] = true; super.close(); }
        };
        try { new AacSpill.Reader(bad); fail(); } catch (IOException expected) { }
        assertTrue("a failed constructor must not leak its stream", closed[0]);
    }

    @Test
    public void sweepDeletesOldInactiveOnly() throws Exception {
        long now = System.currentTimeMillis();
        long old = now - 2 * AacSpill.STALE_AFTER_MS;
        File deadOld = new File(dir, AacSpill.PREFIX + "dead.bin");
        File activeOld = new File(dir, AacSpill.PREFIX + "active.bin");
        File youngDead = new File(dir, AacSpill.PREFIX + "young.bin");
        File foreign = new File(dir, "notes.txt");
        for (File f : new File[]{deadOld, activeOld, youngDead, foreign}) assertTrue(f.createNewFile());
        deadOld.setLastModified(old);
        activeOld.setLastModified(old);
        foreign.setLastModified(old);
        youngDead.setLastModified(now - 1000);
        Set<File> active = new HashSet<>();
        active.add(activeOld);

        int n = AacSpill.sweepStale(dir, active, now, AacSpill.STALE_AFTER_MS);

        assertEquals(1, n);
        assertFalse("old orphan removed", deadOld.exists());
        assertTrue("registered file kept even when old", activeOld.exists());
        assertTrue("young file kept", youngDead.exists());
        assertTrue("foreign file kept", foreign.exists());
    }

    @Test
    public void sweepUsesLiveRegistryAndMissingDirIsHarmless() throws Exception {
        AacSpill s = AacSpill.create(dir);
        s.file().setLastModified(System.currentTimeMillis() - 3 * AacSpill.STALE_AFTER_MS);
        assertEquals(0, AacSpill.sweepStale(dir)); // live run: registered, so untouched
        assertTrue(s.file().exists());
        s.release();
        assertEquals(0, AacSpill.sweepStale(new File(dir, "nope")));
    }

    @Test
    public void createFailsLoudWhenDirCannotBeMade() throws Exception {
        File blocker = new File(dir, "afile");
        assertTrue(blocker.createNewFile());
        try { AacSpill.create(new File(blocker, "sub")); fail(); } catch (IOException expected) { }
    }

    @Test
    public void readerHoldsOnePacketNotTheWholeStream() throws Exception {
        // 30000 packets (~ a long recording): the reader must stream, never buffer the list
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        AacSpill.Writer w = new AacSpill.Writer(bos);
        byte[] d = new byte[64];
        for (int i = 0; i < 30000; i++) w.write(d, d.length, 23L * i, 0);
        w.finish();
        AacSpill.Reader r = reader(bos.toByteArray());
        int n = 0;
        PostProcessor.AudioPacket previous = null;
        while (r.peek() != null) {
            if (previous != null) assertTrue(previous != r.peek());
            previous = r.peek();
            n++;
            r.advance();
        }
        assertEquals(30000, n);
    }
}
