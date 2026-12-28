package com.termux.terminal.control;

import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Objects;
import java.util.Stack;

import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TextStyle;
import com.termux.terminal.Logger;
import com.termux.terminal.graphics.TerminalSixel;
/** Extracted terminal feature: protocol.dcs. */
public final class DcsHandler {

    static final String LOG_TAG = "TerminalDcs";
    static final String CAP_TAG = "protocol.dcs";
    private final TerminalEmulator host;

    public DcsHandler(TerminalEmulator host) { this.host = host; }


    public void doDcs(final int b) {
        if (
            // End of DCS if string terminator ST `TerminalEmulator.ESC \` received.
            (host.ESC_DCS__ESC && b == '\\') ||
            // If sixel continuation after sixel start and a
            // Color Introducer `#`, Graphics Repeat Introducer `!` or Raster Attributes `"`
            // command is received, then process any previous commands, or if end of input
            // with a ST received.
            // If `b` is a Color Introducer `#`, Graphics Repeat Introducer `!` or Raster Attributes `"`
            // command, then it is added to buffer in code below and more input is waited for as
            // further arguments need to be received for its command before it can be processed,
            // which is not until the next command is received.
            // We wait till at least `host.mTerminalControlArgsMaxLength / 2` commands string has
            // been received. The divide by 2 is done since if near the max length, a new command
            // starts and it does not end before the max length, then `Terminal control args overflow
            // error would occur.
            // If the first command has been fully received, then we run it immediately in case
            // it is the Raster Attributes command containing the "rough" horizontal and vertical
            // size of image, which is used to set the capacity of the `host.mTerminalControlArgs` buffer
            // and also resize the bitmap, so that memory allocations are avoided if possible.
            // `host.mTerminalControlArgs.length() > 1` is done so that loop does not engage on first
            // character after `q` and only after first command has been fully received.
            (host.ESC_DCS__SIXEL && ((b == '#' || b == '!' || b == '"') &&
                ((host.mTerminalControlArgs.length() >= (host.mTerminalControlArgsMaxLength / 2)) || (host.mTerminalControlArgs.length() > 1 && host.mSixelCommandPartNum == 1))))
        ) {
                String dcs = host.mTerminalControlArgs.toString();

                // Request Selection or Setting (DECRQSS) `DCS $ q P t ST`.
                // - https://vt100.net/docs/vt510-rm/DECRQSS.html
                if (dcs.startsWith("$q")) {
                    if (dcs.equals("$q\"p")) {
                        // DECSCL, conformance level, http://www.vt100.net/docs/vt510-rm/DECSCL:
                        // The second number is 1 for 7-bit controls.
                        host.mSession.write("\033P1$r" + host.mConformanceLevel + ";1\"p\033\\");
                    } else if (dcs.equals("$q q")) {
                        // DECSCUSR, report the cursor style the same way as xterm.
                        // Values 1 and 2 are block, 3 and 4 underline, 5 and 6 bar, odd values blink.
                        int cursorStyleCode = host.mCursorStyle * 2 + (host.isCursorBlinking() ? 1 : 2);
                        host.mSession.write("\033P1$r" + cursorStyleCode + " q\033\\");
                    } else if (dcs.equals("$qm")) {
                        // SGR, the active character attributes and colors. Applications use it to detect true color.
                        host.mSession.write("\033P1$r" + host.currentSgrParameters() + "m\033\\");
                    } else if (dcs.equals("$q\"q")) {
                        // DECSCA, the character protection attribute.
                        boolean decProtected = host.mProtectedMode == TerminalEmulator.PROTECTED_MODE_DEC && (host.mEffect & TextStyle.CHARACTER_ATTRIBUTE_PROTECTED) != 0;
                        host.mSession.write("\033P1$r" + (decProtected ? 1 : 0) + "\"q\033\\");
                    } else if (dcs.equals("$q$}")) {
                        // DECSASD, the main display is always the active one.
                        host.mSession.write("\033P1$r0$}\033\\");
                    } else if (dcs.equals("$q$~")) {
                        // DECSSDT, there is no status line.
                        host.mSession.write("\033P1$r0$~\033\\");
                    } else if (dcs.equals("$q*x")) {
                        // DECSACE, the extent of attribute changes of DECCARA and DECRARA.
                        host.mSession.write("\033P1$r" + host.mAttributeChangeExtent + "*x\033\\");
                    } else if (dcs.equals("$qt")) {
                        // DECSLPP, the lines per page. The page has the rows of the screen.
                        host.mSession.write("\033P1$r" + host.mRows + "t\033\\");
                    } else if (dcs.equals("$q*|")) {
                        // DECSNLS, the lines per screen.
                        host.mSession.write("\033P1$r" + host.mRows + "*|\033\\");
                    } else if (dcs.equals("$qr")) {
                        // DECSTBM, top and bottom margins.
                        host.mSession.write("\033P1$r" + (host.mTopMargin + 1) + ";" + host.mBottomMargin + "r\033\\");
                    } else if (dcs.equals("$qs")) {
                        // DECSLRM, left and right margins.
                        host.mSession.write("\033P1$r" + (host.mLeftMargin + 1) + ";" + host.mRightMargin + "s\033\\");
                    } else {
                        // An invalid request gets the answer DCS 0 $ r ST.
                        host.mSession.write("\033P0$r\033\\");
                        host.finishSequenceAndLogError("Unrecognized DECRQSS string: '" + dcs + "'");
                    }
                } else if (dcs.startsWith("+q")) {
                    host.mDeviceReportService.handleTermcapRequest(dcs, host.mSession, host.mClient,
                        host.isDecsetInternalBitSet(TerminalEmulator.DECSET_BIT_APPLICATION_CURSOR_KEYS),
                        host.isDecsetInternalBitSet(TerminalEmulator.DECSET_BIT_APPLICATION_KEYPAD));
                }
                // If `s..s` or `ST` received from Sixel Device Control String `DCS q s..s ST` or `DCS P1; P2; P3; q s..s ST` command.
                else if (host.ESC_DCS__SIXEL) {
                    host.mSixelCommandPartNum++;

                    boolean isValidDcs = host.processSixelDcs(dcs);

                    if (!isValidDcs) {
                        host.clearTerminalControlArgs();
                        host.clearDcsTypeVariables();
                        host.finishSequence();
                        return;
                    }

                    if (host.ESC_DCS__ESC && b == '\\') {
                        int n = host.mScreen.sixelEnd(host.mCursorCol, host.mCursorRow, host.mCellWidthPixels, host.mCellHeightPixels);
                        for(; n > 0; n--) {
                            host.doLinefeed();
                        }

                        // Clear DCS args buffer and variables and finish sequence.
                    } else {
                        host.ESC_DCS__ESC = false;

                        // Clear DCS args buffer to receive further new input in empty buffer.
                        host.clearTerminalControlArgs();

                        // Increase capacity to expected capacity if `Raster Attributes` command
                        // was sent with image width and height, or to default
                        // `TerminalEmulator.SIXEL_ARGS__INITIAL_CAPACITY` set by `host.startIfSixelDcs()`.
                        if (host.mSixelArgsCapacity != null) {
                            host.ensureTerminalControlArgsCapacity(host.mSixelArgsCapacity);
                        }

                        // If `b` is a Color Introducer `#`, Graphics Repeat Introducer `!` or Raster Attributes `"`
                        // command, then add to buffer and wait for more input as further arguments
                        // need to be received for its command before it can be processed, which is
                        // not until the next command is received.
                        if (!host.collectTerminalControlArgs(b)) return;

                        return;
                    }
                } else {
                    if (TerminalEmulator.LOG_ESCAPE_SEQUENCES)
                        Logger.logError(host.mClient, TerminalEmulator.LOG_TAG, "Unrecognized device control string: " + dcs);
                }

                // Clear DCS args buffer and variables and finish sequence.
                host.clearTerminalControlArgs();
                host.clearDcsTypeVariables();
                host.finishSequence();
        } else {
                host.ESC_DCS__ESC = false;

                if (!host.collectTerminalControlArgs(b)) return;

                if (host.ESC_DCS__CHECK_IF_SIXEL && !host.ESC_DCS__SIXEL) {
                    // Check if `DCS q` or `DCS P1; P2; P3; q` received from Sixel
                    // Device Control String `DCS q s..s ST` or `DCS P1; P2; P3; q s..s ST` command.
                    // If received, then wait for more input after `q`.
                    if (b == 'q') {
                        host.startIfSixelDcs();
                    } else if (b == ';' || (b >= '0' && b <= '9')) {
                        // Ignore.
                    } else {
                        host.ESC_DCS__CHECK_IF_SIXEL = false;
                    }
                }
        }
    }

    public void clearDcsTypeVariables() {
        host.ESC_DCS__ESC = false;
        host.mIsFastPathDcs = false;

        host.ESC_DCS__SIXEL = false;
        host.ESC_DCS__CHECK_IF_SIXEL = true;
        host.mSixelCommandPartNum = 0;
        host.mSixelArgsCapacity = null;
        host.mScreen.sixelClear();
    }

    public void startIfSixelDcs() {
        int[] sixelDcsSetupArgs = host.getSixelDcsSetupArgs(host.mTerminalControlArgs.toString(), 0);
        if (sixelDcsSetupArgs != null) {
            host.mIsFastPathDcs = true;
            host.ESC_DCS__SIXEL = true;
            host.ESC_DCS__CHECK_IF_SIXEL = false;
            host.mSixelCommandPartNum = 1;

            // Do not actually increase capacity yet, as it will be increased by `host.doDcs()` after
            // first command has been received, which is checked to see if its a `Raster Attributes`
            // command with image width and height to calculate expected capacity.
            host.mSixelArgsCapacity = TerminalEmulator.SIXEL_ARGS__INITIAL_CAPACITY;

            // Only `P2` (background select) is currently used. If it was not sent, keep the
            // background transparent like before. `P2=1` is transparent and `P2=0`/`2` is opaque.
            host.mScreen.sixelStart(100, 100, TerminalEmulator.isSixelBackgroundTransparent(sixelDcsSetupArgs[1]));
            host.clearTerminalControlArgs();
        }
    }

    public int[] getSixelDcsSetupArgs(String dcs, int index) {
        int[] args = {-1, -1, -1};

        if (dcs.isEmpty() || index < 0 || index >= dcs.length()) return null;
        if (dcs.charAt(index) == 'q') return args;

        char ch;

        int arg = 0; boolean incArg = false;
        while (index < dcs.length()) {
            ch = dcs.charAt(index);
            if (ch >= '0' && ch <= '9') {
                if (incArg) { arg++; incArg = false; }
                if (args[arg] < 0) args[arg] = 0;
                int digit = ch - '0';
                if (args[arg] > (Integer.MAX_VALUE - digit) / 10) return null;
                args[arg] = args[arg] * 10 + digit;
                index++;
            } else if (ch == ';') {
                index++;

                if (arg == 2) {
                    if (index < dcs.length()) {
                        if (dcs.charAt(index) == 'q') {
                            return args;
                        } else {
                            // Must be some other command, so no need to check again.
                            host.ESC_DCS__CHECK_IF_SIXEL = false;
                        }
                    }
                    break;
                }

                incArg = true;
            } else if (ch == 'q') {
                // If optional parameters `P1`, `P2` or `P3` are not all passed, or
                // a parameter did not end with a `;`, but is followed by `q`.
                return args;
            } else {
                break;
            }
        }

        return null;
    }

    public boolean processSixelDcs(String dcs) {
        int index = 0;

        char ch;
        int repeat = 1;
        int color;
        boolean isValidDcs = true;

        // FIXME: Use `StringUtils.truncateLogStringWithSnippet()` when its added for logging `dcs` input
        //  in errors as it may be truncated from end before index if error length is greater than
        //  `Logger.LOGGER_ENTRY_MAX_SAFE_PAYLOAD`.
        while (index < dcs.length()) {
            ch = dcs.charAt(index);

            if (
                // Sixel data characters in the range of `?` (0x3F) to `~` (0x7E).
                // - https://vt100.net/docs/vt3xx-gp/chapter14.html#S14.2.1
                (ch >= '?' && ch <= '~')
                // Graphics Carriage Return `$`.
                // - https://vt100.net/docs/vt3xx-gp/chapter14.html#S14.3.4
                || ch == '$'
                // Graphics New Line `-`.
                // - https://vt100.net/docs/vt3xx-gp/chapter14.html#S14.3.5
                || ch == '-'
            ) {
                host.mScreen.sixelReadData(ch, repeat);
                index++;
                repeat = 1;
            }
            // Color Introducer `#`
            // - https://vt100.net/docs/vt3xx-gp/chapter14.html#S14.3.3
            else if (ch == '#') {
                index++; // Consume '#'.

                color = 0;
                while (index < dcs.length()) {
                    ch = dcs.charAt(index);
                    if (ch >= '0' && ch <= '9') {
                        int digit = ch - '0';
                        if (color > (Integer.MAX_VALUE - digit) / 10) {
                            Logger.logError(host.mClient, TerminalEmulator.LOG_TAG, "The sixel color command Pc value overflow at index " + index + " of sixel input: " + dcs);
                            isValidDcs = false;
                            break;
                        }
                        color = color * 10 + digit;
                        index++;
                    } else {
                        break;
                    }
                }

                if (color > 255) {
                    Logger.logError(host.mClient, TerminalEmulator.LOG_TAG, "The sixel color command Pc value " + color + " is not between 0-255 at index " + index + " of sixel input: " + dcs);
                    isValidDcs = false;
                    break;
                }

                if (!isValidDcs) {
                    break;
                }

                // Basic Colors `# Pc`
                // - https://vt100.net/docs/vt3xx-gp/chapter14.html#S14.3.3.1
                if (index == dcs.length() || dcs.charAt(index) != ';') {
                    host.mScreen.sixelSetColor(color);
                }
                // HLS or RGB Colors `# Pc; Pu; Px; Py; Pz`
                // - https://vt100.net/docs/vt3xx-gp/chapter14.html#S14.3.3.2
                else if (dcs.charAt(index) == ';') {
                    index++; // Consume ';'.

                    int[] args = {0, 0, 0, 0};
                    int arg = 0; boolean incArg = false;
                    while (index < dcs.length()) {
                        ch = dcs.charAt(index);
                        if (ch >= '0' && ch <= '9') {
                            if (incArg) { arg++; incArg = false; }
                            int digit = ch - '0';
                            if (args[arg] > (Integer.MAX_VALUE - digit) / 10) {
                                String argName = "";
                                switch (arg) { case 0: argName = "Pu"; break; case 1: argName = "pX"; break; case 2: argName = "pY"; break; case 3: argName = "pZ"; break; }
                                Logger.logError(host.mClient, TerminalEmulator.LOG_TAG, "The sixel non-basic color command " + argName + " value overflow at index " + index + " of sixel input: " + dcs);
                                isValidDcs = false;
                                break;
                            }
                            args[arg] = args[arg] * 10 + digit;
                        } else if (ch == ';') {
                            if (arg == 3) { // Pz must not end with a ';'.
                                Logger.logError(host.mClient, TerminalEmulator.LOG_TAG, "The sixel non-basic color command Pz value " + args[3] + " must not end with a semicolon ';' at index " + index + " of sixel input: " + dcs);
                                isValidDcs = false;
                                break;
                            }

                            incArg = true;
                        } else {
                            break;
                        }
                        index++;
                    }

                    if (!isValidDcs) {
                        break;
                    }

                    for (int i = 0; i < args.length; i++) {
                        if (i == 0) { // Pu must equal 1 or 2.
                            if ((args[i] != 1 && args[i] != 2)) {
                                Logger.logError(host.mClient, TerminalEmulator.LOG_TAG, "The sixel non-basic color command Pu value " + args[i] + " is not 1 or 2 at index " + index + " of sixel input: " + dcs);
                                isValidDcs = false;
                                break;
                            }
                        } else {
                            int limit = 100;
                            if (args[0] == 1 && i == 1) limit = 360;
                            if (args[i] < 0 || args[i] > limit) {
                                String argName = "";
                                switch (i) { case 1: argName = "pX"; break; case 2: argName = "pY"; break; case 3: argName = "pZ"; break; }
                                Logger.logError(host.mClient, TerminalEmulator.LOG_TAG, "The sixel non-basic color command " + argName + " value " + args[i] + " is not between 0-" + limit + " at index " + index + " of sixel input: " + dcs);
                                isValidDcs = false;
                                break;
                            }
                        }
                    }

                    if (isValidDcs && arg == 3) { // If complete spec is received and is valid.
                        if (args[0] == 2) {
                            host.mScreen.sixelSetRGBColor(color, args[1], args[2], args[3]);
                        } else if (args[0] == 1) {
                            host.mScreen.sixelSetHLSColor(color, args[1], args[2], args[3]);
                        }
                    } else {
                        if (isValidDcs)
                            Logger.logError(host.mClient, TerminalEmulator.LOG_TAG, "The sixel non-basic color command expected 4 arguments at index " + index + " of sixel input: " + dcs);
                        isValidDcs = false;
                        break;
                    }
                }
            }
            // Graphics Repeat Introducer `! Pn character`.
            // - https://vt100.net/docs/vt3xx-gp/chapter14.html#S14.3.1
            else if (ch == '!') {
                index++; // Consume '!'.

                repeat = 0;
                while (index < dcs.length()) {
                    ch = dcs.charAt(index);
                    if (ch >= '0' && ch <= '9') {
                        int digit = ch - '0';
                        if (repeat > (Integer.MAX_VALUE - digit) / 10) {
                            Logger.logError(host.mClient, TerminalEmulator.LOG_TAG, "The sixel repeat command Pn value overflow at index " + index + " of sixel input: " + dcs);
                            isValidDcs = false;
                            break;
                        }
                        repeat = repeat * 10 + digit;
                        index++;
                    } else {
                        break;
                    }
                }

                if (repeat > TerminalSixel.SIXEL__MAX_REPEAT) {
                    Logger.logError(host.mClient, TerminalEmulator.LOG_TAG, "The sixel repeat command Pn value " + repeat + " is greater than max repeat value " +
                        TerminalSixel.SIXEL__MAX_REPEAT + " at index " + index + " of sixel input: " + dcs);
                    host.mScreen.sixelIgnore();
                    break;
                }

                if (!isValidDcs) {
                    break;
                }
            }
            // Raster Attributes `" Pan; Pad; Ph; Pv`
            // - https://vt100.net/docs/vt3xx-gp/chapter14.html#S14.3.2
            else if (ch == '"') {
                index++; // Consume '"'.

                int[] args = {0, 0, 0, 0};
                int arg = 0; boolean incArg = false;
                while (index < dcs.length()) {
                    ch = dcs.charAt(index);
                    if (ch >= '0' && ch <= '9') {
                        if (incArg) { arg++; incArg = false; }
                        int digit = ch - '0';
                        if (args[arg] > (Integer.MAX_VALUE - digit) / 10) {
                            String argName = "";
                            switch (arg) { case 0: argName = "Pan"; break; case 1: argName = "Pad"; break; case 2: argName = "pH"; break; case 3: argName = "pV"; break; }
                            Logger.logError(host.mClient, TerminalEmulator.LOG_TAG, "The sixel raster command " + argName + " value overflow at index " + index + " of sixel input: " + dcs);
                            isValidDcs = false;
                            break;
                        }
                        args[arg] = args[arg] * 10 + digit;
                    } else if (ch == ';') {
                        if (arg == 3) { // Pv must not end with a ';'.
                            Logger.logError(host.mClient, TerminalEmulator.LOG_TAG, "The sixel raster command Pv value " + args[3] + " must not end with a semicolon ';' at index " + index + " of sixel input: " + dcs);
                            isValidDcs = false;
                            break;
                        }
                        incArg = true;
                    } else {
                        break;
                    }
                    index++;
                }

                if (isValidDcs && arg == 3) { // If complete spec is received and is valid.
                    // Raster pixel aspect ratio is not supported currently.
                    // Raster "rough" horizontal and vertical size of image may be sent at start of
                    // sixel data string, like done by `img2sixel`, so increase sixel commands args
                    // buffer capacity (`host.mTerminalControlArgs`) and resize sixel bitmap in
                    // `TerminalSixel` at start, instead of having to keep resizing buffer/bitmap
                    // as more sixel data is received, which has a performance hit due to
                    // memory reallocations and copying.
                    int sixelWidth = args[2]; // `Ph`
                    int sixelHeight = args[3]; // `Pv`
                    if (sixelWidth > 0 && sixelHeight > 0) {
                        // 2% extra for sixel commands/parameters in addition to image data.
                        long sixelArgsExpectedLength = (long) (((double) sixelWidth * sixelHeight) * 1.02);
                        // If sixel commands are too long, they are divided into parts, and if a
                        // new command starts near `host.mTerminalControlArgsMaxLength / 2`, it could
                        // contain image data for 1 pixel line of image width, so add that.
                        long sixelArgsPartsExpectedLength = (long) ((((double) host.mTerminalControlArgsMaxLength / 2) + sixelWidth) * 1.02);
                        int sixelArgsExpectedCapacity = (int) Math.min(Integer.MAX_VALUE, Math.min(sixelArgsPartsExpectedLength, sixelArgsExpectedLength));
                        if (sixelArgsExpectedCapacity > TerminalEmulator.SIXEL_ARGS__INITIAL_CAPACITY) {
                            host.mSixelArgsCapacity = sixelArgsExpectedCapacity;
                        }

                        host.mScreen.sixelResize(sixelWidth, sixelHeight);
                    }
                } else {
                    if (isValidDcs)
                        Logger.logError(host.mClient, TerminalEmulator.LOG_TAG, "The sixel raster command expected 4 arguments at index " + index + " of sixel input: " + dcs);
                    isValidDcs = false;
                    break;
                }
            }
            else if (ch == ' ' || ch == '\t' || ch == '\n' || ch == '\f' || ch == '\r') {
                index++;
            } else {
                // Invalid character.
                Logger.logError(host.mClient, TerminalEmulator.LOG_TAG, "Invalid character '" + ch + "' (" + (byte) ch + ") at index " + index + " of sixel input: " + dcs);
                isValidDcs = false;
                break;
            }
        }
        
        return isValidDcs;
    }

}