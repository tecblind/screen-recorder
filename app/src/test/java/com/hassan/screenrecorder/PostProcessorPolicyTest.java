package com.hassan.screenrecorder;

import static org.junit.Assert.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Random;
import org.junit.Test;

/** Tail policy, format validation and plane pack/unpack (bulk and per-pixel paths). */
public class PostProcessorPolicyTest {

    @Test public void tailAccountedWithinCodecToleranceOnly() {
        assertTrue(PostProcessor.tailAccounted(10_000_000, 10_000_000));
        assertTrue(PostProcessor.tailAccounted(10_100_000, 10_000_000));
        assertFalse(PostProcessor.tailAccounted(10_100_001, 10_000_000));
        // sample-like: video to 19.21s, audio only 12.7s -> refuse the cut
        assertFalse(PostProcessor.tailAccounted(19_210_422, 12_700_000));
        assertTrue(PostProcessor.tailAccounted(5_000_000, 9_000_000)); // audio longer is fine
    }

    @Test public void audioFormatMustBeMono44100() {
        assertTrue(PostProcessor.supportedAudioFormat(1, 44100));
        assertFalse(PostProcessor.supportedAudioFormat(2, 44100));
        assertFalse(PostProcessor.supportedAudioFormat(1, 48000));
    }

    @Test public void yuvShapeRejectsOddEmptyAndNon3Plane() throws Exception {
        PostProcessor.checkYuvShape(720, 1280, 3);
        for (int[] bad : new int[][]{{721, 1280, 3}, {720, 1281, 3}, {0, 10, 3}, {720, 1280, 2}}) {
            try { PostProcessor.checkYuvShape(bad[0], bad[1], bad[2]); fail(); }
            catch (IOException expected) { }
        }
    }

    private void roundTrip(int stride, int pix) throws Exception {
        int rows = 6, rowLen = 8;
        int size = (rows - 1) * stride + (rowLen - 1) * pix + 1;
        byte[] raw = new byte[size];
        new Random(3).nextBytes(raw);
        byte[] packed = new byte[rows * rowLen];
        PostProcessor.packPlane(ByteBuffer.wrap(raw), rows, rowLen, stride, pix, packed, 0);
        for (int r = 0; r < rows; r++)
            for (int c = 0; c < rowLen; c++)
                assertEquals(raw[r * stride + c * pix], packed[r * rowLen + c]);
        byte[] back = new byte[size];
        PostProcessor.unpackPlane(packed, 0, ByteBuffer.wrap(back), rows, rowLen, stride, pix);
        for (int r = 0; r < rows; r++)
            for (int c = 0; c < rowLen; c++)
                assertEquals(raw[r * stride + c * pix], back[r * stride + c * pix]);
    }

    @Test public void bulkPathPaddedStride() throws Exception { roundTrip(16, 1); }
    @Test public void perPixelPathInterleaved() throws Exception { roundTrip(16, 2); }

    @Test public void shortBufferIsRejectedNotCorrupted() {
        try {
            PostProcessor.packPlane(ByteBuffer.wrap(new byte[10]), 6, 8, 16, 1, new byte[48], 0);
            fail();
        } catch (IOException expected) { }
    }

    @Test public void frameBoundsAcceptFullImageOnly() throws Exception {
        PostProcessor.checkFrameBounds(720, 1280, 0, 0, 720, 1280, 720, 1280);
        int[][] bad = {{720,1280,0,0,720,1272},{720,1280,8,0,720,1280},{720,1280,0,0,712,1280},
                {704,1280,0,0,704,1280}};
        for (int[] b : bad) {
            try { PostProcessor.checkFrameBounds(b[0], b[1], b[2], b[3], b[4], b[5], 720, 1280); fail(); }
            catch (IOException expected) { }
        }
    }

    @Test public void frameLengthMustMatchDimensions() throws Exception {
        PostProcessor.checkFrameLength(720 * 1280 * 3 / 2, 720, 1280);
        try { PostProcessor.checkFrameLength(720 * 1280, 720, 1280); fail(); }
        catch (IOException expected) { }
        try { PostProcessor.checkFrameLength(704 * 1280 * 3 / 2, 720, 1280); fail(); }
        catch (IOException expected) { }
    }
}
