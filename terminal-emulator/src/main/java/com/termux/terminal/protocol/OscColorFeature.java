package com.termux.terminal.protocol;

import com.termux.terminal.TerminalColors;
import com.termux.terminal.TerminalOutput;

import java.util.Locale;

/** Handles OSC 4 and OSC 5 palette queries and updates. */
public final class OscColorFeature {

    public static final String LOG_TAG = "TerminalOscColors";
    public static final String CAP_TAG = "protocol.osc.colors";
    public static final int SPECIAL_COLOR_OFFSET = 256;

    public interface ErrorSink {
        void onUnknownColorSequence();
    }




    public void changeColors(int oscNumber, String textParameter, String terminator,
                             TerminalColors colors, TerminalOutput session, ErrorSink errorSink) {
        String[] parts = textParameter.split(";", -1);
        for (int i = 0; i + 1 < parts.length; i += 2) {
            int number;
            try {
                number = Integer.parseInt(parts[i]);
            } catch (NumberFormatException e) {
                errorSink.onUnknownColorSequence();
                return;
            }
            // Number of the special color, or -1 for an indexed color.
            int special = oscNumber == 5 ? number : (number >= SPECIAL_COLOR_OFFSET ? number - SPECIAL_COLOR_OFFSET : -1);
            boolean valid = special >= 0 ? special < TerminalColors.NUM_SPECIAL_COLORS : (number >= 0 && number < SPECIAL_COLOR_OFFSET);
            if (!valid) {
                errorSink.onUnknownColorSequence();
                return;
            }
            String spec = parts[i + 1];
            if ("?".equals(spec)) {
                int rgb = special >= 0 ? colors.getSpecialColor(special) : colors.mCurrentColors[number];
                session.write("\033]" + oscNumber + ";" + number + ";" + formatColorReport(rgb) + terminator);
            } else if (special >= 0) {
                colors.tryParseSpecialColor(special, spec);
            } else {
                colors.tryParseColor(number, spec);
                session.onColorsChanged();
            }
        }
    }

    /** Format a color as the 16 bit per channel text used in xterm color reports. */
    public static String formatColorReport(int rgb) {
        int r = (65535 * ((rgb >> 16) & 0xFF)) / 255;
        int g = (65535 * ((rgb >> 8) & 0xFF)) / 255;
        int b = (65535 * (rgb & 0xFF)) / 255;
        return String.format(Locale.US, "rgb:%04x/%04x/%04x", r, g, b);
    }
}
