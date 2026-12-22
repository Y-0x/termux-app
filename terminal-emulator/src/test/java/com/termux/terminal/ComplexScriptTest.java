package com.termux.terminal;

public class ComplexScriptTest extends TerminalTestCase {

    public void testComplexScriptClustersUseTwoCellsWithGraphemeClustering() {
        withTerminalSized(24, 3);
        enterString("\033[?2027h");

        enterString("\u0915\u093E"); // Devanagari KA + vowel sign AA, one 2-column cluster.
        assertCursorAt(0, 2);
        enterString("\u0915\u094D\u0915\u093F"); // Devanagari conjunct + vowel sign I, one 2-column cluster.
        assertCursorAt(0, 4);
        enterString("\uA98F\uA9C0\uA98F"); // Javanese base + pangkon + consonant, one 2-column cluster.
        assertCursorAt(0, 6);
        enterString("\u0995\u09CD\u09A4\u09BF"); // Bengali conjunct + vowel sign I.
        assertCursorAt(0, 8);
        enterString("\u0E01\u0E48\u0E33"); // Thai base + tone mark + SARA AM.
        assertCursorAt(0, 10);
        assertLineStartsWith(0,
            0x0915, 0x093E,
            0x0915, 0x094D, 0x0915, 0x093F,
            0xA98F, 0xA9C0, 0xA98F,
            0x0995, 0x09CD, 0x09A4, 0x09BF,
            0x0E01, 0x0E48, 0x0E33);
    }

    public void testComplexScriptsKeepCodePointWidthsWithoutGraphemeClustering() {
        withTerminalSized(24, 3);
        enterString("\033[?2027l");

        enterString("\u0915\u093E"); // 1 + 1.
        assertCursorAt(0, 2);
        enterString("\u0915\u094D\u0915\u093F"); // 1 + 0 + 1 + 1.
        assertCursorAt(0, 5);
        enterString("\uA98F\uA9C0"); // 1 + 0 after the grapheme link fix.
        assertCursorAt(0, 6);
    }

    public void testGraphemeClusteringIsOnByDefault() {
        withTerminalSized(24, 3);

        enterString("\u0915\u094D\u0915\u093F"); // Devanagari conjunct + vowel sign I, without DECSET 2027.
        assertCursorAt(0, 2);
        enterString("\u0D7B\u0D4D\u0D31\u0D46"); // Malayalam chillu + virama + consonant + vowel sign.
        assertCursorAt(0, 4);
        enterString("\u1A20\u1A6E\u1A60\u1A2F\u1A68"); // Khün conjunct after a spacing mark.
        assertCursorAt(0, 6);
    }

    public void testSpacingMarkInLastColumnDoesNotGrowPastMargin() {
        withTerminalSized(3, 2);
        enterString("\033[?2027h");
        enterString("ab\u0915\u093E"); // Cluster starts in last column, where it cannot grow to width 2.
        assertCursorAt(0, 2);
    }

}
