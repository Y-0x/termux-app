package com.termux.terminal.attributes;

import com.termux.terminal.TextStyle;

/** Formats the SGR state used by DECRQSS and color reporting. */
public final class SgrState {

    private SgrState() {}

    public static String currentSgrParameters(int effect, int foreColor, int backColor,
                                              int underlineColor, int underlineStyle) {
        StringBuilder sgr = new StringBuilder("0");
        if ((effect & TextStyle.CHARACTER_ATTRIBUTE_BOLD) != 0) sgr.append(";1");
        if ((effect & TextStyle.CHARACTER_ATTRIBUTE_DIM) != 0) sgr.append(";2");
        if ((effect & TextStyle.CHARACTER_ATTRIBUTE_ITALIC) != 0) sgr.append(";3");
        if ((effect & TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE) != 0) {
            sgr.append(";4");
            if (underlineStyle > 1) sgr.append(':').append(underlineStyle);
        }
        if ((effect & TextStyle.CHARACTER_ATTRIBUTE_BLINK) != 0) sgr.append(";5");
        if ((effect & TextStyle.CHARACTER_ATTRIBUTE_INVERSE) != 0) sgr.append(";7");
        if ((effect & TextStyle.CHARACTER_ATTRIBUTE_INVISIBLE) != 0) sgr.append(";8");
        if ((effect & TextStyle.CHARACTER_ATTRIBUTE_STRIKETHROUGH) != 0) sgr.append(";9");
        appendSgrColor(sgr, foreColor, 30, 90, 38);
        appendSgrColor(sgr, backColor, 40, 100, 48);
        appendSgrUnderlineColor(sgr, underlineColor);
        return sgr.toString();
    }

    private static void appendSgrUnderlineColor(StringBuilder sgr, int color) {
        if (color == TextStyle.COLOR_INDEX_FOREGROUND) return;
        if ((color & 0xff000000) == 0xff000000) {
            sgr.append(";58;2;").append((color >> 16) & 0xff)
                .append(';').append((color >> 8) & 0xff).append(';').append(color & 0xff);
        } else if (color >= 0 && color < 256) {
            sgr.append(";58;5;").append(color);
        }
    }

    private static void appendSgrColor(StringBuilder sgr, int color, int normalBase, int brightBase, int extendedCode) {
        if ((color & 0xff000000) == 0xff000000) {
            sgr.append(';').append(extendedCode).append(";2;").append((color >> 16) & 0xff)
                .append(';').append((color >> 8) & 0xff).append(';').append(color & 0xff);
        } else if (color < 8) {
            sgr.append(';').append(normalBase + color);
        } else if (color < 16) {
            sgr.append(';').append(brightBase + color - 8);
        } else if (color < 256) {
            sgr.append(';').append(extendedCode).append(";5;").append(color);
        }
        // The default colors are not reported.
    }
}
