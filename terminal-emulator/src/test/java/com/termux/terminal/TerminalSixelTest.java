package com.termux.terminal;

import com.termux.terminal.graphics.TerminalBitmap;
import com.termux.terminal.graphics.TerminalSixel;

public class TerminalSixelTest extends TerminalTestCase {

    public void testPercentToByteRoundsAndClamps() {
        assertEquals(0, TerminalSixel.percentToByte(-5));
        assertEquals(0, TerminalSixel.percentToByte(0));
        assertEquals(128, TerminalSixel.percentToByte(50));
        assertEquals(255, TerminalSixel.percentToByte(100));
        assertEquals(255, TerminalSixel.percentToByte(150));
    }

    public void testHlsHueOriginUsesDecBlueAtZero() {
        assertEquals(0xff0000ff, TerminalSixel.hlsToRgb(0, 50, 100));
        assertEquals(0xffff0000, TerminalSixel.hlsToRgb(120, 50, 100));
        assertEquals(0xff00ff00, TerminalSixel.hlsToRgb(240, 50, 100));
        assertEquals(0xffffffff, TerminalSixel.hlsToRgb(0, 100, 0));
        assertEquals(0xff000000, TerminalSixel.hlsToRgb(0, 0, 0));
    }

    public void testSixelBackgroundSelect() {
        assertFalse(TerminalEmulator.isSixelBackgroundTransparent(-1));
        assertTrue(TerminalEmulator.isSixelBackgroundTransparent(1));
        assertFalse(TerminalEmulator.isSixelBackgroundTransparent(0));
        assertFalse(TerminalEmulator.isSixelBackgroundTransparent(2));
    }

    public void testRasterAttributesSetImageSize() {
        TerminalSixel sixel = TerminalSixel.build(null, 100, 100, true);
        assertNotNull(sixel);
        assertTrue(sixel.resize(20, 12));
        assertEquals(20, sixel.getWidth());
        assertEquals(12, sixel.getHeight());
    }

    public void testRepeatLimit() {
        TerminalSixel sixel = TerminalSixel.build(null, 100, 100, true);
        assertNotNull(sixel);
        assertFalse(sixel.readData('~', 8193));
        assertTrue(sixel.readData('~', 0));
    }

    public void testBitmapSizeLimitIsEnforcedBeforeAllocation() {
        assertNull(TerminalSixel.build(null, 100000, 100000, true));
        TerminalSixel sixel = TerminalSixel.build(null, 100, 100, true);
        assertNotNull(sixel);
        assertFalse(sixel.resize(100000, 100000));
    }

    public void testGrowthFallsBackToRequiredSizeWhenGeometricSizeExceedsLimit() {
        int maxPixels = TerminalBitmap.MAX_BITMAP_SIZE / 4;
        int side = (int) Math.sqrt(maxPixels);
        int width = (int) (side * 0.72);
        int height = width;
        TerminalSixel sixel = TerminalSixel.build(null, 100, 100, true);
        assertNotNull(sixel);
        assertTrue(sixel.resize(width, height));
        assertTrue(sixel.resize(width + 1, height));
        assertTrue(sixel.getWidth() >= width + 1);
    }

    public void testEmptySixelHasNoBitmap() {
        TerminalSixel sixel = TerminalSixel.build(null, 100, 100, true);
        assertNotNull(sixel);
        assertNull(sixel.getBitmap());
    }
}
