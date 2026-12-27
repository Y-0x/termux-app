package com.termux.terminal.control;

import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Objects;
import java.util.Stack;

import com.termux.terminal.TerminalEmulator;
/** Extracted terminal feature: protocol.apc. */
public final class ApcHandler {

    static final String LOG_TAG = "TerminalApc";
    static final String CAP_TAG = "protocol.apc";
    private final TerminalEmulator host;

    public ApcHandler(TerminalEmulator host) { this.host = host; }


    public void receiveApc(final int b) {
        switch (b) {
            case 27: // Escape.
                host.continueSequence(TerminalEmulator.ESC_APC__ESC);
                break;
            default:
                if (!host.collectTerminalControlArgs(b)) return;
        }
    }

    public void receiveApcEsc(final int b) {
        switch (b) {
            case '\\':
                //host.doApc();
                //host.clearApcTypeVariables();
                break;
            default:
                // The TerminalEmulator.ESC character was not followed by a \, so insert the TerminalEmulator.ESC and
                // the current character in arg buffer.
                if (!host.collectTerminalControlArgs(27)) return;
                if (!host.collectTerminalControlArgs(b)) return;
                host.continueSequence(TerminalEmulator.ESC_APC);
                break;
        }
    }

    public void clearApcTypeVariables() {}

    public void doApc() {}

}