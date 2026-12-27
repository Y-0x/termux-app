package com.termux.terminal.screen;

import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Objects;
import java.util.Stack;

import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TerminalBuffer;
/** Extracted terminal feature: modes. */
public final class TerminalModes {

    static final String LOG_TAG = "TerminalModes";
    static final String CAP_TAG = "modes";
    private final TerminalEmulator host;

    public TerminalModes(TerminalEmulator host) { this.host = host; }


    public static boolean isPermanentlyResetDecMode(int mode) {
        return mode == 60; // DECHCCM, there is no horizontal scrolling.
    }

    public static boolean isPermanentlyResetAnsiMode(int mode) {
        return mode == 1 || mode == 5 || (mode >= 7 && mode <= 11) || (mode >= 13 && mode <= 19);
    }

    public static int rememberedDecModeBit(int mode) {
        switch (mode) {
            case 4: return 1; // DECSCLM.
            case 18: return 1 << 1; // DECPFF.
            case 19: return 1 << 2; // DECPEX.
            case 35: return 1 << 3; // DECHEBM.
            case 41: return 1 << 4; // The more fix of xterm for curses, see tabToNextStop.
            case 42: return 1 << 5; // DECNRCM.
            case 67: return 1 << 6; // DECBKM.
            case 95: return 1 << 7; // DECNCSM.
            default: return 0;
        }
    }

    public boolean isConformanceLevelAtLeast(int vtLevel) {
        return host.mConformanceLevel >= 60 + vtLevel;
    }

    public boolean isDecsetInternalBitSet(int bit) {
        return (host.mCurrentDecSetFlags & bit) != 0;
    }

    public void setDecsetinternalBit(int internalBit, boolean set) {
        if (set) {
            // The mouse modes are mutually exclusive.
            if (internalBit == TerminalEmulator.DECSET_BIT_MOUSE_TRACKING_PRESS_RELEASE) {
                host.setDecsetinternalBit(TerminalEmulator.DECSET_BIT_MOUSE_TRACKING_BUTTON_EVENT, false);
            } else if (internalBit == TerminalEmulator.DECSET_BIT_MOUSE_TRACKING_BUTTON_EVENT) {
                host.setDecsetinternalBit(TerminalEmulator.DECSET_BIT_MOUSE_TRACKING_PRESS_RELEASE, false);
            }
        }
        if (set) {
            host.mCurrentDecSetFlags |= internalBit;
        } else {
            host.mCurrentDecSetFlags &= ~internalBit;
        }
    }

    public static int mapDecSetBitToInternalBit(int decsetBit) {
        switch (decsetBit) {
            case 1:
                return TerminalEmulator.DECSET_BIT_APPLICATION_CURSOR_KEYS;
            case 5:
                return TerminalEmulator.DECSET_BIT_REVERSE_VIDEO;
            case 6:
                return TerminalEmulator.DECSET_BIT_ORIGIN_MODE;
            case 7:
                return TerminalEmulator.DECSET_BIT_AUTOWRAP;
            case 25:
                return TerminalEmulator.DECSET_BIT_CURSOR_ENABLED;
            case 66:
                return TerminalEmulator.DECSET_BIT_APPLICATION_KEYPAD;
            case 69:
                return TerminalEmulator.DECSET_BIT_LEFTRIGHT_MARGIN_MODE;
            case 45:
                return TerminalEmulator.DECSET_BIT_REVERSE_WRAP;
            case 1045:
                return TerminalEmulator.DECSET_BIT_REVERSE_WRAP_EXTENDED;
            case 1000:
                return TerminalEmulator.DECSET_BIT_MOUSE_TRACKING_PRESS_RELEASE;
            case 1002:
                return TerminalEmulator.DECSET_BIT_MOUSE_TRACKING_BUTTON_EVENT;
            case 1004:
                return TerminalEmulator.DECSET_BIT_SEND_FOCUS_EVENTS;
            case 1006:
                return TerminalEmulator.DECSET_BIT_MOUSE_PROTOCOL_SGR;
            case 2004:
                return TerminalEmulator.DECSET_BIT_BRACKETED_PASTE_MODE;
            default:
                return -1;
            // throw new IllegalArgumentException("Unsupported decset: " + decsetBit);
        }
    }

    public int decPrivateModeValue(int mode) {
        if (mode == 47 || mode == 1047 || mode == 1049) {
            // This state is carried by host.mScreen pointer.
            return (host.mScreen == host.mAltBuffer) ? 1 : 2;
        }
        if (mode == 12) return host.isCursorBlinking() ? 1 : 2;
        if (TerminalEmulator.isPermanentlyResetDecMode(mode)) return 4;
        if (mode == 3) return host.mColumnMode == TerminalEmulator.COLUMN_MODE_WIDE ? 1 : 2;
        if (mode == 40) return host.mAllow80To132 ? 1 : 2;
        if (mode == TerminalEmulator.GRAPHEME_CLUSTERING_MODE) return host.mGraphemeClusters ? 1 : 2;
        if (TerminalEmulator.rememberedDecModeBit(mode) != 0) return (host.mRememberedDecModes & TerminalEmulator.rememberedDecModeBit(mode)) != 0 ? 1 : 2;
        int internalBit = TerminalEmulator.mapDecSetBitToInternalBit(mode);
        if (internalBit == -1) return 0;
        return host.isDecsetInternalBitSet(internalBit) ? 1 : 2;
    }

    public void doDecSetOrReset(boolean setting, int externalBit) {
        // The left and right margins are from VT level 4.
        if (externalBit == 69 && !host.isConformanceLevelAtLeast(4)) return;
        int internalBit = TerminalEmulator.mapDecSetBitToInternalBit(externalBit);
        if (internalBit != -1) {
            host.setDecsetinternalBit(internalBit, setting);
        }
        switch (externalBit) {
            case 1: // Application Cursor Keys (DECCKM).
                break;
            case 3: // Set: 132 column mode. Reset: 80 column mode. ANSI name: DECCOLM.
                host.setColumnMode(setting ? TerminalEmulator.COLUMN_MODE_WIDE : TerminalEmulator.COLUMN_MODE_NARROW);
                // Sets the left, right, top and bottom scrolling margins to their default positions, which is important for
                // the "reset" utility to really reset the terminal:
                host.mLeftMargin = host.mTopMargin = 0;
                host.mBottomMargin = host.mRows;
                host.mRightMargin = host.mColumns;
                // "DECCOLM resets vertical split screen mode (DECLRMM) to unavailable":
                host.setDecsetinternalBit(TerminalEmulator.DECSET_BIT_LEFTRIGHT_MARGIN_MODE, false);
                // "Erases all data in page memory", but DECNCSM of VT level 5 keeps the screen:
                if ((host.mRememberedDecModes & TerminalEmulator.rememberedDecModeBit(95)) == 0 || !host.isConformanceLevelAtLeast(5)) {
                    host.blockClear(0, 0, host.mColumns, host.mRows);
                }
                host.setCursorRowCol(0, 0);
                break;
            case 4: // DECSCLM-Scrolling Mode.
            case 18: // DECPFF - Print form feed.
            case 19: // DECPEX - Print extent.
            case 35: // DECHEBM - Hebrew encoding.
            case 41: // More fix for curses, see the tab handling.
            case 42: // DECNRCM - National replacement character sets.
            case 67: // DECBKM - Backarrow key sends backspace, see host.isBackarrowKeySendsBackspace().
            case 95: // DECNCSM - No clearing of the screen on a column change, see DECCOLM.
                // The ones without a note have no effect, they are only remembered.
                if (externalBit == 95 && !host.isConformanceLevelAtLeast(5)) break;
                if (setting) host.mRememberedDecModes |= TerminalEmulator.rememberedDecModeBit(externalBit);
                else host.mRememberedDecModes &= ~TerminalEmulator.rememberedDecModeBit(externalBit);
                break;
            case 5: // Reverse video. No action.
                break;
            case 6: // Set: Origin Mode. Reset: Normal Cursor Mode. Ansi name: DECOM.
                if (setting) host.setCursorPosition(0, 0);
                break;
            case 7: // Wrap-around bit, not specific action.
            case 8: // Auto-repeat Keys (DECARM). Do not implement.
            case 9: // X10 mouse reporting - outdated. Do not implement.
                break;
            case 12: // Start or stop the blinking cursor, att610.
                host.mCursorBlinkRequested = setting;
                host.mCursorBlinkState = true;
                break;
            case 25: // Hide/show cursor - no action needed, renderer will check with host.shouldCursorBeVisible().
                if (host.mClient != null)
                    host.mClient.onTerminalCursorStateChange(setting);
                break;
            case 40: // Allow 80 => 132 Mode, it decides if DECCOLM does anything.
                host.mAllow80To132 = setting;
                break;
            case 45: // Reverse wrap-around, the mapped bit is enough.
            case 1045: // Extended reverse wrap-around, the mapped bit is enough.
            case 66: // Application keypad (DECNKM).
                break;
            case 69: // Left and right margin mode (DECLRMM).
                if (!setting) {
                    host.mLeftMargin = 0;
                    host.mRightMargin = host.mColumns;
                }
                break;
            case 1000:
            case 1001:
            case 1002:
            case 1003:
            case 1004:
            case 1005: // UTF-8 mouse mode, ignore.
            case 1006: // SGR Mouse Mode
            case 1015:
            case 1034: // Interpret "meta" key, sets eighth bit.
                break;
            case 1048: // Set: Save cursor as in DECSC. Reset: Restore cursor as in DECRC.
                if (setting)
                    host.saveCursor();
                else
                    host.restoreCursor();
                break;
            case 47:
            case 1047:
            case 1049: {
                // Set: Save cursor as in DECSC and use Alternate Screen Buffer, clearing it first.
                // Reset: Use Normal Screen Buffer and restore cursor as in DECRC.
                TerminalBuffer newScreen = setting ? host.mAltBuffer : host.mMainBuffer;
                if (newScreen != host.mScreen) {
                    boolean resized = !(newScreen.mColumns == host.mColumns && newScreen.mScreenRows == host.mRows);
                    // Modes 47 and 1047 leave the cursor alone, like xterm.
                    if (setting && externalBit == 1049) host.saveCursor();
                    // Mode 1047 clears the alternate screen when it is left.
                    if (!setting && externalBit == 1047) host.mScreen.blockSet(0, 0, host.mColumns, host.mRows, ' ', host.getStyle());
                    host.mScreen = newScreen;
                    if (!setting && externalBit == 1049) {
                        int col = host.mSavedStateMain.mSavedCursorCol;
                        int row = host.mSavedStateMain.mSavedCursorRow;
                        host.restoreCursor();
                        if (resized) {
                            // Restore cursor position _not_ clipped to current screen (let host.resizeScreen() handle that):
                            host.mCursorCol = col;
                            host.mCursorRow = row;
                        }
                    }
                    // Check if buffer size needs to be updated:
                    if (resized) host.resizeScreen();
                    // Clear new screen if alt buffer:
                    // Mode 47 keeps whatever the alternate screen held before.
                    if (newScreen == host.mAltBuffer && externalBit != 47)
                        newScreen.blockSet(0, 0, host.mColumns, host.mRows, ' ', host.getStyle());
                }
                break;
            }
            case 2004:
                // Bracketed paste mode - setting bit is enough.
                break;
            case TerminalEmulator.GRAPHEME_CLUSTERING_MODE:
                host.setGraphemeClusters(setting);
                break;
            default:
                host.unknownParameter(externalBit);
                break;
        }
    }

    public void doSetMode(boolean newValue) {
        int modeBit = host.getArg0(0);
        switch (modeBit) {
            case 4: // Set="Insert Mode". Reset="Replace Mode". (IRM).
                host.mInsertMode = newValue;
                break;
            case 20: // Set is New Line, reset is Normal Linefeed, LNM.
                // http://www.vt100.net/docs/vt510-rm/LNM
                host.mLinefeedMode = newValue;
                break;
            case 2: // Set locks the keyboard, reset unlocks it, KAM.
                // http://www.vt100.net/docs/vt510-rm/KAM
                host.mKeyboardLocked = newValue;
                break;
            case 12: // Set sends only, reset echoes the keyboard to the screen, SRM.
                // http://www.vt100.net/docs/vt510-rm/SRM
                host.mLocalEcho = !newValue;
                break;
            case 34:
                // Normal cursor visibility - when using TERM=screen, see
                // http://www.gnu.org/software/screen/manual/html_node/Control-Sequences.html
                break;
            default:
                host.unknownParameter(modeBit);
                break;
        }
    }

}