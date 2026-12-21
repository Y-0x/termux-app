package com.termux.view;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/** Tests that long-press selection rows are clamped to the visible terminal screen. */
public class SelectionRowBoundsTest {

    @Test
    public void testRowsPastBottomAreClampedToLastRow() {
        // Regression: long press captured before a resize produced extRow=66 with 59 screen rows.
        assertEquals(58, TerminalView.clampSelectionRow(66, 0, 59, 1941));
    }

    @Test
    public void testVisibleRangeWithScrollOffset() {
        assertEquals(0, TerminalView.clampSelectionRow(10, -4, 5, 10));
        assertEquals(-4, TerminalView.clampSelectionRow(-20, -4, 5, 10));
        assertEquals(-2, TerminalView.clampSelectionRow(-2, -4, 5, 10));
    }

    @Test
    public void testStaleTopRowBelowTranscriptIsClampedToHistoryStart() {
        assertEquals(-10, TerminalView.clampSelectionRow(-5000, -5000, 5, 10));
    }

    @Test
    public void testRowsAboveScreenWithoutHistoryAreClampedToTopRow() {
        assertEquals(0, TerminalView.clampSelectionRow(-1, 0, 5, 0));
        assertEquals(3, TerminalView.clampSelectionRow(3, 0, 5, 0));
    }
}
