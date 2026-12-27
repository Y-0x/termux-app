package com.termux.terminal;


import com.termux.terminal.graphics.TerminalSixel;
public class TerminalSixelTest extends TerminalTestCase {

    public void testPercentToByteRoundsAndClamps() {
        assertEquals(0, TerminalSixel.percentToByte(-5));
        assertEquals(0, TerminalSixel.percentToByte(0));
        assertEquals(128, TerminalSixel.percentToByte(50));
        assertEquals(255, TerminalSixel.percentToByte(100));
        assertEquals(255, TerminalSixel.percentToByte(150));
    }

    public void testHlsToRgbPrimaries() {
        assertEquals(0xffff0000, TerminalSixel.hlsToRgb(0, 50, 100));
        assertEquals(0xff00ff00, TerminalSixel.hlsToRgb(120, 50, 100));
        assertEquals(0xff0000ff, TerminalSixel.hlsToRgb(240, 50, 100));
        assertEquals(0xffffffff, TerminalSixel.hlsToRgb(0, 100, 0));
        assertEquals(0xff000000, TerminalSixel.hlsToRgb(0, 0, 0));
    }

    public void testSixelBackgroundSelect() {
        assertTrue(TerminalEmulator.isSixelBackgroundTransparent(-1));
        assertTrue(TerminalEmulator.isSixelBackgroundTransparent(1));
        assertFalse(TerminalEmulator.isSixelBackgroundTransparent(0));
        assertFalse(TerminalEmulator.isSixelBackgroundTransparent(2));
    }

}