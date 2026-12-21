package com.termux.terminal;

/** Immutable state needed by the view to draw one frame while the terminal parser runs on its own thread. */
public final class TerminalRenderSnapshot {

    public final int rows;
    public final int columns;
    public final int cursorCol;
    public final int cursorRow;
    public final int cursorStyle;
    public final boolean reverseVideo;
    public final boolean cursorVisible;
    public final boolean alternateBuffer;
    public final int[] palette;
    public final TerminalBuffer screen;

    TerminalRenderSnapshot(int rows, int columns, int cursorCol, int cursorRow, int cursorStyle,
                           boolean reverseVideo, boolean cursorVisible, boolean alternateBuffer,
                           int[] palette, TerminalBuffer screen) {
        this.rows = rows;
        this.columns = columns;
        this.cursorCol = cursorCol;
        this.cursorRow = cursorRow;
        this.cursorStyle = cursorStyle;
        this.reverseVideo = reverseVideo;
        this.cursorVisible = cursorVisible;
        this.alternateBuffer = alternateBuffer;
        this.palette = palette;
        this.screen = screen;
    }
}
