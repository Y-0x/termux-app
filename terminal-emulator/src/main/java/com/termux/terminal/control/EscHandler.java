package com.termux.terminal.control;

import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Objects;
import java.util.Stack;
import com.termux.terminal.screen.SavedScreenState;

import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TextStyle;
/** Extracted terminal feature: protocol.esc. */
public final class EscHandler {

    static final String LOG_TAG = "TerminalEsc";
    static final String CAP_TAG = "protocol.esc";
    private final TerminalEmulator host;

    public EscHandler(TerminalEmulator host) { this.host = host; }


    public void startEscapeSequence() {
        host.mEscapeState = TerminalEmulator.ESC;
        host.mArgIndex = 0;
        Arrays.fill(host.mArgs, -1);
        host.mArgsSubParamsBitSet = 0;
    }

    public void continueSequence(int state) {
        host.mEscapeState = state;
        host.mContinueSequence = true;
    }

    public void doEscPound(int b) {
        switch (b) {
            case '8': // Esc # 8 - DEC screen alignment test - fill screen with E's.
                // xterm also clears origin mode, resets the margins and homes the cursor.
                host.setDecsetinternalBit(TerminalEmulator.DECSET_BIT_ORIGIN_MODE, false);
                host.mLeftMargin = host.mTopMargin = 0;
                host.mBottomMargin = host.mRows;
                host.mRightMargin = host.mColumns;
                host.mScreen.blockSet(0, 0, host.mColumns, host.mRows, 'E', host.getStyle());
                host.setCursorPosition(0, 0);
                break;
            default:
                host.unknownSequence(b);
                break;
        }
    }

    public void doEsc(int b) {
        switch (b) {
            case '#':
                host.continueSequence(TerminalEmulator.ESC_POUND);
                break;
            case '(':
                host.continueSequence(TerminalEmulator.ESC_SELECT_LEFT_PAREN);
                break;
            case ')':
                host.continueSequence(TerminalEmulator.ESC_SELECT_RIGHT_PAREN);
                break;
            case '6': // Back index (http://www.vt100.net/docs/vt510-rm/DECBI). Move left, insert blank column if start.
                if (host.mCursorCol < host.mLeftMargin || host.mCursorCol >= host.mRightMargin) {
                    // Outside the margins this is a plain cursor move.
                    host.setCursorCol(Math.max(0, host.mCursorCol - 1));
                } else if (host.mCursorCol > host.mLeftMargin) {
                    host.mCursorCol--;
                } else {
                    int rows = host.mBottomMargin - host.mTopMargin;
                    host.mScreen.blockCopy(host.mLeftMargin, host.mTopMargin, host.mRightMargin - host.mLeftMargin - 1, rows, host.mLeftMargin + 1, host.mTopMargin);
                    host.mScreen.blockSet(host.mLeftMargin, host.mTopMargin, 1, rows, ' ', TextStyle.encode(host.mForeColor, host.mBackColor, 0));
                }
                break;
            case '7': // DECSC save cursor - http://www.vt100.net/docs/vt510-rm/DECSC
                host.saveCursor();
                break;
            case '8': // DECRC restore cursor - http://www.vt100.net/docs/vt510-rm/DECRC
                host.restoreCursor();
                break;
            case '9': // Forward Index (http://www.vt100.net/docs/vt510-rm/DECFI). Move right, insert blank column if end.
                if (host.mCursorCol < host.mLeftMargin || host.mCursorCol >= host.mRightMargin) {
                    host.setCursorCol(Math.min(host.mColumns - 1, host.mCursorCol + 1));
                } else if (host.mCursorCol < host.mRightMargin - 1) {
                    host.mCursorCol++;
                } else {
                    int rows = host.mBottomMargin - host.mTopMargin;
                    host.mScreen.blockCopy(host.mLeftMargin + 1, host.mTopMargin, host.mRightMargin - host.mLeftMargin - 1, rows, host.mLeftMargin, host.mTopMargin);
                    host.mScreen.blockSet(host.mRightMargin - 1, host.mTopMargin, 1, rows, ' ', TextStyle.encode(host.mForeColor, host.mBackColor, 0));
                }
                break;
            case 'Z': // DECID - Identify Terminal (http://vt100.net/docs/vt510-rm/DECID), the same as DA1.
                host.mSession.write(host.mDeviceReportService.primaryDeviceAttributes(host.mConformanceLevel));
                break;
            case 'c': // RIS - Reset to Initial State (http://vt100.net/docs/vt510-rm/RIS).
                host.reset();
                host.mConformanceLevel = 65;
                host.mMainBuffer.clearTranscript();
                host.blockClear(0, 0, host.mColumns, host.mRows);
                host.setCursorPosition(0, 0);
                break;
            case 'D': // INDEX
                host.doLinefeed();
                break;
            case 'E': // Next line (http://www.vt100.net/docs/vt510-rm/NEL).
                // Move down first, then to the first column of the page, or of the margins in origin mode.
                host.doLinefeed();
                host.setCursorCol(host.isDecsetInternalBitSet(TerminalEmulator.DECSET_BIT_ORIGIN_MODE) ? host.mLeftMargin : 0);
                break;
            case 'F': // Cursor to lower-left corner of screen
                host.setCursorRowCol(0, host.mBottomMargin - 1);
                break;
            case 'H': // Tab set
                host.mTabStop[host.mCursorCol] = true;
                break;
            case 'M': // "${TerminalEmulator.ESC}M" - reverse index (RI).
                // http://www.vt100.net/docs/vt100-ug/chapter3.html: "Move the active position to the same horizontal
                // position on the preceding line. If the active position is at the top margin, a scroll down is performed".
                if (host.mCursorRow == host.mTopMargin && host.mCursorCol >= host.mLeftMargin && host.mCursorCol < host.mRightMargin) {
                    host.mScreen.blockCopy(host.mLeftMargin, host.mTopMargin, host.mRightMargin - host.mLeftMargin, host.mBottomMargin - (host.mTopMargin + 1), host.mLeftMargin, host.mTopMargin + 1);
                    host.blockClear(host.mLeftMargin, host.mTopMargin, host.mRightMargin - host.mLeftMargin);
                } else {
                    // Above the top margin the cursor can go up to the first row, otherwise it stops at the top margin.
                    host.setCursorRow(Math.max(host.mCursorRow >= host.mTopMargin ? host.mTopMargin : 0, host.mCursorRow - 1));
                }
                break;
            case 'V': // SPA - Start of guarded area, the text that follows has ISO protection.
                host.mProtectedMode = TerminalEmulator.PROTECTED_MODE_ISO;
                host.mEffect |= TextStyle.CHARACTER_ATTRIBUTE_PROTECTED;
                break;
            case 'W': // EPA - End of guarded area. The mode stays, the cells that were written keep their protection.
                host.mEffect &= ~TextStyle.CHARACTER_ATTRIBUTE_PROTECTED;
                break;
            case 'N': // SS2, ignore.
            case '0': // SS3, ignore.
                break;
            case 'P': // Device control string
                host.clearTerminalControlArgs();
                host.clearDcsTypeVariables();
                host.continueSequence(TerminalEmulator.ESC_DCS);
                break;
            case '[':
                host.continueSequence(TerminalEmulator.ESC_CSI);
                break;
            case '=': // DECKPAM
                host.setDecsetinternalBit(TerminalEmulator.DECSET_BIT_APPLICATION_KEYPAD, true);
                break;
            case ']': // OSC
                host.clearTerminalControlArgs();
                host.clearOscTypeVariables();
                host.continueSequence(TerminalEmulator.ESC_OSC);
                break;
            case '>': // DECKPNM
                host.setDecsetinternalBit(TerminalEmulator.DECSET_BIT_APPLICATION_KEYPAD, false);
                break;
            case '^': // PM - Privacy Message. The string is ignored like APC.
            case 'X': // SOS - Start Of String. The string is ignored like APC.
            case '_': // APC - Application Program Command.
                host.clearTerminalControlArgs();
                host.continueSequence(TerminalEmulator.ESC_APC);
                break;
            default:
                host.unknownSequence(b);
                break;
        }
    }

    public void saveCursor() {
        SavedScreenState state = (host.mScreen == host.mMainBuffer) ? host.mSavedStateMain : host.mSavedStateAlt;
        state.mSavedCursorRow = host.mCursorRow;
        state.mSavedCursorCol = host.mCursorCol;
        state.mSavedEffect = host.mEffect;
        state.mSavedForeColor = host.mForeColor;
        state.mSavedBackColor = host.mBackColor;
        state.mSavedUnderlineColor = host.mUnderlineColor;
        state.mSavedUnderlineStyle = host.mUnderlineStyle;
        state.mSavedDecFlags = host.mCurrentDecSetFlags;
        state.mUseLineDrawingG0 = host.mUseLineDrawingG0;
        state.mUseLineDrawingG1 = host.mUseLineDrawingG1;
        state.mUseLineDrawingUsesG0 = host.mUseLineDrawingUsesG0;
        state.mSavedAboutToAutoWrap = host.mAboutToAutoWrap;
    }

    public void restoreCursor() {
        SavedScreenState state = (host.mScreen == host.mMainBuffer) ? host.mSavedStateMain : host.mSavedStateAlt;
        host.setCursorRowCol(state.mSavedCursorRow, state.mSavedCursorCol);
        host.mEffect = state.mSavedEffect;
        host.mForeColor = state.mSavedForeColor;
        host.mBackColor = state.mSavedBackColor;
        host.mUnderlineColor = state.mSavedUnderlineColor;
        host.mUnderlineStyle = state.mSavedUnderlineStyle;
        // Only the pending wrap flag and origin mode are restored, auto wrap mode itself is not.
        int mask = TerminalEmulator.DECSET_BIT_ORIGIN_MODE;
        host.mCurrentDecSetFlags = (host.mCurrentDecSetFlags & ~mask) | (state.mSavedDecFlags & mask);
        host.mUseLineDrawingG0 = state.mUseLineDrawingG0;
        host.mUseLineDrawingG1 = state.mUseLineDrawingG1;
        host.mUseLineDrawingUsesG0 = state.mUseLineDrawingUsesG0;
        // Must come after setCursorRowCol because that call clears the flag.
        // It is only valid while the cursor is still in the last column.
        host.mAboutToAutoWrap = state.mSavedAboutToAutoWrap && host.mCursorCol == host.mRightMargin - 1;
    }

}