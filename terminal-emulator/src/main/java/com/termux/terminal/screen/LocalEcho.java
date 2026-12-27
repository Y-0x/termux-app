package com.termux.terminal.screen;

import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Objects;
import java.util.Stack;
import com.termux.terminal.TerminalEmulator;

/** Handles local echo of input text. */
public final class LocalEcho {

    static final String LOG_TAG = "TerminalLocalEcho";
    static final String CAP_TAG = "screen.local-echo";
    private final TerminalEmulator host;

    public LocalEcho(TerminalEmulator host) { this.host = host; }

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
}
