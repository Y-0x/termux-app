package com.termux.terminal.control;

import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Objects;
import java.util.Stack;

import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.Logger;
/** Extracted terminal feature: protocol.csi. */
public final class CsiHandler {

    static final String LOG_TAG = "TerminalCsi";
    static final String CAP_TAG = "protocol.csi";
    private final TerminalEmulator host;

    public CsiHandler(TerminalEmulator host) { this.host = host; }


    public void doCsiUnsupportedParameterOrIntermediateByte(int b) {
        if (host.mEscapeState == TerminalEmulator.ESC_CSI_UNSUPPORTED_PARAMETER_BYTE && b >= 0x30 && b <= 0x3F) {
            // Supported `0–9:;>?` or unsupported `<=` parameter byte after an
            // initial unsupported parameter byte in `host.doCsi()`, or a sequential parameter byte.
            host.continueSequence(TerminalEmulator.ESC_CSI_UNSUPPORTED_PARAMETER_BYTE);
        } else if (b >= 0x20 && b <= 0x2F) {
            // Optional intermediate byte `!"#$%&'()*+,-./` after parameter or intermediate byte.
            host.continueSequence(TerminalEmulator.ESC_CSI_UNSUPPORTED_INTERMEDIATE_BYTE);
        } else if (b >= 0x40 && b <= 0x7E) {
            // Final byte `@A–Z[\]^_`a–z{|}~` after parameter or intermediate byte.
            // Calling `host.unknownSequence()` would log an error with only a final byte, so ignore it for now.
            host.finishSequence();
        } else {
            host.unknownSequence(b);
        }
    }

    public void doCsiQuestionMark(int b) {
        switch (b) {
            case 'J': // Selective erase in display (DECSED) - http://www.vt100.net/docs/vt510-rm/DECSED.
            case 'K': // Selective erase in line (DECSEL) - http://vt100.net/docs/vt510-rm/DECSEL.
                host.mAboutToAutoWrap = false;
                int fillChar = ' ';
                int startCol = -1;
                int startRow = -1;
                int endCol = -1;
                int endRow = -1;
                boolean justRow = (b == 'K');
                switch (host.getArg0(0)) {
                    case 0: // Erase from the active position to the end, inclusive (default).
                        startCol = host.mCursorCol;
                        startRow = host.mCursorRow;
                        endCol = host.mColumns;
                        endRow = justRow ? (host.mCursorRow + 1) : host.mRows;
                        break;
                    case 1: // Erase from start to the active position, inclusive.
                        startCol = 0;
                        startRow = justRow ? host.mCursorRow : 0;
                        endCol = host.mCursorCol + 1;
                        endRow = host.mCursorRow + 1;
                        break;
                    case 2: // Erase all of the display/line.
                        startCol = 0;
                        startRow = justRow ? host.mCursorRow : 0;
                        endCol = host.mColumns;
                        endRow = justRow ? (host.mCursorRow + 1) : host.mRows;
                        break;
                    default:
                        host.unknownSequence(b);
                        break;
                }
                long style = host.getStyle();
                for (int row = startRow; row < endRow; row++) {
                    int firstCol = row == host.mCursorRow ? startCol : 0;
                    int lastCol = row == host.mCursorRow ? endCol : host.mColumns;
                    for (int col = firstCol; col < lastCol; col++) {
                        if (!host.isCellProtectedFromErase(row, col, true))
                            host.mScreen.setChar(col, row, fillChar, style);
                    }
                }
                break;
            case 'h':
            case 'l':
                if (host.mArgIndex >= host.mArgs.length) host.mArgIndex = host.mArgs.length - 1;
                for (int i = 0; i <= host.mArgIndex; i++)
                    host.doDecSetOrReset(b == 'h', host.mArgs[i]);
                break;
            case 'n': // Device Status Report (DSR, DEC-specific).
                switch (host.getArg0(-1)) {
                    case 6:
                        // Extended Cursor Position (DECXCPR - http://www.vt100.net/docs/vt510-rm/DECXCPR). Page=1.
                        host.mSession.write(String.format(Locale.US, "\033[?%d;%d;1R", host.mCursorRow + 1 - host.originRowOffset(), host.mCursorCol + 1 - host.originColOffset()));
                        break;
                    case 15: // Printer status, 13 means that there is no printer.
                        host.mSession.write("\033[?13n");
                        break;
                    case 25: // User defined keys status, 20 means that they are unlocked.
                        host.mSession.write("\033[?20n");
                        break;
                    case 26: // Keyboard status, North American layout, ready, LK201.
                        host.mSession.write("\033[?27;1;0;0n");
                        break;
                    case 55: // Locator status, 50 means that there is no locator.
                        host.mSession.write("\033[?50n");
                        break;
                    case 56: // Locator type, 0 means that there is no locator.
                        host.mSession.write("\033[?57;0n");
                        break;
                    case 62: // Macro space (DECMSR), no macro space is available.
                        host.mSession.write("\033[0*{");
                        break;
                    case 63: // Memory checksum (DECCKSR), there are no macros so it is always zero.
                        host.mSession.write("\033P" + host.getArg(1, 0, false) + "!~0000\033\\");
                        break;
                    case 75: // Data integrity, 70 means that there is no malfunction.
                        host.mSession.write("\033[?70n");
                        break;
                    case 85: // Multiple session status, 83 means that the terminal is not configured for it.
                        host.mSession.write("\033[?83n");
                        break;
                    default:
                        host.finishSequence();
                        return;
                }
                break;
            case 'r':
            case 's':
                if (host.mArgIndex >= host.mArgs.length) host.mArgIndex = host.mArgs.length - 1;
                for (int i = 0; i <= host.mArgIndex; i++) {
                    int mode = host.mArgs[i];
                    if (b == 's') {
                        // Save the value that the mode has now, also when it is reset.
                        int value = host.decPrivateModeValue(mode);
                        if (value == 1 || value == 2) host.mSavedDecModes.put(mode, value == 1);
                        else Logger.logWarn(host.mClient, TerminalEmulator.LOG_TAG, "Ignoring request to save decset bit=" + mode);
                    } else {
                        Boolean saved = host.mSavedDecModes.get(mode);
                        if (saved != null) host.doDecSetOrReset(saved, mode);
                        else Logger.logWarn(host.mClient, TerminalEmulator.LOG_TAG, "Ignoring request to recall decset bit=" + mode);
                    }
                }
                break;
            case 'S': // XTSMGRAPHICS - CSI ? Pi ; Pa ; Pv S.
                handleXtsmGraphics();
                break;
            case '$':
                host.continueSequence(TerminalEmulator.ESC_CSI_QUESTIONMARK_ARG_DOLLAR);
                return;
            default:
                host.parseArg(b);
        }
    }

    private void handleXtsmGraphics() {
        if (host.mArgIndex < 1) return;
        int item = host.getArg(0, 0, false);
        int action = host.getArg(1, 0, false);
        if (item == 1) {
            int registers = com.termux.terminal.graphics.TerminalSixel.COLOR_REGISTER_COUNT;
            if (action == 1 || action == 2 || action == 4) {
                host.mSession.write(String.format(Locale.US, "\033[?1;0;%dS", registers));
            } else if (action == 3) {
                int value = host.getArg(2, 0, false);
                if (value > 0 && value <= registers) {
                    host.mSession.write(String.format(Locale.US, "\033[?1;0;%dS", value));
                } else {
                    host.mSession.write("\033[?1;3S");
                }
            } else {
                host.mSession.write("\033[?1;2S");
            }
        } else if (item == 2) {
            long maxWidth = (long) host.mColumns * host.mCellWidthPixels;
            long maxHeight = (long) host.mRows * host.mCellHeightPixels;
            int width = (int) Math.min(Integer.MAX_VALUE, maxWidth);
            int height = (int) Math.min(Integer.MAX_VALUE, maxHeight);
            if (action == 1 || action == 2 || action == 4) {
                host.mSession.write(String.format(Locale.US, "\033[?2;0;%d;%dS", width, height));
            } else if (action == 3) {
                int setWidth = host.getArg(2, 0, false);
                int setHeight = host.getArg(3, 0, false);
                if (setWidth > 0 && setHeight > 0) {
                    host.mSession.write(String.format(Locale.US, "\033[?2;0;%d;%dS", setWidth, setHeight));
                } else {
                    host.mSession.write("\033[?2;3S");
                }
            } else {
                host.mSession.write("\033[?2;2S");
            }
        } else {
            host.mSession.write(String.format(Locale.US, "\033[?%d;1S", item));
        }
    }

    public void doCsiBiggerThan(int b) {
        switch (b) {
            case 'c': // "${CSI}>c" or "${CSI}>c". Secondary Device Attributes (DA2).
                // Originally this was used for the terminal to respond with "identification code, firmware version level,
                // and hardware options" (http://vt100.net/docs/vt510-rm/DA2), with the first "41" meaning the VT420
                // terminal type. This is not used anymore, but the second version level field has been changed by xterm
                // to mean it's release number ("patch numbers" listed at http://invisible-island.net/xterm/xterm.log.html),
                // and some applications use it as a feature check:
                // * tmux used to have a "xterm won't reach version 500 for a while so set that as the upper limit" check,
                // and then check "xterm_version > 270" if rectangular area operations such as DECCRA could be used.
                // * vim checks xterm version number >140 for "Request termcap/terminfo string" functionality >276 for SGR
                // mouse report.
                // The third number is a keyboard identifier not used nowadays.
                host.mSession.write(host.mDeviceReportService.secondaryDeviceAttributes(host.mConformanceLevel));
                break;
            case 'm':
                // https://bugs.launchpad.net/gnome-terminal/+bug/96676/comments/25
                // Depending on the first number parameter, this can set one of the xterm resources
                // modifyKeyboard, modifyCursorKeys, modifyFunctionKeys and modifyOtherKeys.
                // http://invisible-island.net/xterm/manpage/xterm.html#RESOURCES

                // * modifyKeyboard (parameter=1):
                // Normally xterm makes a special case regarding modifiers (shift, control, etc.) to handle special keyboard
                // layouts (legacy and vt220). This is done to provide compatible keyboards for DEC VT220 and related
                // terminals that implement user-defined keys (UDK).
                // The bits of the resource value selectively enable modification of the given category when these keyboards
                // are selected. The default is "0":
                // (0) The legacy/vt220 keyboards interpret only the Control-modifier when constructing numbered
                // function-keys. Other special keys are not modified.
                // (1) allows modification of the numeric keypad
                // (2) allows modification of the editing keypad
                // (4) allows modification of function-keys, overrides use of Shift-modifier for UDK.
                // (8) allows modification of other special keys

                // * modifyCursorKeys (parameter=2):
                // Tells how to handle the special case where Control-, Shift-, Alt- or Meta-modifiers are used to add a
                // parameter to the escape sequence returned by a cursor-key. The default is "2".
                // - Set it to -1 to disable it.
                // - Set it to 0 to use the old/obsolete behavior.
                // - Set it to 1 to prefix modified sequences with CSI.
                // - Set it to 2 to force the modifier to be the second parameter if it would otherwise be the first.
                // - Set it to 3 to mark the sequence with a ">" to hint that it is private.

                // * modifyFunctionKeys (parameter=3):
                // Tells how to handle the special case where Control-, Shift-, Alt- or Meta-modifiers are used to add a
                // parameter to the escape sequence returned by a (numbered) function-
                // key. The default is "2". The resource values are similar to modifyCursorKeys:
                // Set it to -1 to permit the user to use shift- and control-modifiers to construct function-key strings
                // using the normal encoding scheme.
                // - Set it to 0 to use the old/obsolete behavior.
                // - Set it to 1 to prefix modified sequences with CSI.
                // - Set it to 2 to force the modifier to be the second parameter if it would otherwise be the first.
                // - Set it to 3 to mark the sequence with a ">" to hint that it is private.
                // If modifyFunctionKeys is zero, xterm uses Control- and Shift-modifiers to allow the user to construct
                // numbered function-keys beyond the set provided by the keyboard:
                // (Control) adds the value given by the ctrlFKeys resource.
                // (Shift) adds twice the value given by the ctrlFKeys resource.
                // (Control/Shift) adds three times the value given by the ctrlFKeys resource.
                //
                // As a special case, legacy (when oldFunctionKeys is true) or vt220 (when sunKeyboard is true)
                // keyboards interpret only the Control-modifier when constructing numbered function-keys.
                // This is done to provide compatible keyboards for DEC VT220 and related terminals that
                // implement user-defined keys (UDK).

                // * modifyOtherKeys (parameter=4):
                // Like modifyCursorKeys, tells xterm to construct an escape sequence for other keys (such as "2") when
                // modified by Control-, Alt- or Meta-modifiers. This feature does not apply to function keys and
                // well-defined keys such as TerminalEmulator.ESC or the control keys. The default is "0".
                // (0) disables this feature.
                // (1) enables this feature for keys except for those with well-known behavior, e.g., Tab, Backarrow and
                // some special control character cases, e.g., Control-Space to make a NUL.
                // (2) enables this feature for keys including the exceptions listed.
                Logger.logError(host.mClient, TerminalEmulator.LOG_TAG, "(ignored) CSI > MODIFY RESOURCE: " + host.getArg0(-1) + " to " + host.getArg1(-1));
                break;
            default:
                host.parseArg(b);
                break;
        }
    }

    public void doCsi(int b) {
        switch (b) {
            case '!':
                host.continueSequence(TerminalEmulator.ESC_CSI_EXCLAMATION);
                break;
            case '"':
                host.continueSequence(TerminalEmulator.ESC_CSI_DOUBLE_QUOTE);
                break;
            case '\'':
                host.continueSequence(TerminalEmulator.ESC_CSI_SINGLE_QUOTE);
                break;
            case '$':
                // The sequences with a dollar sign are from VT level 3.
                if (host.isConformanceLevelAtLeast(3)) host.continueSequence(TerminalEmulator.ESC_CSI_DOLLAR);
                else host.unknownSequence(b);
                break;
            case '*':
                // The sequences with an asterisk are from VT level 4.
                if (host.isConformanceLevelAtLeast(4)) host.continueSequence(TerminalEmulator.ESC_CSI_ARGS_ASTERIX);
                else host.unknownSequence(b);
                break;
            case '@': {
                // "CSI{n}@" - Insert ${n} space characters (ICH) - http://www.vt100.net/docs/vt510-rm/ICH.
                host.mAboutToAutoWrap = false;
                if (host.mCursorCol >= host.mLeftMargin && host.mCursorCol < host.mRightMargin) {
                    int columnsAfterCursor = host.mRightMargin - host.mCursorCol;
                    int spacesToInsert = Math.min(host.getArg0(1), columnsAfterCursor);
                    int charsToMove = columnsAfterCursor - spacesToInsert;
                    host.mScreen.blockCopy(host.mCursorCol, host.mCursorRow, charsToMove, 1, host.mCursorCol + spacesToInsert, host.mCursorRow);
                    host.blockClear(host.mCursorCol, host.mCursorRow, spacesToInsert);
                }
            }
            break;
            case 'A': // "CSI${n}A" - Cursor up (CUU) ${n} rows.
                host.setCursorRow(Math.max(0, host.mCursorRow - host.getArg0(1)));
                break;
            case 'B': // "CSI${n}B" - Cursor down (CUD) ${n} rows.
                host.setCursorRow(Math.min(host.mRows - 1, host.mCursorRow + host.getArg0(1)));
                break;
            case 'C': // "CSI${n}C" - Cursor forward (CUF).
            case 'a': // "CSI${n}a" - Horizontal position relative (HPR). From ISO-6428/ECMA-48.
                // Stop at the right margin when starting inside the margins, otherwise at the screen edge.
                host.setCursorCol(Math.min(host.mCursorCol < host.mRightMargin ? host.mRightMargin - 1 : host.mColumns - 1, host.mCursorCol + host.getArg0(1)));
                break;
            case 'D': // "CSI${n}D" - Cursor backward (CUB) ${n} columns.
                host.cursorBack(host.getArg0(1));
                break;
            case 'E': // "CSI{n}E - Cursor Next Line (CNL). From ISO-6428/ECMA-48.
                host.setCursorRow(Math.min(host.mRows - 1, host.mCursorRow + host.getArg0(1)));
                host.carriageReturn();
                break;
            case 'F': // "CSI{n}F - Cursor Previous Line (CPL). From ISO-6428/ECMA-48.
                host.setCursorRow(Math.max(0, host.mCursorRow - host.getArg0(1)));
                host.carriageReturn();
                break;
            case 'G': // "CSI${n}G" - Cursor horizontal absolute (CHA) to column ${n}.
                // In origin mode the column is relative to the left margin and cannot leave the margins.
                if (host.isDecsetInternalBitSet(TerminalEmulator.DECSET_BIT_ORIGIN_MODE)) {
                    host.setCursorCol(Math.min(host.mLeftMargin + host.getArg0(1) - 1, host.mRightMargin - 1));
                } else {
                    host.setCursorCol(Math.min(Math.max(1, host.getArg0(1)), host.mColumns) - 1);
                }
                break;
            case 'H': // "${CSI}${ROW};${COLUMN}H" - Cursor position (CUP).
            case 'f': // "${CSI}${ROW};${COLUMN}f" - Horizontal and Vertical Position (HVP).
                host.setCursorPosition(host.getArg1(1) - 1, host.getArg0(1) - 1);
                break;
            case 'I': // Cursor Horizontal Forward Tabulation (CHT). Move the active position n tabs forward.
                host.setCursorCol(host.nextTabStop(host.getArg0(1)));
                break;
            case 'J': // "${CSI}${0,1,2,3}J" - Erase in Display (ED)
                // ED ignores the scrolling margins.
                switch (host.getArg0(0)) {
                    case 0: // Erase from the active position to the end of the screen, inclusive (default).
                        host.eraseBlock(host.mCursorCol, host.mCursorRow, host.mColumns - host.mCursorCol, 1);
                        host.eraseBlock(0, host.mCursorRow + 1, host.mColumns, host.mRows - (host.mCursorRow + 1));
                        break;
                    case 1: // Erase from start of the screen to the active position, inclusive.
                        host.eraseBlock(0, 0, host.mColumns, host.mCursorRow);
                        host.eraseBlock(0, host.mCursorRow, host.mCursorCol + 1, 1);
                        break;
                    case 2: // Erase all of the display - all lines are erased, changed to single-width, and the cursor does not
                        // move..
                        host.eraseBlock(0, 0, host.mColumns, host.mRows);
                        break;
                    case 3: // Delete all lines saved in the scrollback buffer (xterm etc)
                        host.mMainBuffer.clearTranscript();
                        break;
                    default:
                        host.unknownSequence(b);
                        return;
                }
                host.mAboutToAutoWrap = false;
                break;
            case 'K': // "CSI{n}K" - Erase in line (EL).
                switch (host.getArg0(0)) {
                    case 0: // Erase from the cursor to the end of the line, inclusive (default)
                        host.eraseBlock(host.mCursorCol, host.mCursorRow, host.mColumns - host.mCursorCol, 1);
                        break;
                    case 1: // Erase from the start of the screen to the cursor, inclusive.
                        host.eraseBlock(0, host.mCursorRow, host.mCursorCol + 1, 1);
                        break;
                    case 2: // Erase all of the line.
                        host.eraseBlock(0, host.mCursorRow, host.mColumns, 1);
                        break;
                    default:
                        host.unknownSequence(b);
                        return;
                }
                host.mAboutToAutoWrap = false;
                break;
            case 'L': // "${CSI}{N}L" - insert ${N} lines (IL).
            {
                // Only inside the top, bottom, left and right margins, and only the columns between the margins move.
                if (host.mCursorRow >= host.mTopMargin && host.mCursorRow < host.mBottomMargin && host.mCursorCol >= host.mLeftMargin && host.mCursorCol < host.mRightMargin) {
                    int width = host.mRightMargin - host.mLeftMargin;
                    int linesAfterCursor = host.mBottomMargin - host.mCursorRow;
                    int linesToInsert = Math.min(host.getArg0(1), linesAfterCursor);
                    int linesToMove = linesAfterCursor - linesToInsert;
                    host.mScreen.blockCopy(host.mLeftMargin, host.mCursorRow, width, linesToMove, host.mLeftMargin, host.mCursorRow + linesToInsert);
                    host.blockClear(host.mLeftMargin, host.mCursorRow, width, linesToInsert);
                }
            }
            break;
            case 'M': // "${CSI}${N}M" - delete N lines (DL).
            {
                host.mAboutToAutoWrap = false;
                if (host.mCursorRow >= host.mTopMargin && host.mCursorRow < host.mBottomMargin && host.mCursorCol >= host.mLeftMargin && host.mCursorCol < host.mRightMargin) {
                    int width = host.mRightMargin - host.mLeftMargin;
                    int linesAfterCursor = host.mBottomMargin - host.mCursorRow;
                    int linesToDelete = Math.min(host.getArg0(1), linesAfterCursor);
                    int linesToMove = linesAfterCursor - linesToDelete;
                    host.mScreen.blockCopy(host.mLeftMargin, host.mCursorRow + linesToDelete, width, linesToMove, host.mLeftMargin, host.mCursorRow);
                    host.blockClear(host.mLeftMargin, host.mCursorRow + linesToMove, width, linesToDelete);
                }
            }
            break;
            case 'P': // "${CSI}{N}P" - delete ${N} characters (DCH).
            {
                // http://www.vt100.net/docs/vt510-rm/DCH: "If ${N} is greater than the number of characters between the
                // cursor and the right margin, then DCH only deletes the remaining characters.
                // As characters are deleted, the remaining characters between the cursor and right margin move to the left.
                // Character attributes move with the characters. The terminal adds blank spaces with no visual character
                // attributes at the right margin. DCH has no effect outside the scrolling margins."
                host.mAboutToAutoWrap = false;
                if (host.mCursorCol >= host.mLeftMargin && host.mCursorCol < host.mRightMargin) {
                    int cellsAfterCursor = host.mRightMargin - host.mCursorCol;
                    int cellsToDelete = Math.min(host.getArg0(1), cellsAfterCursor);
                    int cellsToMove = cellsAfterCursor - cellsToDelete;
                    host.mScreen.blockCopy(host.mCursorCol + cellsToDelete, host.mCursorRow, cellsToMove, 1, host.mCursorCol, host.mCursorRow);
                    host.blockClear(host.mCursorCol + cellsToMove, host.mCursorRow, cellsToDelete);
                }
            }
            break;
            case 'S': { // "${CSI}${N}S" - scroll up ${N} lines (default = 1) (SU).
                final int linesToScroll = host.getArg0(1);
                for (int i = 0; i < linesToScroll; i++)
                    host.scrollDownOneLine();
                break;
            }
            case 'T':
                if (host.mArgIndex == 0) {
                    // "${CSI}${N}T" - Scroll down N lines (default = 1) (SD).
                    // http://vt100.net/docs/vt510-rm/SD: "N is the number of lines to move the user window up in page
                    // memory. N new lines appear at the top of the display. N old lines disappear at the bottom of the
                    // display. You cannot pan past the top margin of the current page".
                    final int linesToScrollArg = host.getArg0(1);
                    final int linesBetweenTopAndBottomMargins = host.mBottomMargin - host.mTopMargin;
                    final int linesToScroll = Math.min(linesBetweenTopAndBottomMargins, linesToScrollArg);
                    host.mScreen.blockCopy(host.mLeftMargin, host.mTopMargin, host.mRightMargin - host.mLeftMargin, linesBetweenTopAndBottomMargins - linesToScroll, host.mLeftMargin, host.mTopMargin + linesToScroll);
                    host.blockClear(host.mLeftMargin, host.mTopMargin, host.mRightMargin - host.mLeftMargin, linesToScroll);
                } else {
                    // "${CSI}${func};${startx};${starty};${firstrow};${lastrow}T" - initiate highlight mouse tracking.
                    host.unimplementedSequence(b);
                }
                break;
            case 'X': // "${CSI}${N}X" - Erase ${N:=1} character(s) (ECH). FIXME: Clears character attributes?
                host.mAboutToAutoWrap = false;
                host.eraseBlock(host.mCursorCol, host.mCursorRow, Math.min(host.getArg0(1), host.mColumns - host.mCursorCol), 1);
                break;
            case 'Z': // Cursor Backward Tabulation (CBT). Move the active position n tabs backward.
                int numberOfTabs = host.getArg0(1);
                int newCol = 0;
                for (int i = host.mCursorCol - 1; i >= 0; i--)
                    if (host.mTabStop[i]) {
                        if (--numberOfTabs == 0) {
                            newCol = i;
                            break;
                        }
                    }
                host.setCursorCol(newCol);
                break;
            case '?': // Esc [ ? -- start of a private parameter byte
                host.continueSequence(TerminalEmulator.ESC_CSI_QUESTIONMARK);
                break;
            case '>': // "Esc [ >" -- start of a private parameter byte
                host.continueSequence(TerminalEmulator.ESC_CSI_BIGGERTHAN);
                break;
            case '<': // "Esc [ <" -- start of a private parameter byte
            case '=': // "Esc [ =" -- start of a private parameter byte
                host.continueSequence(TerminalEmulator.ESC_CSI_UNSUPPORTED_PARAMETER_BYTE);
                break;
            case '`': // Horizontal position absolute (HPA - http://www.vt100.net/docs/vt510-rm/HPA).
                host.setCursorColRespectingOriginMode(host.getArg0(1) - 1);
                break;
            case 'b': // Repeat the preceding graphic character Ps times (REP).
                if (host.mLastEmittedCodePoint == -1) break;
                final int numRepeat = host.getArg0(1);
                for (int i = 0; i < numRepeat; i++) host.emitCodePoint(host.mLastEmittedCodePoint);
                break;
            case 'c': // Primary Device Attributes (http://www.vt100.net/docs/vt510-rm/DA1) if argument is missing or zero.
                // The important part that may still be used by some (tmux stores this value but does not currently use it)
                // is the first response parameter identifying the terminal service class, where we send 64 for "vt420".
                // This is followed by a list of attributes which is probably unused by applications. Send like xterm.
                if (host.getArg0(0) == 0) host.mSession.write(host.mDeviceReportService.primaryDeviceAttributes(host.mConformanceLevel));
                break;
            case 'd': // TerminalEmulator.ESC [ Pn d - Vert Position Absolute
                // Relative to the margins in origin mode, like CUP.
                host.setCursorPosition(host.mCursorCol - host.originColOffset(), Math.max(1, host.getArg0(1)) - 1);
                break;
            case 'e': // Vertical Position Relative (VPR). From ISO-6429 (ECMA-48).
                host.setCursorPosition(host.mCursorCol - host.originColOffset(), host.mCursorRow - host.originRowOffset() + host.getArg0(1));
                break;
            // case 'f': "${CSI}${ROW};${COLUMN}f" - Horizontal and Vertical Position (HVP). Grouped with case 'H'.
            case 'g': // Clear tab stop
                switch (host.getArg0(0)) {
                    case 0:
                        host.mTabStop[host.mCursorCol] = false;
                        break;
                    case 3:
                        for (int i = 0; i < host.mColumns; i++) {
                            host.mTabStop[i] = false;
                        }
                        break;
                    default:
                        // Specified to have no effect.
                        break;
                }
                break;
            case 'h': // Set Mode
                host.doSetMode(true);
                break;
            case 'l': // Reset Mode
                host.doSetMode(false);
                break;
            case 'm': // Esc [ Pn m - character attributes. (can have up to 16 numerical arguments)
                host.selectGraphicRendition();
                break;
            case 'n': // Esc [ Pn n - ECMA-48 Status Report Commands
                // sendDeviceAttributes()
                switch (host.getArg0(0)) {
                    case 5: // Device status report (DSR):
                        // Answer is TerminalEmulator.ESC [ 0 n (Terminal OK).
                        byte[] dsr = {(byte) 27, (byte) '[', (byte) '0', (byte) 'n'};
                        host.mSession.write(dsr, 0, dsr.length);
                        break;
                    case 6: // Cursor position report (CPR):
                        // Answer is TerminalEmulator.ESC [ y ; x R, where x,y is
                        // the cursor location.
                        host.mSession.write(String.format(Locale.US, "\033[%d;%dR", host.mCursorRow + 1 - host.originRowOffset(), host.mCursorCol + 1 - host.originColOffset()));
                        break;
                    default:
                        break;
                }
                break;
            case 'r': // "CSI${top};${bottom}r" - set top and bottom Margins (DECSTBM).
            {
                // https://vt100.net/docs/vt510-rm/DECSTBM.html
                // The top margin defaults to 1, the bottom margin defaults to host.mRows.
                // The escape sequence numbers top 1..23, but we number top 0..22.
                // The escape sequence numbers bottom 2..24, and so do we (because we use a zero based numbering
                // scheme, but we store the first line below the bottom-most scrolling line.
                // As a result, we adjust the top line by -1, but we leave the bottom line alone.
                // A request with the bottom not below the top is ignored completely.
                int requestedTop = host.getArg0(1);
                int requestedBottom = Math.min(host.getArg1(host.mRows), host.mRows);
                if (requestedBottom > requestedTop) {
                    host.mTopMargin = requestedTop - 1;
                    host.mBottomMargin = requestedBottom;

                    // DECSTBM moves the cursor to column 1, line 1 of the page respecting origin mode.
                    host.setCursorPosition(0, 0);
                }
            }
            break;
            case 's':
                if (host.isDecsetInternalBitSet(TerminalEmulator.DECSET_BIT_LEFTRIGHT_MARGIN_MODE)) {
                    // Set left and right margins (DECSLRM - http://www.vt100.net/docs/vt510-rm/DECSLRM).
                    host.mLeftMargin = Math.min(host.getArg0(1) - 1, host.mColumns - 2);
                    host.mRightMargin = Math.max(host.mLeftMargin + 1, Math.min(host.getArg1(host.mColumns), host.mColumns));
                    // DECSLRM moves the cursor to column 1, line 1 of the page.
                    host.setCursorPosition(0, 0);
                } else {
                    // Save cursor (ANSI.SYS), available only when DECLRMM is disabled.
                    host.saveCursor();
                }
                break;
            case 't': // Window manipulation (from dtterm, as well as extensions)
                switch (host.getArg0(0)) {
                    case 11: // Report xterm window state. If the xterm window is open (non-iconified), it returns CSI 1 t .
                        host.mSession.write("\033[1t");
                        break;
                    case 13: // Report xterm window position. Result is CSI 3 ; x ; y t
                        host.mSession.write("\033[3;0;0t");
                        break;
                    case 14: // Report xterm window in pixels. Result is CSI 4 ; height ; width t
                        host.mSession.write(String.format(Locale.US, "\033[4;%d;%dt", host.mRows * host.mCellHeightPixels, host.mColumns * host.mCellWidthPixels));
                        break;
                    case 16: // Report xterm character cell size in pixels. Result is CSI 6 ; height ; width t
                        host.mSession.write(String.format(Locale.US, "\033[6;%d;%dt", host.mCellHeightPixels, host.mCellWidthPixels));
                        break;
                    case 18: // Report the size of the text area in characters. Result is CSI 8 ; height ; width t
                        host.mSession.write(String.format(Locale.US, "\033[8;%d;%dt", host.mRows, host.mColumns));
                        break;
                    case 19: // Report the size of the screen in characters. Result is CSI 9 ; height ; width t
                        // We report the same size as the view, since it's the view really isn't resizable from the shell.
                        host.mSession.write(String.format(Locale.US, "\033[9;%d;%dt", host.mRows, host.mColumns));
                        break;
                    case 20: // Report xterm windows icon label. Result is OSC L label ST. Disabled due to security concerns:
                        host.mSession.write("\033]LIconLabel\033\\");
                        break;
                    case 21: // Report xterm windows title. Result is OSC l label ST. Disabled due to security concerns:
                        host.mSession.write("\033]l\033\\");
                        break;
                    case 22:
                        // 22;0 -> Save xterm icon and window title on stack.
                        // 22;1 -> Save xterm icon title on stack.
                        // 22;2 -> Save xterm window title on stack.
                        host.mTitleStack.push(host.mTitle);
                        if (host.mTitleStack.size() > 20) {
                            // Limit size
                            host.mTitleStack.remove(0);
                        }
                        break;
                    case 23: // Like 22 above but restore from stack.
                        if (!host.mTitleStack.isEmpty()) host.setTitle(host.mTitleStack.pop());
                        break;
                    default:
                        // Ignore window manipulation.
                        break;
                }
                break;
            case 'u': // Restore cursor (ANSI.SYS).
                host.restoreCursor();
                break;
            case ' ':
                host.continueSequence(TerminalEmulator.ESC_CSI_ARGS_SPACE);
                break;
            default:
                host.parseArg(b);
                break;
        }
    }

    public void parseArg(int b) {
        if (b >= '0' && b <= '9') {
            if (host.mArgIndex < host.mArgs.length) {
                int oldValue = host.mArgs[host.mArgIndex];
                int thisDigit = b - '0';
                int value;
                if (oldValue >= 0) {
                    value = oldValue * 10 + thisDigit;
                } else {
                    value = thisDigit;
                }
                if (value > 9999)
                    value = 9999;
                host.mArgs[host.mArgIndex] = value;
            }
            host.continueSequence(host.mEscapeState);
        } else if (b == ';' || b == ':') {
            if (host.mArgIndex + 1 < host.mArgs.length) {
                host.mArgIndex++;
                if (b == ':') {
                    host.mArgsSubParamsBitSet |= 1 << host.mArgIndex;
                }
            } else {
                host.logError("Too many parameters when in state: " + host.mEscapeState);
            }
            host.continueSequence(host.mEscapeState);
        } else {
            host.unknownSequence(b);
        }
    }

    public int getArg0(int defaultValue) {
        return host.getArg(0, defaultValue, true);
    }

    public int getArg1(int defaultValue) {
        return host.getArg(1, defaultValue, true);
    }

    public int getArg(int index, int defaultValue, boolean treatZeroAsDefault) {
        int result = host.mArgs[index];
        if (result < 0 || (result == 0 && treatZeroAsDefault)) {
            result = defaultValue;
        }
        return result;
    }

    public boolean collectTerminalControlArgs(int b) {
        // FIXME: Use `Logger.logErrorDebug()` and elsewhere in terminal code when support is added
        //  to prevent logging potentially private data to logcat unless user has increased log level.
        if (host.mTerminalControlArgs.length() < host.mTerminalControlArgsMaxLength) {
            try {
                // Appending can cause an increase in capacity and cause an OOM.
                host.mTerminalControlArgs.appendCodePoint(b);
                host.continueSequence(host.mEscapeState);
                return true;
            } catch (Throwable t) {
                if (t instanceof OutOfMemoryError) System.gc();
                Logger.logError(host.mClient, TerminalEmulator.LOG_TAG, "Terminal control args collect failed for" +
                " char '" + (char) b + "' (numeric value=" + b + ") and" +
                " args string '" + host.mTerminalControlArgs.substring(0, Math.min(100, host.mTerminalControlArgs.length())) + "...' with length " + host.mTerminalControlArgs.length() +
                ": " + t.getMessage());
            }
        } else {
            Logger.logError(host.mClient, TerminalEmulator.LOG_TAG, "Terminal control args input will" +
                " overflow max args length " + host.mTerminalControlArgsMaxLength + " for" +
                " char '" + (char) b + "' (numeric value=" + b + ") and" +
                " args string '" + host.mTerminalControlArgs.substring(0, Math.min(100, host.mTerminalControlArgs.length())) + "...' with length " + host.mTerminalControlArgs.length());
        }

        host.clearTerminalControlArgs();
        host.finishSequence();
        return false;
    }

    public void clearTerminalControlArgs() {
        host.mTerminalControlArgsMaxLength = TerminalEmulator.TERMINAL_CONTROL_ARGS__DEFAULT_MAX_LENGTH;

        if (host.mTerminalControlArgs.capacity() <= TerminalEmulator.TERMINAL_CONTROL_ARGS__INITIAL_CAPACITY) {
            // Mark existing buffer as empty and reuse old array already allocated in
            // `StringBuffer` for future commands if required.
            host.mTerminalControlArgs.setLength(0);
        } else {
            // `setLength()` will only update internal length marker and not reduce internal array
            // capacity, and to deallocate extra memory `trimToSize()` needs to be called, which
            // creates another smaller array.
            // So just allocate a new object with an array with required initial capacity directly
            // instead of setting length to 0, then trimming to create a smaller array, then
            // increasing capacity again by creating a new array with required initial capacity by
            // calling `ensureCapacity()`.
            host.mTerminalControlArgs = new StringBuilder(TerminalEmulator.TERMINAL_CONTROL_ARGS__INITIAL_CAPACITY);
        }
    }

    public void ensureTerminalControlArgsCapacity(int capacity) {
        host.mTerminalControlArgs.ensureCapacity(capacity);
    }

    public void setTerminalControlArgsMaxLength(int length) {
        if (length > 0) {
            host.mTerminalControlArgsMaxLength = length;
        }
    }

    public void unimplementedSequence(int b) {
        host.logError("Unimplemented sequence char '" + (char) b + "' (U+" + String.format("%04x", b) + ")");
        host.finishSequence();
    }

    public void unknownSequence(int b) {
        host.logError("Unknown sequence char '" + (char) b + "' (numeric value=" + b + ")");
        host.finishSequence();
    }

    public void unknownParameter(int parameter) {
        host.logError("Unknown parameter: " + parameter);
        host.finishSequence();
    }

    public void logError(String errorType) {
        if (TerminalEmulator.LOG_ESCAPE_SEQUENCES) {
            StringBuilder buf = new StringBuilder();
            buf.append(errorType);
            buf.append(", escapeState=");
            buf.append(host.mEscapeState);
            boolean firstArg = true;
            if (host.mArgIndex >= host.mArgs.length) host.mArgIndex = host.mArgs.length - 1;
            for (int i = 0; i <= host.mArgIndex; i++) {
                int value = host.mArgs[i];
                if (value >= 0) {
                    if (firstArg) {
                        firstArg = false;
                        buf.append(", args={");
                    } else {
                        buf.append(',');
                    }
                    buf.append(value);
                }
            }
            if (!firstArg) buf.append('}');
            host.finishSequenceAndLogError(buf.toString());
        }
    }

    public void finishSequenceAndLogError(String error) {
        if (TerminalEmulator.LOG_ESCAPE_SEQUENCES) Logger.logWarn(host.mClient, TerminalEmulator.LOG_TAG, error);
        host.finishSequence();
    }

    public void finishSequence() {
        host.mEscapeState = TerminalEmulator.ESC_NONE;
    }

}