package com.termux.terminal.control;

import java.util.HashMap;
import java.util.Map;

import com.termux.terminal.KeyHandler;
/** Static capability database used to answer XTGETTCAP (DCS +q) requests. */
public final class CapabilityDatabase {

    /** Static capability values keyed by terminfo/termcap name; null values mean key capabilities from KeyHandler. */
    private static final Map<String, String> CAPABILITIES = new HashMap<>();

    static {
        CAPABILITIES.put("colors", "256");
        CAPABILITIES.put("Co", "256");
        CAPABILITIES.put("name", "xterm");
        CAPABILITIES.put("TN", "xterm");
        for (String name : KeyHandler.getTermcapNames()) {
            CAPABILITIES.put(name, null);
        }
    }

    private CapabilityDatabase() {}

    public static String resolve(String name, boolean applicationCursorKeys, boolean applicationKeypad) {
        if (!CAPABILITIES.containsKey(name)) return null;
        String value = CAPABILITIES.get(name);
        if (value != null) return value;
        return KeyHandler.getCodeFromTermcap(name, applicationCursorKeys, applicationKeypad);
    }
}