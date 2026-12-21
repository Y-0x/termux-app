package com.termux.terminal;

import junit.framework.TestCase;

/** Tests that the render snapshot is independent of the live emulator after it is taken. */
public class TerminalRenderSnapshotTest extends TestCase {

    private TerminalEmulator mTerminal;

    private void withTerminal(int columns, int rows) {
        TerminalTestCase.MockTerminalOutput output = new TerminalTestCase.MockTerminalOutput();
        mTerminal = new TerminalEmulator(output, columns, rows, 13, 15, rows * 2, null);
    }

    private void enter(String text) {
        byte[] bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        mTerminal.append(bytes, bytes.length);
    }

    public void testSnapshotIsIndependentOfLaterOutput() {
        withTerminal(5, 3);
        enter("abcde12345");
        int oldCursorCol = mTerminal.getCursorCol();
        int oldCursorRow = mTerminal.getCursorRow();
        TerminalRenderSnapshot snapshot = mTerminal.createRenderSnapshot(0);
        assertNotNull(snapshot);

        enter("\r\nZZZZZ");
        assertEquals("abcde", snapshot.screen.getSelectedText(0, 0, 4, 0));
        assertEquals("12345", snapshot.screen.getSelectedText(0, 1, 4, 1));
        assertEquals("", snapshot.screen.getSelectedText(0, 2, 4, 2));
        assertEquals("abcde12345\nZZZZZ", mTerminal.getScreen().getSelectedText(0, 0, 4, 2));
        assertEquals(oldCursorCol, snapshot.cursorCol);
        assertEquals(oldCursorRow, snapshot.cursorRow);
    }

    public void testSnapshotKeepsStylesAndPalette() {
        withTerminal(4, 2);
        enter("\033[1;31mAB\033[0mCD");
        TerminalRenderSnapshot snapshot = mTerminal.createRenderSnapshot(0);
        assertNotNull(snapshot);

        enter("\033[0m");
        enter("\033[?25l");
        enter("\033[0m\r\n");
        // Styles and palette in the snapshot must not change when the live emulator does.
        TerminalRow snapRow = snapshot.screen.allocateFullLineIfNecessary(snapshot.screen.externalToInternalRow(0));
        assertNotSame(TextStyle.NORMAL, snapRow.getStyle(0));
        int oldForeground = snapshot.palette[TextStyle.COLOR_INDEX_FOREGROUND];
        enter("\033]10;#123456\007");
        assertEquals(oldForeground, snapshot.palette[TextStyle.COLOR_INDEX_FOREGROUND]);
    }

    public void testSnapshotWithScrolledTopRow() {
        withTerminal(5, 2);
        enter("one\r\ntwo\r\nthree\r\nfour\r\nfive\r\nsix");
        TerminalEmulator emulator = mTerminal;
        // topRow of -1 shows the row before the current screen top.
        TerminalRenderSnapshot snapshot = emulator.createRenderSnapshot(-1);
        assertNotNull(snapshot);
        // External coordinate -1 must map to the row above the screen in the snapshot as well.
        assertTrue(snapshot.screen.getSelectedText(0, -1, 4, -1).startsWith("four"));
        assertEquals("five", snapshot.screen.getSelectedText(0, 0, 4, 0));
    }

    public void testSnapshotWithTopRowPastClearedTranscript() {
        withTerminal(5, 2);
        enter("one\r\ntwo\r\nthree\r\nfour\r\nfive\r\nsix");
        TerminalRenderSnapshot snapshot = mTerminal.createRenderSnapshot(-100);
        assertNotNull(snapshot);
        int internalRow = snapshot.screen.externalToInternalRow(-100);
        assertTrue(internalRow >= 0);
        TerminalRow row = snapshot.screen.allocateFullLineIfNecessary(internalRow);
        assertNotNull(row);
        assertEquals(' ', row.mText[0]);
        assertFalse(snapshot.screen.getLineWrap(-100));
    }
}
