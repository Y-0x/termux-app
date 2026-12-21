package com.termux.terminal;

public class TerminalSixelTest extends TerminalTestCase {

    public void testPercentToByteRoundsAndClamps() {
        assertEquals(0, TerminalSixel.percentToByte(-5));
        assertEquals(0, TerminalSixel.percentToByte(0));
        assertEquals(128, TerminalSixel.percentToByte(50));
        assertEquals(255, TerminalSixel.percentToByte(100));
        assertEquals(255, TerminalSixel.percentToByte(150));
    }

}
