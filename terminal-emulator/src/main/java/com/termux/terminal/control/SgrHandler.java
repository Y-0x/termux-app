package com.termux.terminal.control;

import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Objects;
import java.util.Stack;
import com.termux.terminal.control.SgrState;

import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TextStyle;
import com.termux.terminal.Logger;
/** Extracted terminal feature: attributes.sgr. */
public final class SgrHandler {

    static final String LOG_TAG = "TerminalSgr";
    static final String CAP_TAG = "attributes.sgr";
    private final TerminalEmulator host;

    public SgrHandler(TerminalEmulator host) { this.host = host; }


    public String currentSgrParameters() {
        return SgrState.currentSgrParameters(host.mEffect, host.mForeColor, host.mBackColor, host.mUnderlineColor, host.mUnderlineStyle);
    }

    public void selectGraphicRendition() {
        if (host.mArgIndex >= host.mArgs.length) host.mArgIndex = host.mArgs.length - 1;
        for (int i = 0; i <= host.mArgIndex; i++) {
            // Skip leading sub parameters:
            if ((host.mArgsSubParamsBitSet & (1 << i)) != 0) {
                continue;
            }

            int code = host.getArg(i, 0, false);
            if (code < 0) {
                if (host.mArgIndex > 0) {
                    continue;
                } else {
                    code = 0;
                }
            }
            if (code == 0) { // reset
                host.mForeColor = TextStyle.COLOR_INDEX_FOREGROUND;
                host.mBackColor = TextStyle.COLOR_INDEX_BACKGROUND;
                host.mUnderlineColor = TextStyle.COLOR_INDEX_FOREGROUND;
                host.mUnderlineStyle = 0;
                host.mEffect = 0;
            } else if (code == 1) {
                host.mEffect |= TextStyle.CHARACTER_ATTRIBUTE_BOLD;
            } else if (code == 2) {
                host.mEffect |= TextStyle.CHARACTER_ATTRIBUTE_DIM;
            } else if (code == 3) {
                host.mEffect |= TextStyle.CHARACTER_ATTRIBUTE_ITALIC;
            } else if (code == 4) {
                if (i + 1 <= host.mArgIndex && ((host.mArgsSubParamsBitSet & (1 << (i + 1))) != 0)) {
                    // Sub parameter, see https://sw.kovidgoyal.net/kitty/underlines/
                    i++;
                    if (host.mArgs[i] == 0) {
                        // No underline.
                        host.mEffect &= ~TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE;
                        host.mUnderlineStyle = 0;
                    } else {
                        // Different variations of underlines: https://sw.kovidgoyal.net/kitty/underlines/
                        host.mEffect |= TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE;
                        host.mUnderlineStyle = (host.mArgs[i] >= 1 && host.mArgs[i] <= 5) ? host.mArgs[i] : 1;
                    }
                } else {
                    host.mEffect |= TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE;
                    host.mUnderlineStyle = 1;
                }
            } else if (code == 5) {
                host.mEffect |= TextStyle.CHARACTER_ATTRIBUTE_BLINK;
            } else if (code == 7) {
                host.mEffect |= TextStyle.CHARACTER_ATTRIBUTE_INVERSE;
            } else if (code == 8) {
                host.mEffect |= TextStyle.CHARACTER_ATTRIBUTE_INVISIBLE;
            } else if (code == 9) {
                host.mEffect |= TextStyle.CHARACTER_ATTRIBUTE_STRIKETHROUGH;
            } else if (code == 10) {
                // Exit alt charset (TERM=linux) - ignore.
            } else if (code == 11) {
                // Enter alt charset (TERM=linux) - ignore.
            } else if (code == 22) { // Normal color or intensity, neither bright, bold nor faint.
                host.mEffect &= ~(TextStyle.CHARACTER_ATTRIBUTE_BOLD | TextStyle.CHARACTER_ATTRIBUTE_DIM);
            } else if (code == 23) { // not italic, but rarely used as such; clears standout with TERM=screen
                host.mEffect &= ~TextStyle.CHARACTER_ATTRIBUTE_ITALIC;
            } else if (code == 24) { // underline: none
                host.mEffect &= ~TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE;
                host.mUnderlineStyle = 0;
            } else if (code == 25) { // blink: none
                host.mEffect &= ~TextStyle.CHARACTER_ATTRIBUTE_BLINK;
            } else if (code == 27) { // image: positive
                host.mEffect &= ~TextStyle.CHARACTER_ATTRIBUTE_INVERSE;
            } else if (code == 28) {
                host.mEffect &= ~TextStyle.CHARACTER_ATTRIBUTE_INVISIBLE;
            } else if (code == 29) {
                host.mEffect &= ~TextStyle.CHARACTER_ATTRIBUTE_STRIKETHROUGH;
            } else if (code >= 30 && code <= 37) {
                host.mForeColor = code - 30;
            } else if (code == 38 || code == 48 || code == 58) {
                // Extended set foreground(38)/background(48)/underline(58) color.
                // This is followed by either "2;$R;$G;$B" to set a 24-bit color or
                // "5;$INDEX" to set an indexed color.
                if (i + 2 > host.mArgIndex) continue;
                int firstArg = host.mArgs[i + 1];
                if (firstArg == 2) {
                    if (i + 4 > host.mArgIndex) {
                        Logger.logWarn(host.mClient, TerminalEmulator.LOG_TAG, "Too few CSI" + code + ";2 RGB arguments");
                    } else {
                        int red = host.getArg(i + 2, 0, false);
                        int green = host.getArg(i + 3, 0, false);
                        int blue = host.getArg(i + 4, 0, false);

                        if (red < 0 || green < 0 || blue < 0 || red > 255 || green > 255 || blue > 255) {
                            host.finishSequenceAndLogError("Invalid RGB: " + red + "," + green + "," + blue);
                        } else {
                            int argbColor = 0xff_00_00_00 | (red << 16) | (green << 8) | blue;
                            switch (code) {
                                case 38: host.mForeColor = argbColor; break;
                                case 48: host.mBackColor = argbColor; break;
                                case 58: host.mUnderlineColor = argbColor; break;
                            }
                        }
                        i += 4; // "2;P_r;P_g;P_r"
                    }
                } else if (firstArg == 5) {
                    int color = host.getArg(i + 2, 0, false);
                    i += 2; // "5;P_s"
                    if (color >= 0 && color < TextStyle.NUM_INDEXED_COLORS) {
                        switch (code) {
                            case 38: host.mForeColor = color; break;
                            case 48: host.mBackColor = color; break;
                            case 58: host.mUnderlineColor = color; break;
                        }
                    } else {
                        if (TerminalEmulator.LOG_ESCAPE_SEQUENCES) Logger.logWarn(host.mClient, TerminalEmulator.LOG_TAG, "Invalid color index: " + color);
                    }
                } else {
                    host.finishSequenceAndLogError("Invalid ISO-8613-3 SGR first argument: " + firstArg);
                }
            } else if (code == 39) { // Set default foreground color.
                host.mForeColor = TextStyle.COLOR_INDEX_FOREGROUND;
            } else if (code >= 40 && code <= 47) { // Set background color.
                host.mBackColor = code - 40;
            } else if (code == 49) { // Set default background color.
                host.mBackColor = TextStyle.COLOR_INDEX_BACKGROUND;
            } else if (code == 59) { // Set default underline color.
                host.mUnderlineColor = TextStyle.COLOR_INDEX_FOREGROUND;
            } else if (code >= 90 && code <= 97) { // Bright foreground colors (aixterm codes).
                host.mForeColor = code - 90 + 8;
            } else if (code >= 100 && code <= 107) { // Bright background color (aixterm codes).
                host.mBackColor = code - 100 + 8;
            } else {
                if (TerminalEmulator.LOG_ESCAPE_SEQUENCES)
                    Logger.logWarn(host.mClient, TerminalEmulator.LOG_TAG, String.format("SGR unknown code %d", code));
            }
        }
    }

    public long getStyle() {
        return TextStyle.encode(host.mForeColor, host.mBackColor, host.mEffect);
    }

    public int currentUnderlineColor() {
        if ((host.mEffect & TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE) == 0 || host.mUnderlineColor == TextStyle.COLOR_INDEX_FOREGROUND) return 0;
        int color = (host.mUnderlineColor & 0xff000000) == 0xff000000 ? host.mUnderlineColor : host.mColors.mCurrentColors[host.mUnderlineColor];
        return color | 0xff000000;
    }

}