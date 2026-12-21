package com.termux.terminal;

/** Tests the primary and secondary device attribute replies. */
public class DeviceAttributesTest extends TerminalTestCase {

    public void testDefaultDeviceAttributes() {
        withTerminalSized(10, 10);
        assertEnteringStringGivesResponse("\033[c", "\033[?65;1;2;4;6;9;15;16;17;18;21;22;28;29c");
        assertEnteringStringGivesResponse("\033[>c", "\033[>64;320;0c");
        assertEnteringStringGivesResponse("\033Z", "\033[?65;1;2;4;6;9;15;16;17;18;21;22;28;29c");
    }

    public void testDecsclChangesDeviceAttributes() {
        withTerminalSized(10, 10);
        assertEnteringStringGivesResponse("\033[62;1\"p", "");
        assertEnteringStringGivesResponse("\033[c", "\033[?62;1;2;4;6;9;15;22;29c");
        assertEnteringStringGivesResponse("\033[>c", "\033[>1;320;0c");
    }
}
