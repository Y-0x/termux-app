package com.termux.terminal.control;

import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Objects;
import java.util.Stack;
import com.termux.terminal.control.OscColorHandler;

import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TextStyle;
import com.termux.terminal.Logger;
import com.termux.terminal.graphics.ITermImage;
import com.termux.terminal.graphics.TerminalBitmap;
/** Extracted terminal feature: protocol.osc. */
public final class OscHandler {

    static final String LOG_TAG = "TerminalOsc";
    static final String CAP_TAG = "protocol.osc";
    private final TerminalEmulator host;

    public OscHandler(TerminalEmulator host) { this.host = host; }


    public void receiveOsc(final int b) {
        switch (b) {
            case 7: // Bell.
                host.doOsc("\007");
                host.clearOscTypeVariables();
                break;
            case 27: // Escape.
                host.continueSequence(TerminalEmulator.ESC_OSC__ESC);
                break;
            default:
                if (!host.collectTerminalControlArgs(b)) return;
                if (host.mOscType == -1) {
                    host.setOscTypeVariables();
                }
                break;
        }
    }

    public void receiveOscEsc(final int b) {
        switch (b) {
            case '\\':
                host.doOsc("\033\\");
                host.clearOscTypeVariables();
                break;
            default:
                // The TerminalEmulator.ESC character was not followed by a \, so insert the TerminalEmulator.ESC and
                // the current character in arg buffer.
                if (!host.collectTerminalControlArgs(27)) return;
                if (!host.collectTerminalControlArgs(b)) return;
                host.continueSequence(TerminalEmulator.ESC_OSC);
                break;
        }
    }

    public void setOscTypeVariables() {
        if (host.mOscType >= 0) return;
        if (host.mTerminalControlArgs.indexOf(":") < 0) return;

        int value = -1;
        int argsLength = host.mTerminalControlArgs.length();

        // Extract initial $value from initial "$value;..." string.
        for (int i = 0; i < argsLength; i++) {
            char b = host.mTerminalControlArgs.charAt(i);
            if (b == ';') {
                host.mOscType = value;
                break;
            } else if (b >= '0' && b <= '9') {
                value = ((value < 0) ? 0 : value * 10) + (b - '0');
            } else {
                host.mOscType = -2; // Unknown sequence.
                return;
            }
        }

        if (host.mOscType >= 0) {
            Integer terminalControlArgsCapacity = null;
            Integer terminalControlArgsMaxLength = null;
            switch (host.mOscType) {
                case 52:
                    // Android has a `~100KB` limit for sharing/sending `UTF-16` encoded `String`
                    // with binder tranasactions, including clipboard, otherwise can result in a
                    // `TransactionTooLargeException`.
                    // - https://www.reddit.com/r/tasker/comments/prro8t/autoshare_crashed_when_i_pasted_the_file_path/
                    terminalControlArgsMaxLength = (100 * 1024)  +
                        /* `52;Pc;` */ 10;
                    break;
                case 1337: // iTerm image command sends the base64 encoded image, do not run complex logic for each byte.
                    host.mIsFastPathOsc = true;
                    host.mIgnoreCrLfForOsc = true;
                    // Expect large amount of data for image bytes.
                    // `imgcat` utility splits image bytes into 200-byte chunks when sending with `FilePart=` commands.
                    // - https://github.com/gnachman/iTerm2-shell-integration/blob/d1d4012068c3c6761d5676c28ed73e0e2df2b715/utilities/imgcat#L89
                    // > Older versions of tmux have a limit of 256 bytes for the entire sequence.
                    // - https://iterm2.com/documentation-images.html
                    terminalControlArgsCapacity = 256;
                    terminalControlArgsMaxLength = TerminalBitmap.MAX_BITMAP_SIZE +
                        /* `1337;File=inline=1;size=209715200;name=xxxxxxxxxxxxxxxxxxxxxxxx;width=8192px;height=8192px;preserveAspectRatio=1:` */ 150;
                    break;
            }

            if (terminalControlArgsCapacity != null) {
                host.ensureTerminalControlArgsCapacity(terminalControlArgsCapacity);
            }

            if (terminalControlArgsMaxLength != null) {
                host.setTerminalControlArgsMaxLength(terminalControlArgsMaxLength);
            }
        }
    }

    public void clearOscTypeVariables() {
        host.mOscType = -1;
        host.mIsFastPathOsc = false;
        host.mIgnoreCrLfForOsc = false;
    }

    public void doOsc(String bellOrStringTerminator) {
        int value = -1;
        String textParameter = "";
        int argsLength = host.mTerminalControlArgs.length();

        // Extract initial $value from initial "$value;..." string.
        for (int i = 0; i < argsLength; i++) {
            char b = host.mTerminalControlArgs.charAt(i);
            if (b == ';') {
                // Do not make a copy of `host.mTerminalControlArgs` for lengthy commands.
                if (value != 1337) {
                    textParameter = host.mTerminalControlArgs.substring(i + 1);
                }
                break;
            } else if (b >= '0' && b <= '9') {
                value = ((value < 0) ? 0 : value * 10) + (b - '0');
            } else {
                host.unknownSequence(b);
                return;
            }
        }

        switch (value) {
            case 0: // Change icon name and window title to T.
            case 1: // Change icon name to T.
            case 2: // Change window title to T.
                host.setTitle(textParameter);
                break;
            case 4:
                // P s = 4 ; c ; spec → Change Color Number c to the color specified by spec. This can be a name or RGB
                // specification as per XParseColor. Any number of c name pairs may be given. The color numbers correspond
                // to the ANSI colors 0-7, their bright versions 8-15, and if supported, the remainder of the 88-color or
                // 256-color table.
                // If a "?" is given rather than a name or RGB specification, xterm replies with a control sequence of the
                // same form which can be used to set the corresponding color. Because more than one pair of color number
                // and specification can be given in one control sequence, xterm can make more than one reply.
                host.mOscColorFeature.changeColors(4, textParameter, bellOrStringTerminator, host.mColors, host.mSession, host.mOscColorErrorSink);
                break;
            case 5:
                // Ps = 5 ; c ; spec → Change Special Color Number c to the color specified by spec, the numbers are 0
                // for bold, 1 for underline, 2 for blink, 3 for reverse and 4 for italic. This is the same as OSC 4 with
                // the numbers 256 to 260, and the reply has the same form as the query.
                host.mOscColorFeature.changeColors(5, textParameter, bellOrStringTerminator, host.mColors, host.mSession, host.mOscColorErrorSink);
                break;
            case 10: // Set foreground color.
            case 11: // Set background color.
            case 12: // Set cursor color.
                int specialIndex = TextStyle.COLOR_INDEX_FOREGROUND + (value - 10);
                int lastSemiIndex = 0;
                for (int charIndex = 0; ; charIndex++) {
                    boolean endOfInput = charIndex == textParameter.length();
                    if (endOfInput || textParameter.charAt(charIndex) == ';') {
                        try {
                            String colorSpec = textParameter.substring(lastSemiIndex, charIndex);
                            if ("?".equals(colorSpec)) {
                                // Report current color in the same format xterm and gnome-terminal does.
                                int rgb = host.mColors.mCurrentColors[specialIndex];
                                int r = (65535 * ((rgb & 0x00FF0000) >> 16)) / 255;
                                int g = (65535 * ((rgb & 0x0000FF00) >> 8)) / 255;
                                int b = (65535 * ((rgb & 0x000000FF))) / 255;
                                host.mSession.write("\033]" + (10 + specialIndex - TextStyle.COLOR_INDEX_FOREGROUND) + ";rgb:" + String.format(Locale.US, "%04x", r) + "/" + String.format(Locale.US, "%04x", g) + "/"
                                    + String.format(Locale.US, "%04x", b) + bellOrStringTerminator);
                            } else {
                                host.mColors.tryParseColor(specialIndex, colorSpec);
                                host.mSession.onColorsChanged();
                            }
                            specialIndex++;
                            if (endOfInput || (specialIndex > TextStyle.COLOR_INDEX_CURSOR) || ++charIndex >= textParameter.length())
                                break;
                            lastSemiIndex = charIndex;
                        } catch (NumberFormatException e) {
                            // Ignore.
                        }
                    }
                }
                break;
            case 52: // Manipulate Selection Data. Skip the optional first selection parameter(s).
                int startIndex = textParameter.indexOf(";") + 1;
                try {
                    String clipboardText = new String(Base64.decode(textParameter.substring(startIndex), Base64.DEFAULT), StandardCharsets.UTF_8);
                    host.mSession.onCopyTextToClipboard(clipboardText);
                } catch (Exception e) {
                    Logger.logError(host.mClient, TerminalEmulator.LOG_TAG, "OSC Manipulate selection, invalid string '" + textParameter + "'");
                }
                break;
            case 105:
                // "105;$c" → Reset Special Color Number $c, the numbers are the ones of OSC 5. Without a number all the
                // special colors are reset.
                if (textParameter.isEmpty()) {
                    host.mColors.resetSpecialColors();
                } else {
                    for (String number : textParameter.split(";")) {
                        try {
                            host.mColors.resetSpecialColor(Integer.parseInt(number));
                        } catch (NumberFormatException e) {
                            // Ignore.
                        }
                    }
                }
                break;
            case 104:
                // "104;$c" → Reset Color Number $c. It is reset to the color specified by the corresponding X
                // resource. Any number of c parameters may be given. These parameters correspond to the ANSI colors 0-7,
                // their bright versions 8-15, and if supported, the remainder of the 88-color or 256-color table. If no
                // parameters are given, the entire table will be reset.
                if (textParameter.isEmpty()) {
                    host.mColors.reset();
                    host.mSession.onColorsChanged();
                } else {
                    int lastIndex = 0;
                    for (int charIndex = 0; ; charIndex++) {
                        boolean endOfInput = charIndex == textParameter.length();
                        if (endOfInput || textParameter.charAt(charIndex) == ';') {
                            try {
                                int colorToReset = Integer.parseInt(textParameter.substring(lastIndex, charIndex));
                                if (colorToReset >= 0 && colorToReset < OscColorHandler.SPECIAL_COLOR_OFFSET) {
                                    host.mColors.reset(colorToReset);
                                    host.mSession.onColorsChanged();
                                } else {
                                    host.mColors.resetSpecialColor(colorToReset - OscColorHandler.SPECIAL_COLOR_OFFSET);
                                }
                                if (endOfInput) break;
                                charIndex++;
                                lastIndex = charIndex;
                            } catch (NumberFormatException e) {
                                // Ignore.
                            }
                        }
                    }
                }
                break;
            case 110: // Reset foreground color.
            case 111: // Reset background color.
            case 112: // Reset cursor color.
                host.mColors.reset(TextStyle.COLOR_INDEX_FOREGROUND + (value - 110));
                host.mSession.onColorsChanged();
                break;
            case 119: // Reset highlight color.
                break;
            case 1337: // iTerm image
                // - https://iterm2.com/documentation-images.html
                // - https://iterm2.com/documentation-escape-codes.html
                String controlCommandPrefix = host.mTerminalControlArgs.substring(5, Math.min(19, argsLength));

                if (controlCommandPrefix.startsWith("File=") ||
                    controlCommandPrefix.startsWith("MultipartFile=") ||
                    controlCommandPrefix.startsWith("FilePart=") ||
                    controlCommandPrefix.equals("FileEnd")) {

                    ITermImage iTermImage = null;
                    boolean oscArgsCleared = false;
                    int index;
                    // `File = [optional arguments] : base-64 encoded file contents ^G`
                    if (controlCommandPrefix.startsWith("File=")) {
                        if (host.mITermImage != null) {
                            Logger.logWarn(host.mClient, TerminalEmulator.LOG_TAG, "A new iTerm 'File' command received while already processing a 'MultipartFile' command");
                            host.mITermImage = null; // Unset old image.
                        }

                        iTermImage = new ITermImage(host.mClient, /* multiPart */ false);
                        if ((index = iTermImage.readArguments(host, host.mTerminalControlArgs, /* `1337;File=` */ 10)) < 10 ||
                            !iTermImage.readImage(host.mTerminalControlArgs, index)) {
                            iTermImage = null;
                        } else {
                            // Free image data from memory held in osc command arguments as it is no longer needed.
                            host.clearTerminalControlArgs();
                            oscArgsCleared = true;
                            if (!iTermImage.decodeImage()) {
                                iTermImage = null;
                            }
                        }
                    }
                    // `MultipartFile = [optional arguments] ^G`
                    else if (controlCommandPrefix.startsWith("MultipartFile=")) {
                        if (host.mITermImage != null) {
                            Logger.logWarn(host.mClient, TerminalEmulator.LOG_TAG, "A new iTerm 'MultipartFile' command received while already processing a 'MultipartFile' command");
                            host.mITermImage = null; // Unset old image.
                        }

                        iTermImage = new ITermImage(host.mClient, /* multiPart */ true);
                        if (iTermImage.readArguments(host, host.mTerminalControlArgs, /* `1337;MultipartFile=` */ 19) < 19) {
                            iTermImage = null;
                        } else {
                            host.mITermImage = iTermImage;
                        }
                    }
                    // `FilePart = base64 encoded file contents ^G`
                    else if (controlCommandPrefix.startsWith("FilePart=")) {
                        if (host.mITermImage == null) {
                            Logger.logError(host.mClient, TerminalEmulator.LOG_TAG, "An iTerm 'FilePart' command received without a 'MultipartFile' command preceding it");
                            return;
                        }

                        if (!host.mITermImage.readImage(host.mTerminalControlArgs, /* `1337;FilePart=` */ 14)) {
                            host.mITermImage = null;
                        }
                    }
                    // `FileEnd ^G`
                    else if (controlCommandPrefix.equals("FileEnd")) {
                        if (host.mITermImage == null) {
                            Logger.logError(host.mClient, TerminalEmulator.LOG_TAG, "An iTerm 'FileEnd' command received without a 'MultipartFile' command preceding it");
                            return;
                        }

                        iTermImage = host.mITermImage;
                        host.mITermImage = null; // Free global reference so that memory is freed at end function.
                        if (
                            !iTermImage.setMultiPartImageRead() ||
                            !iTermImage.decodeImage()) {
                            iTermImage = null;
                        }
                    }

                    // Free image data from memory held in osc command arguments as it is no longer needed.
                    if (!oscArgsCleared)
                        host.clearTerminalControlArgs();

                    if (iTermImage != null && iTermImage.isImageDecoded()) {
                        // Display image as inline in Terminal.
                        if (iTermImage.isInline()) {
                            int[] cursorDelta = host.mScreen.addTerminalBitmapForImage(iTermImage.getDecodedImage(),
                                host.mCursorCol, host.mCursorRow, host.mCellWidthPixels, host.mCellHeightPixels,
                                iTermImage.getWidth(), iTermImage.getHeight(),
                                iTermImage.shouldPreserveAspectRatio());

                            int col = cursorDelta[1] + host.mCursorCol;
                            if (col < host.mColumns - 1) {
                                cursorDelta[0] -= 1;
                            } else {
                                col = 0;
                            }
                            for (; cursorDelta[0] > 0; cursorDelta[0]--) {
                                host.doLinefeed();
                            }
                            host.mCursorCol = col;
                        }
                        // Saving files in downloads folder is not supported currently.
                        else {}
                    }
                    break;
                } else if (controlCommandPrefix.startsWith("ReportCellSize")) {
                    host.mSession.write(String.format(Locale.ENGLISH, "\0331337;ReportCellSize=%d;%d\007", host.mCellHeightPixels, host.mCellWidthPixels));
                }

                // Free image from memory for any non `MultipartFile=` related commands.
                host.mITermImage = null;
            default:
                host.unknownParameter(value);
                break;
        }

        // Free image from memory if an incomplete `MultipartFile` command was received without a `FileEnd`.
        // The `host.mITermImage` cannot set to `null` in `host.clearOscTypeVariables()` as sequential
        // OSC commands will be received for `MultipartFile` commands, and the variable is required
        // to be set until the final `FileEnd` command is received.
        if (host.mITermImage != null && value != 1337) {
            host.mITermImage = null;
        }

        host.finishSequence();
    }

}