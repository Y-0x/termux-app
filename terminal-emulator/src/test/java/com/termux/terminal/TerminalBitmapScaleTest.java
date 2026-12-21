package com.termux.terminal;

public class TerminalBitmapScaleTest extends TerminalTestCase {

    public void testInSampleSizeKeepsOversamplingForQuality() {
        // 4000x3000 -> 220x165: the old code picked 16 and point-sampled to 250x188.
        int sample = TerminalBitmap.calculateInSampleSize(4000, 3000, 220, 165);
        assertEquals(8, sample);
        assertTrue(4000 / sample >= 2 * 220);
        assertTrue(3000 / sample >= 2 * 165);
    }

    public void testInSampleSizeDoesNotDownsampleSmallImages() {
        assertEquals(1, TerminalBitmap.calculateInSampleSize(400, 300, 400, 300));
        assertEquals(1, TerminalBitmap.calculateInSampleSize(400, 300, 300, 225));
    }

    public void testInSampleSizeLimitsDecodedMemory() {
        int sample = TerminalBitmap.calculateInSampleSize(20000, 15000, 100, 100);
        assertTrue(sample > 1);
        long bytes = (long) (20000 / sample) * (15000 / sample) * 4;
        assertTrue(bytes <= TerminalBitmap.MAX_BITMAP_SIZE);
    }

}
