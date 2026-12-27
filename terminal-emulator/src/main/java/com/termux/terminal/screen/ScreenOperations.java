package com.termux.terminal.screen;

import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Objects;
import java.util.Stack;

import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TerminalRow;
import com.termux.terminal.TextStyle;
/** Extracted terminal feature: screen. */
public final class ScreenOperations {

    static final String LOG_TAG = "TerminalScreen";
    static final String CAP_TAG = "screen";
    private final TerminalEmulator host;

    public ScreenOperations(TerminalEmulator host) { this.host = host; }


    public int getTerminalTranscriptRows(Integer transcriptRows) {
        if (transcriptRows == null || transcriptRows < TerminalEmulator.TERMINAL_TRANSCRIPT_ROWS_MIN || transcriptRows > TerminalEmulator.TERMINAL_TRANSCRIPT_ROWS_MAX)
            return TerminalEmulator.DEFAULT_TERMINAL_TRANSCRIPT_ROWS;
        else
            return transcriptRows;
    }

    public void resizeTo(int columns, int rows) {
        if (host.mRows == rows && host.mColumns == columns) {
            return;
        } else if (columns < 2 || rows < 2) {
            throw new IllegalArgumentException("rows=" + rows + ", columns=" + columns);
        }

        if (host.mRows != rows) {
            host.mRows = rows;
            host.mTopMargin = 0;
            host.mBottomMargin = host.mRows;
        }
        if (host.mColumns != columns) {
            int oldColumns = host.mColumns;
            host.mColumns = columns;
            boolean[] oldTabStop = host.mTabStop;
            host.mTabStop = new boolean[host.mColumns];
            host.setDefaultTabStops();
            int toTransfer = Math.min(oldColumns, columns);
            System.arraycopy(oldTabStop, 0, host.mTabStop, 0, toTransfer);
            host.mLeftMargin = 0;
            host.mRightMargin = host.mColumns;
        }

        host.resizeScreen();
    }

    public void resizeScreen() {
        final int[] cursor = {host.mCursorCol, host.mCursorRow};
        int newTotalRows = (host.mScreen == host.mAltBuffer) ? host.mRows : host.mMainBuffer.mTotalRows;
        host.mScreen.resize(host.mColumns, host.mRows, newTotalRows, cursor, host.getStyle(), host.isAlternateBufferActive());
        host.mCursorCol = cursor[0];
        host.mCursorRow = cursor[1];
    }

    public void setDefaultTabStops() {
        for (int i = 0; i < host.mColumns; i++)
            host.mTabStop[i] = (i & 7) == 0 && i != 0;
    }

    public int nextTabStop(int numTabs) {
        for (int i = host.mCursorCol + 1; i < host.mColumns; i++)
            if (host.mTabStop[i] && --numTabs == 0) return Math.min(i, host.mRightMargin - 1);
        return host.mRightMargin - 1;
    }

    public void doLinefeed() {
        boolean belowScrollingRegion = host.mCursorRow >= host.mBottomMargin;
        int newCursorRow = host.mCursorRow + 1;
        if (belowScrollingRegion) {
            // Move down (but not scroll) as long as we are above the last row.
            if (host.mCursorRow != host.mRows - 1) {
                host.setCursorRow(newCursorRow);
            }
        } else {
            if (newCursorRow == host.mBottomMargin) {
                host.scrollDownOneLine();
                newCursorRow = host.mBottomMargin - 1;
            }
            host.setCursorRow(newCursorRow);
        }
    }

    public void blockClear(int sx, int sy, int w) {
        host.blockClear(sx, sy, w, 1);
    }

    public boolean isCellProtectedFromErase(int row, int col, boolean selectiveErase) {
        if (host.mProtectedMode == TerminalEmulator.PROTECTED_MODE_OFF) return false;
        if (!selectiveErase && host.mProtectedMode != TerminalEmulator.PROTECTED_MODE_ISO) return false;
        return (TextStyle.decodeEffect(host.mScreen.getStyleAt(row, col)) & TextStyle.CHARACTER_ATTRIBUTE_PROTECTED) != 0;
    }

    public void eraseBlock(int sx, int sy, int w, int h) {
        if (host.mProtectedMode != TerminalEmulator.PROTECTED_MODE_ISO) {
            host.blockClear(sx, sy, w, h);
            return;
        }
        long style = host.getStyle();
        for (int row = sy; row < sy + h; row++) {
            for (int col = sx; col < sx + w; col++) {
                if (!host.isCellProtectedFromErase(row, col, false)) host.mScreen.setChar(col, row, ' ', style);
            }
        }
    }

    public void blockClear(int sx, int sy, int w, int h) {
        host.mScreen.blockSet(sx, sy, w, h, ' ', host.getStyle());
    }

    public void setCursorPosition(int x, int y) {
        boolean originMode = host.isDecsetInternalBitSet(TerminalEmulator.DECSET_BIT_ORIGIN_MODE);
        int effectiveTopMargin = originMode ? host.mTopMargin : 0;
        int effectiveBottomMargin = originMode ? host.mBottomMargin : host.mRows;
        int effectiveLeftMargin = originMode ? host.mLeftMargin : 0;
        int effectiveRightMargin = originMode ? host.mRightMargin : host.mColumns;
        int newRow = Math.max(effectiveTopMargin, Math.min(effectiveTopMargin + y, effectiveBottomMargin - 1));
        int newCol = Math.max(effectiveLeftMargin, Math.min(effectiveLeftMargin + x, effectiveRightMargin - 1));
        host.setCursorRowCol(newRow, newCol);
    }

    public void scrollDownOneLine() {
        host.mScrollCounter++;
        long currentStyle = host.getStyle();
        if (host.mLeftMargin != 0 || host.mRightMargin != host.mColumns) {
            // Horizontal margin: Do not put anything into scroll history, just non-margin part of screen up.
            host.mScreen.blockCopy(host.mLeftMargin, host.mTopMargin + 1, host.mRightMargin - host.mLeftMargin, host.mBottomMargin - host.mTopMargin - 1, host.mLeftMargin, host.mTopMargin);
            // .. and blank bottom row between margins:
            host.mScreen.blockSet(host.mLeftMargin, host.mBottomMargin - 1, host.mRightMargin - host.mLeftMargin, 1, ' ', currentStyle);
        } else {
            host.mScreen.scrollDownOneLine(host.mTopMargin, host.mBottomMargin, currentStyle);
        }
    }

    public void backspace() {
        if (host.isDecsetInternalBitSet(TerminalEmulator.DECSET_BIT_REVERSE_WRAP) || host.isDecsetInternalBitSet(TerminalEmulator.DECSET_BIT_REVERSE_WRAP_EXTENDED)) {
            host.cursorBack(1);
            return;
        }
        if (host.mCursorCol == host.mLeftMargin) {
            int previousRow = host.mCursorRow - 1;
            if (previousRow >= 0 && host.mScreen.getLineWrap(previousRow)) {
                host.mScreen.clearLineWrap(previousRow);
                host.setCursorRowCol(previousRow, host.mRightMargin - 1);
                return;
            }
        }
        if (host.mCursorCol > 0) host.setCursorCol(host.mCursorCol - 1);
    }

    public void tabToNextStop() {
        boolean moreFix = (host.mRememberedDecModes & TerminalEmulator.rememberedDecModeBit(41)) != 0;
        if (moreFix && host.mAboutToAutoWrap && host.isDecsetInternalBitSet(TerminalEmulator.DECSET_BIT_AUTOWRAP)) {
            host.doLinefeed();
            host.carriageReturn();
            host.mAboutToAutoWrap = false;
        }
        host.mCursorCol = host.nextTabStop(1);
    }

    public void carriageReturn() {
        boolean originMode = host.isDecsetInternalBitSet(TerminalEmulator.DECSET_BIT_ORIGIN_MODE);
        host.setCursorCol(originMode || host.mCursorCol >= host.mLeftMargin ? host.mLeftMargin : 0);
    }

    public int originRowOffset() {
        return host.isDecsetInternalBitSet(TerminalEmulator.DECSET_BIT_ORIGIN_MODE) ? host.mTopMargin : 0;
    }

    public int originColOffset() {
        return host.isDecsetInternalBitSet(TerminalEmulator.DECSET_BIT_ORIGIN_MODE) ? host.mLeftMargin : 0;
    }

    public int sumOfCellsInRect(int top, int left, int bottom, int right) {
        int sum = 0;
        for (int row = top; row < bottom; row++) {
            TerminalRow line = host.mScreen.allocateFullLineIfNecessary(host.mScreen.externalToInternalRow(row));
            for (int col = left; col < right; col++) {
                int start = line.findStartOfColumn(col);
                int end = (col + 1 < host.mColumns) ? line.findStartOfColumn(col + 1) : line.getSpaceUsed();
                for (int i = start; i < end; ) {
                    int codePoint = Character.codePointAt(line.mText, i);
                    sum += codePoint;
                    i += Character.charCount(codePoint);
                }
            }
        }
        return sum;
    }

    public void cursorBack(int n) {
        boolean autoWrap = host.isDecsetInternalBitSet(TerminalEmulator.DECSET_BIT_AUTOWRAP);
        boolean rev = autoWrap && host.isDecsetInternalBitSet(TerminalEmulator.DECSET_BIT_REVERSE_WRAP);
        boolean rev2 = autoWrap && host.isDecsetInternalBitSet(TerminalEmulator.DECSET_BIT_REVERSE_WRAP_EXTENDED);
        int left = host.mLeftMargin;
        int right = host.mRightMargin - 1;
        int top = host.mTopMargin;
        int bottom = host.mBottomMargin - 1;
        int col = host.mCursorCol;
        int row = host.mCursorRow;

        boolean lineChecked = false;
        int count = n;
        if (count > 0) {
            if ((rev || rev2) && host.mAboutToAutoWrap) {
                // The cursor is in the pending wrap position, so the first step only cancels it.
                count--;
            } else {
                col--;
            }
        }

        for (;;) {
            if (col < left) {
                if (rev2) {
                    col = right;
                    if (row == top) row = bottom + 1;
                } else if (!rev) {
                    col = left;
                    break;
                }
                lineChecked = false;
                row--;
            }
            if (!lineChecked) {
                lineChecked = true;
                if (row < 0) {
                    // Nothing above the first row to wrap to.
                    row = 0;
                    col = left;
                    break;
                }
                if (row != host.mCursorRow) {
                    if (!rev2 && !host.mScreen.getLineWrap(row)) {
                        // The reverse wrap failed because the line above was not wrapped.
                        if (row < bottom) row++;
                        col = left;
                        break;
                    }
                    col = right;
                }
            }
            if (--count <= 0) break;
            col--;
        }
        host.setCursorRowCol(row, col);
    }

    public void setCursorRow(int row) {
        host.mCursorRow = row;
        host.mAboutToAutoWrap = false;
    }

    public void setCursorCol(int col) {
        host.mCursorCol = col;
        host.mAboutToAutoWrap = false;
    }

    public void setCursorColRespectingOriginMode(int col) {
        host.setCursorPosition(col, host.mCursorRow);
    }

    public void setCursorRowCol(int row, int col) {
        host.mCursorRow = Math.max(0, Math.min(row, host.mRows - 1));
        host.mCursorCol = Math.max(0, Math.min(col, host.mColumns - 1));
        host.mAboutToAutoWrap = false;
    }

}