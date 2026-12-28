package com.termux.terminal;

public class CapabilityDatabaseTest extends TerminalTestCase {

    private static final String[][] CAPABILITIES = {
        {"#2", "\u001b[1;2H", "\u001b[1;2H", "\u001b[1;2H", "\u001b[1;2H"},
        {"#4", "\u001b[1;2D", "\u001b[1;2D", "\u001b[1;2D", "\u001b[1;2D"},
        {"%i", "\u001b[1;2C", "\u001b[1;2C", "\u001b[1;2C", "\u001b[1;2C"},
        {"*7", "\u001b[1;2F", "\u001b[1;2F", "\u001b[1;2F", "\u001b[1;2F"},
        {"@7", "\u001b[F", "\u001bOF", "\u001b[F", "\u001bOF"},
        {"@8", "\n", "\n", "\u001bOM", "\u001bOM"},
        {"Co", "256", "256", "256", "256"},
        {"F1", "\u001b[23~", "\u001b[23~", "\u001b[23~", "\u001b[23~"},
        {"F2", "\u001b[24~", "\u001b[24~", "\u001b[24~", "\u001b[24~"},
        {"F3", "\u001b[1;2P", "\u001b[1;2P", "\u001b[1;2P", "\u001b[1;2P"},
        {"F4", "\u001b[1;2Q", "\u001b[1;2Q", "\u001b[1;2Q", "\u001b[1;2Q"},
        {"F5", "\u001b[1;2R", "\u001b[1;2R", "\u001b[1;2R", "\u001b[1;2R"},
        {"F6", "\u001b[1;2S", "\u001b[1;2S", "\u001b[1;2S", "\u001b[1;2S"},
        {"F7", "\u001b[15;2~", "\u001b[15;2~", "\u001b[15;2~", "\u001b[15;2~"},
        {"F8", "\u001b[17;2~", "\u001b[17;2~", "\u001b[17;2~", "\u001b[17;2~"},
        {"F9", "\u001b[18;2~", "\u001b[18;2~", "\u001b[18;2~", "\u001b[18;2~"},
        {"FA", "\u001b[19;2~", "\u001b[19;2~", "\u001b[19;2~", "\u001b[19;2~"},
        {"FB", "\u001b[20;2~", "\u001b[20;2~", "\u001b[20;2~", "\u001b[20;2~"},
        {"FC", "\u001b[21;2~", "\u001b[21;2~", "\u001b[21;2~", "\u001b[21;2~"},
        {"FD", "\u001b[23;2~", "\u001b[23;2~", "\u001b[23;2~", "\u001b[23;2~"},
        {"FE", "\u001b[24;2~", "\u001b[24;2~", "\u001b[24;2~", "\u001b[24;2~"},
        {"K1", "\u001b[H", "\u001bOH", "\u001b[H", "\u001bOH"},
        {"K3", "\u001b[5~", "\u001b[5~", "\u001b[5~", "\u001b[5~"},
        {"K4", "\u001b[F", "\u001bOF", "\u001b[F", "\u001bOF"},
        {"K5", "\u001b[6~", "\u001b[6~", "\u001b[6~", "\u001b[6~"},
        {"TN", "xterm", "xterm", "xterm", "xterm"},
        {"colors", "256", "256", "256", "256"},
        {"k1", "\u001bOP", "\u001bOP", "\u001bOP", "\u001bOP"},
        {"k2", "\u001bOQ", "\u001bOQ", "\u001bOQ", "\u001bOQ"},
        {"k3", "\u001bOR", "\u001bOR", "\u001bOR", "\u001bOR"},
        {"k4", "\u001bOS", "\u001bOS", "\u001bOS", "\u001bOS"},
        {"k5", "\u001b[15~", "\u001b[15~", "\u001b[15~", "\u001b[15~"},
        {"k6", "\u001b[17~", "\u001b[17~", "\u001b[17~", "\u001b[17~"},
        {"k7", "\u001b[18~", "\u001b[18~", "\u001b[18~", "\u001b[18~"},
        {"k8", "\u001b[19~", "\u001b[19~", "\u001b[19~", "\u001b[19~"},
        {"k9", "\u001b[20~", "\u001b[20~", "\u001b[20~", "\u001b[20~"},
        {"k;", "\u001b[21~", "\u001b[21~", "\u001b[21~", "\u001b[21~"},
        {"kB", "\u001b[Z", "\u001b[Z", "\u001b[Z", "\u001b[Z"},
        {"kD", "\u001b[3~", "\u001b[3~", "\u001b[3~", "\u001b[3~"},
        {"kDN", "\u001b[1;2B", "\u001b[1;2B", "\u001b[1;2B", "\u001b[1;2B"},
        {"kF", "\u001b[1;2B", "\u001b[1;2B", "\u001b[1;2B", "\u001b[1;2B"},
        {"kI", "\u001b[2~", "\u001b[2~", "\u001b[2~", "\u001b[2~"},
        {"kN", "\u001b[6~", "\u001b[6~", "\u001b[6~", "\u001b[6~"},
        {"kP", "\u001b[5~", "\u001b[5~", "\u001b[5~", "\u001b[5~"},
        {"kR", "\u001b[1;2A", "\u001b[1;2A", "\u001b[1;2A", "\u001b[1;2A"},
        {"kUP", "\u001b[1;2A", "\u001b[1;2A", "\u001b[1;2A", "\u001b[1;2A"},
        {"kb", "\u007f", "\u007f", "\u007f", "\u007f"},
        {"kd", "\u001b[B", "\u001bOB", "\u001b[B", "\u001bOB"},
        {"kh", "\u001b[H", "\u001bOH", "\u001b[H", "\u001bOH"},
        {"kl", "\u001b[D", "\u001bOD", "\u001b[D", "\u001bOD"},
        {"kr", "\u001b[C", "\u001bOC", "\u001b[C", "\u001bOC"},
        {"ku", "\u001b[A", "\u001bOA", "\u001b[A", "\u001bOA"},
        {"name", "xterm", "xterm", "xterm", "xterm"},
    };

    private static String hexEncode(String s) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < s.length(); i++)
            result.append(String.format("%02X", (int) s.charAt(i)));
        return result.toString();
    }

    private void assertCapabilityResponse(String cap, String expectedResponse) {
        String input = "\033P+q" + hexEncode(cap) + "\033\\";
        assertEnteringStringGivesResponse(input, "\033P1+r" + hexEncode(cap) + "=" + hexEncode(expectedResponse) + "\033\\");
    }

    public void testAllCapabilityNamesAndReplyStringsInAllModes() {
        withTerminalSized(3, 3);
        for (int mode = 0; mode < 4; mode++) {
            boolean applicationCursorKeys = (mode & 1) != 0;
            boolean applicationKeypad = (mode & 2) != 0;
            enterString(applicationCursorKeys ? "\033[?1h" : "\033[?1l");
            enterString(applicationKeypad ? "\033=" : "\033>");
            for (String[] capability : CAPABILITIES) {
                assertCapabilityResponse(capability[0], capability[1 + mode]);
            }
        }
    }

    public void testTerminfoKeyAliasesAndCursorModeCapabilities() {
        withTerminalSized(3, 3);
        assertCapabilityResponse("kcuu1", "\u001b[A");
        assertCapabilityResponse("kf1", "\u001bOP");
        assertCapabilityResponse("smkx", "\u001b[?1h\u001b=");
        assertCapabilityResponse("rmkx", "\u001b[?1l\u001b>");
        assertCapabilityResponse("smcup", "\u001b[?1049h");
        assertCapabilityResponse("rmcup", "\u001b[?1049l");
        assertCapabilityResponse("RGB", "8");
        assertCapabilityResponse("Smulx", "\u001b[4:%p1%dm");
        assertCapabilityResponse("Setulc", "\u001b[58:2::%p1%d:%p2%d:%p3%dm");
        assertCapabilityResponse("Ms", "\u001b]52;%p1%s;%p2%s\u0007");
        assertCapabilityResponse("bold", "\u001b[1m");
    }

    public void testUnknownCapabilityStillReturnsInvalidRequest() {
        withTerminalSized(3, 3);
        String name = "zz";
        String input = "\033P+q" + hexEncode(name) + "\033\\";
        assertEnteringStringGivesResponse(input, "\033P0+r" + hexEncode(name) + "\033\\");
    }
}
