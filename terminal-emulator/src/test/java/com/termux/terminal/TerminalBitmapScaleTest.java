package com.termux.terminal;


import com.termux.terminal.graphics.TerminalBitmap;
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

    public void testConstrainedSizeIsCellAlignedAndFitsScreen() {
        int[] small = TerminalBitmap.computeConstrainedBitmapSize(100, 100, 11, 26, 10);
        assertEquals(110, small[0]);
        assertEquals(104, small[1]);

        int[] wide = TerminalBitmap.computeConstrainedBitmapSize(1000, 500, 11, 20, 10);
        assertEquals(110, wide[0]);
        assertEquals(60, wide[1]);
        assertEquals(0, wide[0] % 11);
        assertEquals(0, wide[1] % 20);
    }

    public void testConstrainedSizeRejectsInvalidDimensions() {
        assertNull(TerminalBitmap.computeConstrainedBitmapSize(0, 100, 11, 20, 10));
        assertNull(TerminalBitmap.computeConstrainedBitmapSize(100, 100, 0, 20, 10));
        assertNull(TerminalBitmap.computeConstrainedBitmapSize(100, 100, 11, 20, 0));
    }

}