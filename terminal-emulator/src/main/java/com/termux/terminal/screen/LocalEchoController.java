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
import com.termux.terminal.unicode.WcWidth;
/** Extracted terminal feature: screen.local-echo. */
public final class LocalEchoController {

    static final String LOG_TAG = "TerminalLocalEcho";
    static final String CAP_TAG = "screen.local-echo";
    private final TerminalEmulator host;

    public LocalEchoController(TerminalEmulator host) { this.host = host; }


    public void emitCodePoint(int codePoint) {
        host.mLastEmittedCodePoint = codePoint;
        if (host.mUseLineDrawingUsesG0 ? host.mUseLineDrawingG0 : host.mUseLineDrawingG1) {
            // http://www.vt100.net/docs/vt102-ug/table5-15.html.
            switch (codePoint) {
                case '_':
                    codePoint = ' '; // Blank.
                    break;
                case '`':
                    codePoint = '◆'; // Diamond.
                    break;
                case '0':
                    codePoint = '█'; // Solid block;
                    break;
                case 'a':
                    codePoint = '▒'; // Checker board.
                    break;
                case 'b':
                    codePoint = '␉'; // Horizontal tab.
                    break;
                case 'c':
                    codePoint = '␌'; // Form feed.
                    break;
                case 'd':
                    codePoint = '\r'; // Carriage return.
                    break;
                case 'e':
                    codePoint = '␊'; // Linefeed.
                    break;
                case 'f':
                    codePoint = '°'; // Degree.
                    break;
                case 'g':
                    codePoint = '±'; // Plus-minus.
                    break;
                case 'h':
                    codePoint = '\n'; // Newline.
                    break;
                case 'i':
                    codePoint = '␋'; // Vertical tab.
                    break;
                case 'j':
                    codePoint = '┘'; // Lower right corner.
                    break;
                case 'k':
                    codePoint = '┐'; // Upper right corner.
                    break;
                case 'l':
                    codePoint = '┌'; // Upper left corner.
                    break;
                case 'm':
                    codePoint = '└'; // Left left corner.
                    break;
                case 'n':
                    codePoint = '┼'; // Crossing lines.
                    break;
                case 'o':
                    codePoint = '⎺'; // Horizontal line - scan 1.
                    break;
                case 'p':
                    codePoint = '⎻'; // Horizontal line - scan 3.
                    break;
                case 'q':
                    codePoint = '─'; // Horizontal line - scan 5.
                    break;
                case 'r':
                    codePoint = '⎼'; // Horizontal line - scan 7.
                    break;
                case 's':
                    codePoint = '⎽'; // Horizontal line - scan 9.
                    break;
                case 't':
                    codePoint = '├'; // T facing rightwards.
                    break;
                case 'u':
                    codePoint = '┤'; // T facing leftwards.
                    break;
                case 'v':
                    codePoint = '┴'; // T facing upwards.
                    break;
                case 'w':
                    codePoint = '┬'; // T facing downwards.
                    break;
                case 'x':
                    codePoint = '│'; // Vertical line.
                    break;
                case 'y':
                    codePoint = '≤'; // Less than or equal to.
                    break;
                case 'z':
                    codePoint = '≥'; // Greater than or equal to.
                    break;
                case '{':
                    codePoint = 'π'; // Pi.
                    break;
                case '|':
                    codePoint = '≠'; // Not equal to.
                    break;
                case '}':
                    codePoint = '£'; // UK pound.
                    break;
                case '~':
                    codePoint = '·'; // Centered dot.
                    break;
            }
        }

        host.writeCodePointToScreen(codePoint);
    }

    public void appendLocalEcho(String text) {
        if (text == null || text.isEmpty()) return;
        boolean lastWasCarriageReturn = false;
        for (int i = 0; i < text.length(); ) {
            final char first = text.charAt(i);
            final int codePoint;
            if (Character.isHighSurrogate(first) && i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1))) {
                codePoint = Character.toCodePoint(first, text.charAt(i + 1));
                i += 2;
            } else if (Character.isSurrogate(first)) {
                codePoint = TerminalEmulator.UNICODE_REPLACEMENT_CHAR;
                i++;
            } else {
                codePoint = first;
                i++;
            }
            if (codePoint == '\r') {
                host.carriageReturn();
                host.doLinefeed();
                lastWasCarriageReturn = true;
                continue;
            }
            if (codePoint == '\n') {
                // A CRLF pair is echoed as one line break, the CR already moved to the next line.
                if (!lastWasCarriageReturn) {
                    host.carriageReturn();
                    host.doLinefeed();
                }
                lastWasCarriageReturn = false;
                continue;
            }
            lastWasCarriageReturn = false;
            switch (codePoint) {
                case '\t':
                    host.tabToNextStop();
                    break;
                case 8:
                case 127:
                    host.eraseLastLocalEchoCharacter();
                    break;
                default:
                    if (codePoint >= 0x20 && (codePoint < 0x7F || codePoint > 0x9F)) host.writeCodePointToScreen(codePoint);
                    break;
            }
        }
    }

    public boolean wideDisplayCharacterStartingAt(int row, int column) {
        TerminalRow line = host.mScreen.allocateFullLineIfNecessary(host.mScreen.externalToInternalRow(row));
        return column >= 0 && line.wideDisplayCharacterStartingAt(column);
    }

    public void eraseLastLocalEchoCharacter() {
        final int column;
        if (host.mAboutToAutoWrap) {
            column = host.mCursorCol;
            if (column > host.mLeftMargin && host.wideDisplayCharacterStartingAt(host.mCursorRow, column - 1)) {
                // The last written wide character ends in the last column, so its cell starts one column left.
                host.mScreen.setChar(column - 1, host.mCursorRow, ' ', host.getStyle());
                host.setCursorCol(column - 1);
                return;
            }
        } else {
            if (host.mCursorCol <= host.mLeftMargin) return;
            column = host.mCursorCol - 1;
            if (column > host.mLeftMargin && host.wideDisplayCharacterStartingAt(host.mCursorRow, column - 1)) {
                host.mScreen.setChar(column - 1, host.mCursorRow, ' ', host.getStyle());
                host.setCursorCol(column - 1);
                return;
            }
        }
        host.mScreen.setChar(column, host.mCursorRow, ' ', host.getStyle());
        host.setCursorCol(column);
    }

    public void writeCodePointToScreen(int codePoint) {
        final boolean autoWrap = host.isDecsetInternalBitSet(TerminalEmulator.DECSET_BIT_AUTOWRAP);
        // The cell that a combining character or a character of an emoji sequence belongs to.
        final int cellColumn = host.mCursorCol - (host.mAboutToAutoWrap ? 0 : 1);
        // The row has the state of the mode that it was written with.
        final boolean graphemeClusters = host.mScreen.rowGraphemeClusters(host.mCursorRow);
        final int ownDisplayWidth = WcWidth.width(codePoint, graphemeClusters);
        final boolean joinsCell = graphemeClusters && ownDisplayWidth > 0 && cellColumn >= 0 && WcWidth.mayJoinCell(codePoint)
            && host.mScreen.cellJoins(cellColumn, host.mCursorRow, codePoint);
        final int displayWidth = joinsCell ? 0 : ownDisplayWidth;
        final boolean cursorInLastColumn = host.mCursorCol == host.mRightMargin - 1;

        if (autoWrap) {
            if (cursorInLastColumn && ((host.mAboutToAutoWrap && displayWidth == 1) || displayWidth == 2)) {
                host.mScreen.setLineWrap(host.mCursorRow);
                host.mCursorCol = host.mLeftMargin;
                if (host.mCursorRow + 1 < host.mBottomMargin) {
                    host.mCursorRow++;
                } else {
                    host.scrollDownOneLine();
                }
            }
        } else if (cursorInLastColumn && displayWidth == 2) {
            // The behaviour when a wide character is output with cursor in the last column when
            // autowrap is disabled is not obvious - it's ignored here.
            return;
        }

        if (host.mInsertMode && displayWidth > 0) {
            // Move character to right one space.
            int destCol = host.mCursorCol + displayWidth;
            if (destCol < host.mRightMargin)
                host.mScreen.blockCopy(host.mCursorCol, host.mCursorRow, host.mRightMargin - destCol, 1, destCol, host.mCursorRow);
        }

        int offsetDueToCombiningChar = ((displayWidth <= 0 && host.mCursorCol > 0 && !host.mAboutToAutoWrap) ? 1 : 0);
        int column = host.mCursorCol - offsetDueToCombiningChar;

        // Fix TerminalRow.setChar() ArrayIndexOutOfBoundsException index=-1 exception reported
        // The offsetDueToCombiningChar would never be 1 if host.mCursorCol was 0 to get column/index=-1,
        // so was host.mCursorCol changed after the offsetDueToCombiningChar conditional by another thread?
        // TODO: Check if there are thread synchronization issues with host.mCursorCol and host.mCursorRow, possibly causing others bugs too.
        if (column < 0) column = 0;

        // A character that joins the cell before it can make that cell wider: U+FE0F widens a narrow emoji and a base
        // after a prepended character takes its own width. The cursor has to follow the cell.
        int widerBy = 0;
        if (displayWidth <= 0) {
            final int cellWidthBefore = host.mScreen.cellWidth(column, host.mCursorRow);
            final int cellWidthAfter = host.mScreen.cellWidthWith(column, host.mCursorRow, codePoint);
            widerBy = cellWidthAfter - cellWidthBefore;
            // Without a column left of the right margin the cell cannot grow.
            if (widerBy > 0 && column + cellWidthBefore + widerBy > host.mRightMargin) return;
        }

        if (host.mInsertMode && widerBy > 0) {
            // Move the characters right of the cell one more column to the right.
            final int cellEnd = column + host.mScreen.cellWidth(column, host.mCursorRow);
            if (cellEnd + widerBy < host.mRightMargin)
                host.mScreen.blockCopy(cellEnd, host.mCursorRow, host.mRightMargin - cellEnd - widerBy, 1, cellEnd + widerBy, host.mCursorRow);
        }

        if (joinsCell) host.mScreen.appendToCell(column, host.mCursorRow, codePoint, host.getStyle(), host.currentUnderlineColor());
        else host.mScreen.setChar(column, host.mCursorRow, codePoint, host.getStyle(), host.currentUnderlineColor());

        if (widerBy < 0) {
            // The cell got narrower. After a wide cell at the right margin the cursor already is in the last column.
            if (host.mAboutToAutoWrap) host.mAboutToAutoWrap = false;
            else host.mCursorCol += widerBy;
            return;
        }

        final int advance = displayWidth > 0 ? displayWidth : widerBy;
        if (autoWrap && advance > 0)
            host.mAboutToAutoWrap = (host.mCursorCol == host.mRightMargin - advance);

        host.mCursorCol = Math.min(host.mCursorCol + advance, host.mRightMargin - 1);
    }

}