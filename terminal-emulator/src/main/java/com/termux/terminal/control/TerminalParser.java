package com.termux.terminal.control;

import com.termux.terminal.TerminalEmulator;

/** Decodes terminal byte input into Unicode code points before the escape parser. */
public final class TerminalParser {

    public static final String LOG_TAG = "TerminalParser";

    public interface CodePointSink {
        void processCodePoint(int codePoint);
        void emitCodePoint(int codePoint);
    }

    private final CodePointSink sink;
    private byte mUtf8ToFollow;
    private byte mUtf8Index;
    private final byte[] mUtf8InputBuffer = new byte[4];

    public TerminalParser(CodePointSink sink) {
        this.sink = sink;
    }

    public void append(byte[] buffer, int length) {
        for (int i = 0; i < length; i++) {
            processByte(buffer[i]);
        }
    }

    public void reset() {
        mUtf8ToFollow = 0;
        mUtf8Index = 0;
    }

    private void processByte(byte byteToProcess) {
        if (mUtf8ToFollow > 0) {
            if ((byteToProcess & 0b11000000) == 0b10000000) {
                // 10xxxxxx, a continuation byte.
                mUtf8InputBuffer[mUtf8Index++] = byteToProcess;
                if (--mUtf8ToFollow == 0) {
                    byte firstByteMask = (byte) (mUtf8Index == 2 ? 0b00011111 : (mUtf8Index == 3 ? 0b00001111 : 0b00000111));
                    int codePoint = (mUtf8InputBuffer[0] & firstByteMask);
                    for (int i = 1; i < mUtf8Index; i++)
                        codePoint = ((codePoint << 6) | (mUtf8InputBuffer[i] & 0b00111111));
                    if (((codePoint <= 0b1111111) && mUtf8Index > 1) || (codePoint < 0b11111111111 && mUtf8Index > 2)
                        || (codePoint < 0b1111111111111111 && mUtf8Index > 3)) {
                        // Overlong encoding.
                        codePoint = TerminalEmulator.UNICODE_REPLACEMENT_CHAR;
                    }

                    mUtf8Index = mUtf8ToFollow = 0;

                    if (codePoint >= 0x80 && codePoint <= 0x9F) {
                        // Sequence decoded to a C1 control character which we ignore. They are
                        // not used nowadays and increases the risk of messing up the terminal state
                        // on binary input. XTerm does not allow them in utf-8:
                        // "It is not possible to use a C1 control obtained from decoding the
                        // UTF-8 text" - http://invisible-island.net/xterm/ctlseqs/ctlseqs.html
                    } else {
                        switch (Character.getType(codePoint)) {
                            case Character.UNASSIGNED:
                            case Character.SURROGATE:
                                codePoint = TerminalEmulator.UNICODE_REPLACEMENT_CHAR;
                        }
                        sink.processCodePoint(codePoint);
                    }
                }
            } else {
                // Not a UTF-8 continuation byte so replace the entire sequence up to now with the replacement char:
                mUtf8Index = mUtf8ToFollow = 0;
                sink.emitCodePoint(TerminalEmulator.UNICODE_REPLACEMENT_CHAR);
                // The Unicode Standard Version 6.2 – Core Specification:
                // "If the converter encounters an ill-formed UTF-8 code unit sequence which starts with a valid first
                // byte, but which does not continue with valid successor bytes, it must not consume the
                // successor bytes as part of the ill-formed subsequence whenever those successor bytes themselves
                // constitute part of a well-formed UTF-8 code unit subsequence."
                processByte(byteToProcess);
            }
        } else {
            if ((byteToProcess & 0b10000000) == 0) { // The leading bit is not set so it is a 7-bit ASCII character.
                sink.processCodePoint(byteToProcess);
                return;
            } else if ((byteToProcess & 0b11100000) == 0b11000000) { // 110xxxxx, a two-byte sequence.
                mUtf8ToFollow = 1;
            } else if ((byteToProcess & 0b11110000) == 0b11100000) { // 1110xxxx, a three-byte sequence.
                mUtf8ToFollow = 2;
            } else if ((byteToProcess & 0b11111000) == 0b11110000) { // 11110xxx, a four-byte sequence.
                mUtf8ToFollow = 3;
            } else {
                // Not a valid UTF-8 sequence start, signal invalid data:
                sink.processCodePoint(TerminalEmulator.UNICODE_REPLACEMENT_CHAR);
                return;
            }
            mUtf8InputBuffer[mUtf8Index++] = byteToProcess;
        }
    }
}
