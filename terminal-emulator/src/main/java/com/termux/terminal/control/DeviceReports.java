package com.termux.terminal.control;

import com.termux.terminal.control.CapabilityDatabase;
import com.termux.terminal.Logger;
import com.termux.terminal.TerminalOutput;
import com.termux.terminal.TerminalSessionClient;

/** Formats fixed device reports and answers XTGETTCAP capability queries. */
public final class DeviceReports {

    public static final String LOG_TAG = "TerminalReports";
    public static final String CAP_TAG = "protocol.device-reports";

    /** The answer to DA1 and DECID. It lists the features of the conformance level in the same way as xterm. */
    public String primaryDeviceAttributes(int conformanceLevel) {
        switch (conformanceLevel) {
            case 61:
                return "\033[?1;2c";
            case 62:
                return "\033[?62;1;2;4;6;9;15;22;29c";
            case 63:
                return "\033[?63;1;2;4;6;9;15;22;29c";
            case 64:
                return "\033[?64;1;2;4;6;9;15;16;17;18;21;22;28;29c";
            default:
                return "\033[?65;1;2;4;6;9;15;16;17;18;21;22;28;29c";
        }
    }

    /** The answer to DA2. The first number is the terminal type of the conformance level, then the firmware and the keyboard. */
    public String secondaryDeviceAttributes(int conformanceLevel) {
        final int[] terminalTypes = {0, 1, 24, 41, 64};
        return "\033[>" + terminalTypes[conformanceLevel - 61] + ";320;0c";
    }

    /** Handles DCS +q requests against the registered capability database. */
    public void handleTermcapRequest(String dcs, TerminalOutput session, TerminalSessionClient client,
                                     boolean applicationCursorKeys, boolean applicationKeypad) {
        for (String part : dcs.substring(2).split(";")) {
            if (part.length() % 2 == 0) {
                StringBuilder transBuffer = new StringBuilder();
                char c;
                for (int i = 0; i < part.length(); i += 2) {
                    try {
                        c = (char) Long.decode("0x" + part.charAt(i) + "" + part.charAt(i + 1)).longValue();
                    } catch (NumberFormatException e) {
                        Logger.logStackTraceWithMessage(client, LOG_TAG,
                            "Invalid device termcap/terminfo encoded name \"" + part + "\"", e);
                        continue;
                    }
                    transBuffer.append(c);
                }

                String trans = transBuffer.toString();
                String responseValue = CapabilityDatabase.resolve(trans, applicationCursorKeys, applicationKeypad);
                if (responseValue == null) {
                    switch (trans) {
                        case "%1": // Help key - ignore
                        case "&8": // Undo key - ignore.
                            break;
                        default:
                            Logger.logWarn(client, LOG_TAG, "Unhandled termcap/terminfo name: '" + trans + "'");
                    }
                    // Respond with invalid request:
                    session.write("\033P0+r" + part + "\033\\");
                } else {
                    StringBuilder hexEncoded = new StringBuilder();
                    for (int j = 0; j < responseValue.length(); j++) {
                        hexEncoded.append(String.format("%02X", (int) responseValue.charAt(j)));
                    }
                    session.write("\033P1+r" + part + "=" + hexEncoded + "\033\\");
                }
            } else {
                Logger.logError(client, LOG_TAG,
                    "Invalid device termcap/terminfo name of odd length: " + part);
            }
        }
    }
}
