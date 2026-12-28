package com.termux.terminal.control;

import java.util.HashMap;
import java.util.Map;

import com.termux.terminal.KeyHandler;

/** Static capability database used to answer XTGETTCAP (DCS +q) requests. */
public final class CapabilityDatabase {

    /** Static capability values keyed by terminfo/termcap name; null values mean key capabilities from KeyHandler. */
    private static final Map<String, String> CAPABILITIES = new HashMap<>();

    /** Terminfo key names mapped to the termcap names used by {@link KeyHandler}. */
    private static final Map<String, String> KEY_ALIASES = new HashMap<>();

    static {
        CAPABILITIES.put("colors", "256");
        CAPABILITIES.put("Co", "256");
        CAPABILITIES.put("RGB", "8");
        CAPABILITIES.put("pairs", "65536");
        CAPABILITIES.put("name", "xterm");
        CAPABILITIES.put("TN", "xterm");

        CAPABILITIES.put("bce", "1");
        CAPABILITIES.put("ccc", "1");
        CAPABILITIES.put("npc", "1");
        CAPABILITIES.put("xenl", "1");
        CAPABILITIES.put("blink", "\033[5m");
        CAPABILITIES.put("sitm", "\033[3m");
        CAPABILITIES.put("ritm", "\033[23m");
        CAPABILITIES.put("setaf", "\033[3%p1%dm");
        CAPABILITIES.put("setab", "\033[4%p1%dm");
        CAPABILITIES.put("sgr", "\033[0%?%p6%t;1%;%?%p2%t;4%;%?%p1%p3%|%t;7%;%?%p4%t;5%;%?%p5%t;2%;m");
        CAPABILITIES.put("acsc", "``aaffgghhjjkkllmmnnooppqqrrssttuuvvwwxxyyzz{{||}}~~");
        CAPABILITIES.put("Ss", "\033[%p1%d q");
        CAPABILITIES.put("Se", "\033[2 q");
        CAPABILITIES.put("Smulx", "\033[4:%p1%dm");
        CAPABILITIES.put("Setulc", "\033[58:2::%p1%d:%p2%d:%p3%dm");
        CAPABILITIES.put("Ms", "\033]52;%p1%s;%p2%s\007");
        CAPABILITIES.put("Cs", "\033]12;%p1%s\007");
        CAPABILITIES.put("Cr", "\033]112\007");
        CAPABILITIES.put("md", "\033[1m");
        CAPABILITIES.put("bold", "\033[1m");
        CAPABILITIES.put("dim", "\033[2m");
        CAPABILITIES.put("rev", "\033[7m");
        CAPABILITIES.put("smso", "\033[7m");
        CAPABILITIES.put("rmso", "\033[27m");
        CAPABILITIES.put("rmul", "\033[24m");
        CAPABILITIES.put("sgr0", "\033(B\033[m");
        CAPABILITIES.put("op", "\033[39;49m");
        CAPABILITIES.put("smcup", "\033[?1049h");
        CAPABILITIES.put("rmcup", "\033[?1049l");
        CAPABILITIES.put("smkx", "\033[?1h\033=");
        CAPABILITIES.put("rmkx", "\033[?1l\033>");
        CAPABILITIES.put("civis", "\033[?25l");
        CAPABILITIES.put("cnorm", "\033[?12l\033[?25h");
        CAPABILITIES.put("cvvis", "\033[?12;25h");
        CAPABILITIES.put("kmous", "\033[M");
        CAPABILITIES.put("is2", "\033[!p\033[?3;4l\033[4l\033>");
        CAPABILITIES.put("rs1", "\033c");
        CAPABILITIES.put("u6", "\033[%i%d;%dR");
        CAPABILITIES.put("u7", "\033[6n");
        CAPABILITIES.put("u8", "\033[?%[;0123456789]c");
        CAPABILITIES.put("u9", "\033[c");

        for (String name : KeyHandler.getTermcapNames()) {
            CAPABILITIES.put(name, null);
        }

        KEY_ALIASES.put("kcuu1", "ku");
        KEY_ALIASES.put("kcud1", "kd");
        KEY_ALIASES.put("kcub1", "kl");
        KEY_ALIASES.put("kcuf1", "kr");
        KEY_ALIASES.put("khome", "kh");
        KEY_ALIASES.put("kend", "@7");
        KEY_ALIASES.put("knp", "kN");
        KEY_ALIASES.put("kpp", "kP");
        KEY_ALIASES.put("kich1", "kI");
        KEY_ALIASES.put("kdch1", "kD");
        KEY_ALIASES.put("kbs", "kb");
        KEY_ALIASES.put("kcbt", "kB");
        KEY_ALIASES.put("ka1", "K1");
        KEY_ALIASES.put("ka3", "K3");
        KEY_ALIASES.put("kc1", "K4");
        KEY_ALIASES.put("kc3", "K5");
        KEY_ALIASES.put("kf1", "k1");
        KEY_ALIASES.put("kf2", "k2");
        KEY_ALIASES.put("kf3", "k3");
        KEY_ALIASES.put("kf4", "k4");
        KEY_ALIASES.put("kf5", "k5");
        KEY_ALIASES.put("kf6", "k6");
        KEY_ALIASES.put("kf7", "k7");
        KEY_ALIASES.put("kf8", "k8");
        KEY_ALIASES.put("kf9", "k9");
        KEY_ALIASES.put("kf10", "k;");
        KEY_ALIASES.put("kf11", "F1");
        KEY_ALIASES.put("kf12", "F2");
        KEY_ALIASES.put("kRIT", "%i");
        KEY_ALIASES.put("kLFT", "#4");
        KEY_ALIASES.put("kHOM", "#2");
        KEY_ALIASES.put("kEND", "*7");
    }

    private CapabilityDatabase() {}

    public static String resolve(String name, boolean applicationCursorKeys, boolean applicationKeypad) {
        String lookupName = KEY_ALIASES.containsKey(name) ? KEY_ALIASES.get(name) : name;
        if (!CAPABILITIES.containsKey(lookupName)) return null;
        String value = CAPABILITIES.get(lookupName);
        if (value != null) return value;
        return KeyHandler.getCodeFromTermcap(lookupName, applicationCursorKeys, applicationKeypad);
    }
}
