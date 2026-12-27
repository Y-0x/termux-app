package com.termux.terminal;

import android.util.Base64;

import com.termux.terminal.control.SgrState;
import com.termux.terminal.control.TerminalParser;
import com.termux.terminal.control.DeviceReports;
import com.termux.terminal.control.OscColorHandler;
import com.termux.terminal.screen.SavedScreenState;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Objects;
import java.util.Stack;

import com.termux.terminal.control.CsiHandler;
import com.termux.terminal.control.EscHandler;
import com.termux.terminal.control.OscHandler;
import com.termux.terminal.control.DcsHandler;
import com.termux.terminal.control.ApcHandler;
import com.termux.terminal.control.SgrHandler;
import com.termux.terminal.screen.ScreenOperations;
import com.termux.terminal.screen.TerminalModes;
import com.termux.terminal.screen.LocalEcho;
import com.termux.terminal.screen.ScreenWriter;
import com.termux.terminal.graphics.TerminalSixel;
import com.termux.terminal.graphics.ITermImage;
import com.termux.terminal.unicode.WcWidth;
/**
 * Renders text into a screen. Contains all the terminal-specific knowledge and state. Emulates a subset of the X Window
 * System xterm terminal, which in turn is an emulator for a subset of the Digital Equipment Corporation vt100 terminal.
 * <p>
 * See also 7-bit Code Table defined at https://vt100.net/docs/vt220-rm/chapter2.html#S2.3.1
 * <p>
 * References:
 * <ul>
 * <li>http://invisible-island.net/xterm/ctlseqs/ctlseqs.html</li>
 * <li>http://en.wikipedia.org/wiki/ANSI_escape_code</li>
 * <li>http://man.he.net/man4/console_codes</li>
 * <li>http://bazaar.launchpad.net/~leonerd/libvterm/trunk/view/head:/src/state.c</li>
 * <li>http://www.columbia.edu/~kermit/k95manual/iso2022.html</li>
 * <li>http://www.vt100.net/docs/vt510-rm/chapter4</li>
 * <li>http://en.wikipedia.org/wiki/ISO/IEC_2022 - for 7-bit and 8-bit GL GR explanation</li>
 * <li>http://bjh21.me.uk/all-escapes/all-escapes.txt - extensive!</li>
 * <li>http://woldlab.caltech.edu/~diane/kde4.10/workingdir/kubuntu/konsole/doc/developer/old-documents/VT100/techref.
 * html - document for konsole - accessible!</li>
 * </ul>
 */
public final class TerminalEmulator {

    private final ScreenWriter mScreenWriter = new ScreenWriter(this);
    private final LocalEcho mLocalEchoHandler = new LocalEcho(this);
    private final SgrHandler mSgrFeature = new SgrHandler(this);
    private final OscHandler mOscHandler = new OscHandler(this);
    private final ApcHandler mApcHandler = new ApcHandler(this);
    private final DcsHandler mDcsHandler = new DcsHandler(this);
    private final EscHandler mEscDispatcher = new EscHandler(this);
    private final CsiHandler mCsiDispatcher = new CsiHandler(this);
    private final ScreenOperations mScreenController = new ScreenOperations(this);
    private final TerminalModes mModeController = new TerminalModes(this);

    /** Log unknown or unimplemented escape sequences received from the shell process. */
    public static final boolean LOG_ESCAPE_SEQUENCES = false;

    public static final int MOUSE_LEFT_BUTTON = 0;

    /** Mouse moving while having left mouse button pressed. */
    public static final int MOUSE_LEFT_BUTTON_MOVED = 32;
    public static final int MOUSE_WHEELUP_BUTTON = 64;
    public static final int MOUSE_WHEELDOWN_BUTTON = 65;

    /** Used for invalid data - http://en.wikipedia.org/wiki/Replacement_character#Replacement_character */
    public static final int UNICODE_REPLACEMENT_CHAR = 0xFFFD;

    /*
     * Escape sequences starting with an ESC character.
     *
     * - https://vt100.net/docs/vt220-rm/chapter2.html#S2.5.1
     * - https://invisible-island.net/xterm/ctlseqs/ctlseqs.html#h3-Controls-beginning-with-ESC
     * - https://invisible-island.net/xterm/ctlseqs/ctlseqs.html#h3-C1-lparen-8-Bit-rparen-Control-Characters
     * - https://en.wikipedia.org/wiki/C0_and_C1_control_codes
     */

    /** Escape processing: Not currently in an escape sequence. */
    public static final int ESC_NONE = 0;
    /** Escape processing: Have seen an ESC character - proceed to {@link #doEsc(int)} */
    public static final int ESC = 1;
    /** Escape processing: Have seen ESC POUND */
    public static final int ESC_POUND = 2;
    /** Escape processing: Have seen ESC and a character-set-select ( char */
    public static final int ESC_SELECT_LEFT_PAREN = 3;
    /** Escape processing: Have seen ESC and a character-set-select ) char */
    public static final int ESC_SELECT_RIGHT_PAREN = 4;
    /** Escape processing: "ESC [" or CSI (Control Sequence Introducer). */
    public static final int ESC_CSI = 6;
    /** Escape processing: ESC [ ? */
    public static final int ESC_CSI_QUESTIONMARK = 7;
    /** Escape processing: ESC [ $ */
    public static final int ESC_CSI_DOLLAR = 8;
    /** Escape processing: ESC % */
    static final int ESC_PERCENT = 9;
    /**
     * Escape processing: `ESC ]` for Operating System Command (OSC)
     * <p>
     * `OSC` commands may be in one of the following formats:
     * - `OSC Ps ; Pt BEL` where `BEL` is the bell control passed as `\a`.
     * - `OSC Ps ; Pt ST` where `ST` is the string terminator passed as `ESC \`.
     * `ST` is the preferred standard for modern terminals.
     * <p>
     * If an `OSC` escape sequence is received, then {@link #mEscapeState} is set to {@link #ESC_OSC}
     * and {@link #receiveOsc(int)} is called by {@link #processCodePoint(int)}.
     * - By default it will add bytes received after `OSC` escape sequence to {@link #mTerminalControlArgs}.
     * - If a `BEL` is received, then {@link #doOsc(String)} is called to process
     *   the OSC command.
     * - If an `ESC` is received, then {@link #mEscapeState} is set to {@link #ESC_OSC__ESC} and
     *   {@link #receiveOscEsc(int)} is called for the next code point.
     *   - If the next code point is a `\` for `ST`, then {@link #doOsc(String)} is
     *     called to process the OSC command.
     *   - If the next code point is not a `\`, then {@link #mEscapeState} is set back to
     *     {@link #ESC_OSC} as `ESC` may be part of command data as so it is added to
     *     {@link #mTerminalControlArgs}, and for later code points {@link #receiveOsc(int)} is called
     *     instead.
     * <p>
     * While an `OSC` is being received, {@link #mOscType} may be set to the command type when it
     * has been fully received by {@link #setOscTypeVariables()}.
     * <p>
     * See also {@link #mIsFastPathOsc} for enabling fast path for specific `OSC` commands if required
     * via {@link #setOscTypeVariables()}.
     * <p>
     * See also {@link #mIgnoreCrLfForOsc} to prevent printing of CR/LF characters for specific
     * `OSC` commands if required via {@link #setOscTypeVariables()}.
     * <p>
     * - https://invisible-island.net/xterm/ctlseqs/ctlseqs.html#h3-Operating-System-Commands
     */
    public static final int ESC_OSC = 10;
    /** Escape processing: `ESC` received while receiving a {@link #ESC_OSC} command.  */
    public static final int ESC_OSC__ESC = 11;
    /** Escape processing: ESC [ > */
    public static final int ESC_CSI_BIGGERTHAN = 12;
    /**
     * Escape procession: `ESC P` for Device Control String (DCS)
     * <p>
     * `DCS` commands are in the format `DCS data ST` where `ST` is the string terminator passed as `ESC \`.
     * `data` is application defined raw data without any specific standards.
     * <p>
     * If an `DCS` escape sequence is received, then {@link #mEscapeState} is set to {@link #ESC_DCS}
     * and {@link #doDcs(int)} is called by {@link #processCodePoint(int)}.
     * - By default it will add bytes received after `DCS` escape sequence to {@link #mTerminalControlArgs}.
     * - If an `ESC` is received by {@link #processCodePoint(int)}, then {@link #ESC_DCS__ESC} set
     *   to `true`.
     * - If the next code point is a `\` for `ST`, then {@link #doDcs(int)} processes the DCS command.
     * - If the next code point is not a `\`, then {@link #ESC_DCS__ESC} is set back to `false` as
     *   `ESC` may be part of command data as so it is added to {@link #mTerminalControlArgs}.
     *  - For certain commands like sixel commands, {@link #doDcs(int)} alters the default behaviour.
     * <p>
     * See also {@link #mIsFastPathDcs} for enabling fast path for specific `DCS` commands if required.
     * <p>
     * <p>
     * - https://vt100.net/docs/vt220-rm/chapter2.html#S2.5.3
     */
    public static final int ESC_DCS = 13;
    /** Escape processing: CSI > */
    public static final int ESC_CSI_QUESTIONMARK_ARG_DOLLAR = 14;
    /** Escape processing: CSI $ARGS ' ' */
    public static final int ESC_CSI_ARGS_SPACE = 15;
    /** Escape processing: CSI $ARGS '*' */
    public static final int ESC_CSI_ARGS_ASTERIX = 16;
    /** Escape processing: CSI " */
    public static final int ESC_CSI_DOUBLE_QUOTE = 17;
    /** Escape processing: CSI ' */
    public static final int ESC_CSI_SINGLE_QUOTE = 18;
    /** Escape processing: CSI ! */
    public static final int ESC_CSI_EXCLAMATION = 19;
    /**
     * Escape processing: `ESC _` for Application Program Command (APC).
     * <p>
     * `APC` commands are in the format `APC data ST` where `ST` is the string terminator passed as `ESC \`.
     * `data` is application defined raw data without any specific standards.
     * <p>
     * If an `APC` escape sequence is received, then {@link #mEscapeState} is set to {@link #ESC_APC}
     * and {@link #receiveApc(int)} is called by {@link #processCodePoint(int)}.
     * - By default it will add bytes received after `APC` escape sequence to {@link #mTerminalControlArgs}.
     * - If an `ESC` is received, then {@link #mEscapeState} is set to {@link #ESC_APC__ESC} and
     *   {@link #receiveApcEsc(int)} is called for the next code point.
     *   - If the next code point is a `\` for `ST`, then {@link #doApc()} is called to
     *     process the APC command.
     *   - If the next code point is not a `\`, then {@link #mEscapeState} is set back to
     *     {@link #ESC_APC} as `ESC` may be part of command data as so it is added to
     *     {@link #mTerminalControlArgs}, and for later code points {@link #receiveApc(int)} is called
     *     instead.
     * <p>
     * Currently, APC commands are only parsed, but ignored as none are supported.
     * <p>
     * - https://invisible-island.net/xterm/ctlseqs/ctlseqs.html#h3-Application-Program-Command-functions
     */
    public static final int ESC_APC = 20;
    /** Escape processing: `ESC` received while receiving a {@link #ESC_APC} command.  */
    public static final int ESC_APC__ESC = 21;
    /** Escape processing: ESC [ <parameter bytes> */
    public static final int ESC_CSI_UNSUPPORTED_PARAMETER_BYTE = 22;
    /** Escape processing: ESC [ <parameter bytes> <intermediate bytes> */
    public static final int ESC_CSI_UNSUPPORTED_INTERMEDIATE_BYTE = 23;

    /** The number of parameter arguments including colon separated sub-parameters. */
    static final int MAX_ESCAPE_PARAMETERS = 32;

    /** DECSET 1 - application cursor keys. */
    public static final int DECSET_BIT_APPLICATION_CURSOR_KEYS = 1;
    public static final int DECSET_BIT_REVERSE_VIDEO = 1 << 1;
    /**
     * http://www.vt100.net/docs/vt510-rm/DECOM: "When DECOM is set, the home cursor position is at the upper-left
     * corner of the screen, within the margins. The starting point for line numbers depends on the current top margin
     * setting. The cursor cannot move outside of the margins. When DECOM is reset, the home cursor position is at the
     * upper-left corner of the screen. The starting point for line numbers is independent of the margins. The cursor
     * can move outside of the margins."
     */
    public static final int DECSET_BIT_ORIGIN_MODE = 1 << 2;
    /**
     * http://www.vt100.net/docs/vt510-rm/DECAWM: "If the DECAWM function is set, then graphic characters received when
     * the cursor is at the right border of the page appear at the beginning of the next line. Any text on the page
     * scrolls up if the cursor is at the end of the scrolling region. If the DECAWM function is reset, then graphic
     * characters received when the cursor is at the right border of the page replace characters already on the page."
     */
    public static final int DECSET_BIT_AUTOWRAP = 1 << 3;
    /** DECSET 25 - if the cursor should be enabled, {@link #isCursorEnabled()}. */
    public static final int DECSET_BIT_CURSOR_ENABLED = 1 << 4;
    public static final int DECSET_BIT_APPLICATION_KEYPAD = 1 << 5;
    /** DECSET 1000 - if to report mouse press&release events. */
    public static final int DECSET_BIT_MOUSE_TRACKING_PRESS_RELEASE = 1 << 6;
    /** DECSET 1002 - like 1000, but report moving mouse while pressed. */
    public static final int DECSET_BIT_MOUSE_TRACKING_BUTTON_EVENT = 1 << 7;
    /** DECSET 1004 - NOT implemented. */
    public static final int DECSET_BIT_SEND_FOCUS_EVENTS = 1 << 8;
    /** DECSET 1006 - SGR-like mouse protocol (the modern sane choice). */
    public static final int DECSET_BIT_MOUSE_PROTOCOL_SGR = 1 << 9;
    /** DECSET 2004 - see {@link #paste(String)} */
    public static final int DECSET_BIT_BRACKETED_PASTE_MODE = 1 << 10;
    /** Toggled with DECLRMM - http://www.vt100.net/docs/vt510-rm/DECLRMM */
    public static final int DECSET_BIT_LEFTRIGHT_MARGIN_MODE = 1 << 11;
    /** Not really DECSET bit... - http://www.vt100.net/docs/vt510-rm/DECSACE */
    static final int DECSET_BIT_RECTANGULAR_CHANGEATTRIBUTE = 1 << 12;
    /** DECSET 45, reverse wrap-around to lines that were wrapped. */
    public static final int DECSET_BIT_REVERSE_WRAP = 1 << 13;
    /** DECSET 1045, reverse wrap-around to any line, and from the top margin to the bottom margin. */
    public static final int DECSET_BIT_REVERSE_WRAP_EXTENDED = 1 << 14;


    public String mTitle;
    public final Stack<String> mTitleStack = new Stack<>();

    /** The cursor position. Between (0,0) and (mRows-1, mColumns-1). */
    public int mCursorRow, mCursorCol;

    /** The number of character rows and columns in the terminal screen. */
    public int mRows, mColumns;

    /** Size of a terminal cell in pixels. */
    public int mCellWidthPixels, mCellHeightPixels;

    /** The number of terminal transcript rows that can be scrolled back to. */
    public static final int TERMINAL_TRANSCRIPT_ROWS_MIN = 100;
    public static final int TERMINAL_TRANSCRIPT_ROWS_MAX = 50000;
    public static final int DEFAULT_TERMINAL_TRANSCRIPT_ROWS = 2000;


    /* The supported terminal cursor styles. */

    public static final int TERMINAL_CURSOR_STYLE_BLOCK = 0;
    public static final int TERMINAL_CURSOR_STYLE_UNDERLINE = 1;
    public static final int TERMINAL_CURSOR_STYLE_BAR = 2;
    public static final int DEFAULT_TERMINAL_CURSOR_STYLE = TERMINAL_CURSOR_STYLE_BLOCK;
    public static final Integer[] TERMINAL_CURSOR_STYLES_LIST = new Integer[]{TERMINAL_CURSOR_STYLE_BLOCK, TERMINAL_CURSOR_STYLE_UNDERLINE, TERMINAL_CURSOR_STYLE_BAR};

    /** The terminal cursor styles. */
    public int mCursorStyle = DEFAULT_TERMINAL_CURSOR_STYLE;


    /** The normal screen buffer. Stores the characters that appear on the screen of the emulated terminal. */
    public final TerminalBuffer mMainBuffer;
    /**
     * The alternate screen buffer, exactly as large as the display and contains no additional saved lines (so that when
     * the alternate screen buffer is active, you cannot scroll back to view saved lines).
     * <p>
     * See http://www.xfree86.org/current/ctlseqs.html#The%20Alternate%20Screen%20Buffer
     */
    public final TerminalBuffer mAltBuffer;
    /** The current screen buffer, pointing at either {@link #mMainBuffer} or {@link #mAltBuffer}. */
    public TerminalBuffer mScreen;

    /** Guards the emulator state between the output parser thread and the UI thread. */
    final Object mLock = new Object();

    /** The lock that must be held while reading terminal state from another thread. */
    public Object getLock() {
        return mLock;
    }

    /** The terminal session this emulator is bound to. */
    public final TerminalOutput mSession;

    public TerminalSessionClient mClient;

    /** Keeps track of the current argument of the current escape sequence. Ranges from 0 to MAX_ESCAPE_PARAMETERS-1. */
    public int mArgIndex;
    /** Holds the arguments of the current escape sequence. */
    public final int[] mArgs = new int[MAX_ESCAPE_PARAMETERS];
    /** Holds the bit flags which arguments are sub parameters (after a colon) - bit N is set if <code>mArgs[N]</code> is a sub parameter. */
    public int mArgsSubParamsBitSet = 0;



    /**
     * The initial capacity for {@link #mTerminalControlArgs}.
     */
    public static final int TERMINAL_CONTROL_ARGS__INITIAL_CAPACITY = 16;

    /**
     * The default max length for {@link #mTerminalControlArgs}.
     * Needs to be large enough to contain reasonable OSC 52 pastes, sixel and iterm images data.
     */
    public static final int TERMINAL_CONTROL_ARGS__DEFAULT_MAX_LENGTH = 16384;

    /**
     * The max length for {@link #mTerminalControlArgs} used by {@link #collectTerminalControlArgs(int)}.
     */
    public int mTerminalControlArgsMaxLength = TERMINAL_CONTROL_ARGS__DEFAULT_MAX_LENGTH;

    /** The terminal control arguments string buffer, like for OSC, DCS, APC commands. */
    public StringBuilder mTerminalControlArgs = new StringBuilder(TERMINAL_CONTROL_ARGS__INITIAL_CAPACITY);



    /**
     * The integer Operating System Command `type` received as `ESC ] type ;`.
     * This will be set as soon as `type` followed by `;` is received, and before any further
     * optional parameters are received.
     */
    public int mOscType = -1;

    /**
     * If `true`, then `processCodePoint()` will directly call `receiveOsc()` as a fast path
     * without additional checks.
     *
     * Can be enabled for OSC commands via {@link #setOscTypeVariables()}.
     */
    public boolean mIsFastPathOsc = false;

    /**
     * If `true`, then `processCodePoint()` will not print any CR/LF characters received.
     * This is ignored if `mIsFastPathOsc` is already `true` for a command.
     *
     * Can be enabled for OSC commands via {@link #setOscTypeVariables()}.
     */
    public boolean mIgnoreCrLfForOsc = false;


    /**
     * If `true`, then `processCodePoint()` will directly call `doDcs()` as a fast path
     * without additional checks.
     *
     * Can be enabled for DCS commands via {@link #doDcs(int)}.
     */
    public boolean mIsFastPathDcs = false;

    /** Whether processing an `ESC` for a DCS command. */
    public boolean ESC_DCS__ESC = false;


    /** Whether processing a sixel `DCS q s..s ST` or `DCS P1; P2; P3; q s..s ST` command to create a {@link TerminalSixel}. */
    public boolean ESC_DCS__SIXEL = false;

    /** Whether to check if sixel command is being received when processing a DCS command. */
    public boolean ESC_DCS__CHECK_IF_SIXEL = true;

    /** The command part number in case a long sixel command was broken into parts for processing. */
    public int mSixelCommandPartNum;

    /**
     * The capacity to set for {@link #mTerminalControlArgs} used to store sixel commands before processing.
     *
     * See also {@link #ensureTerminalControlArgsCapacity(int)}.
     */
    public Integer mSixelArgsCapacity;

    /**
     * The initial capacity for sixel args stored in {@link #mTerminalControlArgs}.
     */
    public static final int SIXEL_ARGS__INITIAL_CAPACITY = 256;



    /** The {@link ITermImage} if an iTerm image command is being processed. */
    public ITermImage mITermImage;



    /**
     * True if the current escape sequence should continue, false if the current escape sequence should be terminated.
     * Used when parsing a single character.
     */
    public boolean mContinueSequence;

    /** The current state of the escape sequence state machine. One of the ESC_* constants. */
    public int mEscapeState;

    public final SavedScreenState mSavedStateMain = new SavedScreenState();
    public final SavedScreenState mSavedStateAlt = new SavedScreenState();

    /** http://www.vt100.net/docs/vt102-ug/table5-15.html */
    public boolean mUseLineDrawingG0, mUseLineDrawingG1, mUseLineDrawingUsesG0 = true;

    /**
     * @see TerminalEmulator#mapDecSetBitToInternalBit(int)
     */
    public int mCurrentDecSetFlags, mSavedDecSetFlags;

    /**
     * If insert mode (as opposed to replace mode) is active. In insert mode new characters are inserted, pushing
     * existing text to the right. Characters moved past the right margin are lost.
     */
    public boolean mInsertMode;

    /** Linefeed mode LNM, where LF, VT and FF also move the cursor to the left margin. */
    public boolean mLinefeedMode;

    /** ANSI mode 2, KAM. While it is set the keyboard is locked, see {@link #isKeyboardLocked()}. */
    public boolean mKeyboardLocked;

    public static final int PROTECTED_MODE_OFF = 0;
    public static final int PROTECTED_MODE_DEC = 1;
    public static final int PROTECTED_MODE_ISO = 2;

    /**
     * Which kind of protection the protected attribute of the cells stands for. Like in xterm both kinds use the same
     * attribute, DECSCA makes it DEC protection and SPA makes it ISO protection, see
     * {@link #isCellProtectedFromErase(int, int, boolean)}.
     */
    public int mProtectedMode = PROTECTED_MODE_OFF;

    /** The argument of the last DECSACE, 0 and 1 are a stream of characters and 2 is a rectangle. */
    public int mAttributeChangeExtent;

    /**
     * DECSET 2027, grapheme clustering. When it is set the characters of a grapheme cluster are one cell, see
     * {@link WcWidth#width(char[], int, int)}. It is set by default so that emoji, flags and complex scripts line up
     * without a program having to ask for it; an application that measures code points itself can reset it.
     */
    public static final int GRAPHEME_CLUSTERING_MODE = 2027;

    /** The state of {@link #GRAPHEME_CLUSTERING_MODE}, set unless an application resets the mode. */
    public boolean mGraphemeClusters = true;

    /** The columns of DECCOLM when it is reset and when it is set. */
    static final int COLUMNS_IN_NARROW_MODE = 80;
    static final int COLUMNS_IN_WIDE_MODE = 132;

    /** No DECCOLM was done yet, the terminal has the columns of the view. */
    static final int COLUMN_MODE_VIEW = 0;
    /** DECCOLM was reset, the terminal has 80 columns, or all columns of the view when the view is narrower. */
    public static final int COLUMN_MODE_NARROW = 1;
    /** DECCOLM was set, the terminal has 132 columns. */
    public static final int COLUMN_MODE_WIDE = 2;

    /** DECSET 40. Remembered for DECRQM; DECCOLM itself works independently, as on other terminals. */
    public boolean mAllow80To132;

    /** The column mode that DECCOLM chose, one of the COLUMN_MODE constants. */
    public int mColumnMode = COLUMN_MODE_VIEW;

    /** The columns that the view has. */
    int mViewColumns;

    /** The values of the DEC private modes that were saved with "CSI ? Pm s", true is set. */
    public final HashMap<Integer, Boolean> mSavedDecModes = new HashMap<>();

    /** ANSI mode 12, SRM. While it is reset the terminal echoes what the keyboard sends, see {@link #isLocalEcho()}. */
    public boolean mLocalEcho;

    /** DEC modes that have no effect here but are remembered, so that DECRQM reports what the application set. */
    public int mRememberedDecModes;

    /** The SGR parameters that describe the current attributes and colors, starting with the reset 0. */
    public String currentSgrParameters() {
        return mSgrFeature.currentSgrParameters();
    }

    /** The ANSI modes GATM, SRTM, VEM, HEM, PUM, FEAM, FETM, MATM, TTM, SATM, TSM and EBM, which are never set. */
    /** The DEC private modes that the terminal does not have, DECRQM reports them as permanently reset. */
    public static boolean isPermanentlyResetDecMode(int mode) {
        return TerminalModes.isPermanentlyResetDecMode(mode);
    }

    static boolean isPermanentlyResetAnsiMode(int mode) {
        return TerminalModes.isPermanentlyResetAnsiMode(mode);
    }

    public static int rememberedDecModeBit(int mode) {
        return TerminalModes.rememberedDecModeBit(mode);
    }

    /** An array of tab stops. mTabStop[i] is true if there is a tab stop set for column i. */
    public boolean[] mTabStop;

    /**
     * Top margin of screen for scrolling ranges from 0 to mRows-2. Bottom margin ranges from mTopMargin + 2 to mRows
     * (Defines the first row after the scrolling region). Left/right margin in [0, mColumns].
     */
    public int mTopMargin, mBottomMargin, mLeftMargin, mRightMargin;

    /**
     * If the next character to be emitted will be automatically wrapped to the next line. Used to disambiguate the case
     * where the cursor is positioned on the last column (mColumns-1). When standing there, a written character will be
     * output in the last column, the cursor not moving but this flag will be set. When outputting another character
     * this will move to the next line.
     */
    public boolean mAboutToAutoWrap;

    /**
     * If the cursor blinking is enabled. It requires cursor itself to be enabled, which is controlled
     * byt whether {@link #DECSET_BIT_CURSOR_ENABLED} bit is set or not.
     */
    boolean mCursorBlinkingEnabled;

    /**
     * If currently cursor should be in a visible state or not if {@link #mCursorBlinkingEnabled}
     * is {@code true}.
     */
    public boolean mCursorBlinkState;

    /** Blink mode requested by DECSCUSR, null when the app has not requested one. */
    public Boolean mCursorBlinkRequested;

    /** Set when an application chose the cursor style, so a new client must not reset it. */
    boolean mCursorStyleRequested;

    /**
     * Current foreground, background and underline colors. Can either be a color index in [0,259] or a truecolor (24-bit) value.
     * For a 24-bit value the top byte (0xff000000) is set.
     *
     * <p>Note that the underline color is currently parsed but not yet used during rendering.
     *
     * @see TextStyle
     */
    public int mForeColor, mBackColor, mUnderlineColor;

    /** The SGR 4 underline style: 0 for none, 1 for single and 2-5 for the other kitty underline styles. */
    public int mUnderlineStyle;

    /** Current {@link TextStyle} effect. */
    public int mEffect;

    /**
     * The number of scrolled lines since last calling {@link #clearScrollCounter()}. Used for moving selection up along
     * with the scrolling text.
     */
    public int mScrollCounter = 0;

    /** The cached value for this emulator for `TerminalView.mTopRow` as sessions/emulators may be switched.*/
    int mTopRow;

    /** If automatic scrolling of terminal is disabled */
    boolean mAutoScrollDisabled;

    public int mLastEmittedCodePoint = -1;

    final TerminalParser mParser;
    public final DeviceReports mDeviceReportService = new DeviceReports();
    public final OscColorHandler mOscColorFeature = new OscColorHandler();
    public final OscColorHandler.ErrorSink mOscColorErrorSink = new OscColorHandler.ErrorSink() {
        @Override public void onUnknownColorSequence() { unknownSequence('4'); }
    };

    public final TerminalColors mColors = new TerminalColors();

    public static final String LOG_TAG = "TerminalEmulator";

    /** The VT conformance level from DECSCL as 61 to 65. The default is the highest level, like xterm. */
    public int mConformanceLevel = 65;

    /** True if the conformance level is VT level {@code vtLevel} or higher, the levels are 1 to 5. */
    public boolean isConformanceLevelAtLeast(int vtLevel) {
        return mModeController.isConformanceLevelAtLeast(vtLevel);
    }

    public boolean isDecsetInternalBitSet(int bit) {
        return mModeController.isDecsetInternalBitSet(bit);
    }

    public void setDecsetinternalBit(int internalBit, boolean set) {
        mModeController.setDecsetinternalBit(internalBit, set);
    }

    public static int mapDecSetBitToInternalBit(int decsetBit) {
        return TerminalModes.mapDecSetBitToInternalBit(decsetBit);
    }

    public TerminalEmulator(TerminalOutput session, int columns, int rows, int cellWidthPixels, int cellHeightPixels, Integer transcriptRows, TerminalSessionClient client) {
        mSession = session;
        mScreen = mMainBuffer = new TerminalBuffer(client, columns, getTerminalTranscriptRows(transcriptRows), rows);
        mAltBuffer = new TerminalBuffer(client, columns, rows, rows);
        mClient = client;
        mParser = new TerminalParser(new TerminalParser.CodePointSink() {
            @Override public void processCodePoint(int codePoint) { TerminalEmulator.this.processCodePoint(codePoint); }
            @Override public void emitCodePoint(int codePoint) { TerminalEmulator.this.emitCodePoint(codePoint); }
        });
        mRows = rows;
        mColumns = columns;
        mViewColumns = columns;
        mCellWidthPixels = cellWidthPixels;
        mCellHeightPixels = cellHeightPixels;
        mTabStop = new boolean[mColumns];
        reset();
    }

    public void updateTerminalSessionClient(TerminalSessionClient client) {
        mClient = client;
        // A new client only changes the default, not a style chosen by the application.
        if (!mCursorStyleRequested) setCursorStyle();
        setCursorBlinkState(true);
    }



    public TerminalBuffer getScreen() {
        return mScreen;
    }

    public int getRows() {
        return mRows;
    }

    public int getColumns() {
        return mColumns;
    }

    public int getCellWidthPixels() {
        return mCellWidthPixels;
    }

    public int getCellHeightPixels() {
        return mCellHeightPixels;
    }

    public boolean isAlternateBufferActive() {
        return mScreen == mAltBuffer;
    }

    int getTerminalTranscriptRows(Integer transcriptRows) {
        return mScreenController.getTerminalTranscriptRows(transcriptRows);
    }



    /**
     * @param mouseButton one of the MOUSE_* constants of this class.
     */
    public void sendMouseEvent(int mouseButton, int column, int row, boolean pressed) {
        if (column < 1) column = 1;
        if (column > mColumns) column = mColumns;
        if (row < 1) row = 1;
        if (row > mRows) row = mRows;

        if (mouseButton == MOUSE_LEFT_BUTTON_MOVED && !isDecsetInternalBitSet(DECSET_BIT_MOUSE_TRACKING_BUTTON_EVENT)) {
            // Do not send tracking.
        } else if (isDecsetInternalBitSet(DECSET_BIT_MOUSE_PROTOCOL_SGR)) {
            mSession.write(String.format("\033[<%d;%d;%d" + (pressed ? 'M' : 'm'), mouseButton, column, row));
        } else {
            mouseButton = pressed ? mouseButton : 3; // 3 for release of all buttons.
            // Clip to screen, and clip to the limits of 8-bit data.
            boolean out_of_bounds = column > 255 - 32 || row > 255 - 32;
            if (!out_of_bounds) {
                byte[] data = {'\033', '[', 'M', (byte) (32 + mouseButton), (byte) (32 + column), (byte) (32 + row)};
                mSession.write(data, 0, data.length);
            }
        }
    }

    /** Sets DECSET 2027 for both screens, the rows that were written before follow it. */
    public void setGraphemeClusters(boolean graphemeClusters) {
        mGraphemeClusters = graphemeClusters;
        mMainBuffer.setGraphemeClusters(graphemeClusters);
        mAltBuffer.setGraphemeClusters(graphemeClusters);
    }

    /** Switches the terminal to the columns of a column mode and tells the client about the new size. */
    public void setColumnMode(int columnMode) {
        if (mColumnMode == columnMode) return;
        mColumnMode = columnMode;
        resizeTo(effectiveColumns(mViewColumns), mRows);
        mSession.onEmulatorResized(mColumns, mRows, mCellWidthPixels, mCellHeightPixels);
    }

    /**
     * Resizes to the size of the view. While DECCOLM chose a column mode the terminal keeps its columns,
     * so only the rows follow the view. Use {@link #effectiveColumns(int)} for the size of the pty.
     */
    public void resize(int columns, int rows, int cellWidthPixels, int cellHeightPixels) {
        this.mCellWidthPixels = cellWidthPixels;
        this.mCellHeightPixels = cellHeightPixels;
        mViewColumns = columns;
        resizeTo(effectiveColumns(columns), rows);
    }

    /**
     * The columns that the terminal has when the view has {@code viewColumns}. The wide mode has 132 columns and the
     * narrow mode has 80, but never more than the view, so that a small screen does not cut the text.
     */
    public int effectiveColumns(int viewColumns) {
        switch (mColumnMode) {
            case COLUMN_MODE_WIDE: return Math.min(COLUMNS_IN_WIDE_MODE, viewColumns);
            case COLUMN_MODE_NARROW: return Math.min(COLUMNS_IN_NARROW_MODE, viewColumns);
            default: return viewColumns;
        }
    }

    /** Changes the size of the screen. */
    void resizeTo(int columns, int rows) {
        mScreenController.resizeTo(columns, rows);
    }

    public void resizeScreen() {
        mScreenController.resizeScreen();
    }

    /** Creates a consistent copy of the state the view needs to draw one frame. */
    public TerminalRenderSnapshot createRenderSnapshot(int topRow) {
        synchronized (mLock) {
            if (mScreen == null) return null;
            TerminalBuffer snapshotScreen = TerminalBuffer.createRenderSnapshot(mScreen, topRow, mRows, 32);
            return new TerminalRenderSnapshot(mRows, mColumns, mCursorCol, mCursorRow, mCursorStyle,
                    isReverseVideo(), shouldCursorBeVisible(), isAlternateBufferActive(),
                    Arrays.copyOf(mColors.mCurrentColors, mColors.mCurrentColors.length), snapshotScreen);
        }
    }

    public int getCursorRow() {
        return mCursorRow;
    }

    public int getCursorCol() {
        return mCursorCol;
    }

    /** Get the terminal cursor style. It will be one of {@link #TERMINAL_CURSOR_STYLES_LIST} */
    public int getCursorStyle() {
        return mCursorStyle;
    }

    /** Set the terminal cursor style. */
    public void setCursorStyle() {
        Integer cursorStyle = null;

        if (mClient != null)
            cursorStyle = mClient.getTerminalCursorStyle();

        if (cursorStyle == null || !Arrays.asList(TERMINAL_CURSOR_STYLES_LIST).contains(cursorStyle))
            mCursorStyle = DEFAULT_TERMINAL_CURSOR_STYLE;
        else
            mCursorStyle = cursorStyle;
    }

    /** Apply a cursor style requested by DECSCUSR together with its blink mode. */
    void applyCursorStyle(int style, boolean blinking) {
        mCursorStyle = style;
        mCursorStyleRequested = true;
        mCursorBlinkRequested = blinking;
        mCursorBlinkState = true;
    }

    public boolean isReverseVideo() {
        return isDecsetInternalBitSet(DECSET_BIT_REVERSE_VIDEO);
    }

    public boolean isCursorEnabled() {
        return isDecsetInternalBitSet(DECSET_BIT_CURSOR_ENABLED);
    }
    public boolean shouldCursorBeVisible() {
        if (!isCursorEnabled())
            return false;
        else
            return isCursorBlinking() ? mCursorBlinkState : true;
    }

    /**
     * If the cursor should blink. A blink mode requested by an application with DECSCUSR or
     * DECSET 12 takes priority over the setting of the user.
     */
    public boolean isCursorBlinking() {
        return mCursorBlinkRequested != null ? mCursorBlinkRequested : mCursorBlinkingEnabled;
    }

    public void setCursorBlinkingEnabled(boolean cursorBlinkingEnabled) {
        this.mCursorBlinkingEnabled = cursorBlinkingEnabled;
    }

    public void setCursorBlinkState(boolean cursorBlinkState) {
        this.mCursorBlinkState = cursorBlinkState;
    }



    /** True after "CSI ? 67 h", then the backarrow key sends backspace instead of delete. */
    public boolean isBackarrowKeySendsBackspace() {
        return (mRememberedDecModes & rememberedDecModeBit(67)) != 0;
    }

    /** True after "CSI 2 h", then the keyboard is locked and the terminal sends nothing for keys. */
    public boolean isKeyboardLocked() {
        return mKeyboardLocked;
    }

    /** True after "CSI 12 l", then the terminal also shows what the keyboard sends. */
    public boolean isLocalEcho() {
        return mLocalEcho;
    }

    /** True after "CSI 20 h", then the Enter key sends CR LF instead of CR. */
    public boolean isLinefeedMode() {
        return mLinefeedMode;
    }

    public boolean isKeypadApplicationMode() {
        return isDecsetInternalBitSet(DECSET_BIT_APPLICATION_KEYPAD);
    }

    public boolean isCursorKeysApplicationMode() {
        return isDecsetInternalBitSet(DECSET_BIT_APPLICATION_CURSOR_KEYS);
    }

    /** If mouse events are being sent as escape codes to the terminal. */
    public boolean isMouseTrackingActive() {
        return isDecsetInternalBitSet(DECSET_BIT_MOUSE_TRACKING_PRESS_RELEASE) || isDecsetInternalBitSet(DECSET_BIT_MOUSE_TRACKING_BUTTON_EVENT);
    }

    public void setDefaultTabStops() {
        mScreenController.setDefaultTabStops();
    }

    /**
     * Accept bytes (typically from the pseudo-teletype) and process them.
     *
     * @param buffer a byte array containing the bytes to be processed
     * @param length the number of bytes in the array to process
     */
    public void append(byte[] buffer, int length) {
        mParser.append(buffer, length);
    }

    public void processCodePoint(int b) {
        mScreen.doTerminalBitmapsGC(300000);

        if (mEscapeState == ESC_OSC && mIsFastPathOsc) {
            mContinueSequence = false;
            receiveOsc(b);
            if (!mContinueSequence) mEscapeState = ESC_NONE;
            return;
        }

        if (mEscapeState == ESC_DCS && mIsFastPathDcs) {
            if (b == 27) { // ESC
                ESC_DCS__ESC = true;
                return;
            }
            mContinueSequence = false;
            doDcs(b);
            if (!mContinueSequence) mEscapeState = ESC_NONE;
            return;
        }

        // The Application Program-Control (APC) string might be arbitrary non-printable characters, so handle that early.
        if (mEscapeState == ESC_APC) {
            mContinueSequence = false;
            receiveApc(b);
            if (!mContinueSequence) mEscapeState = ESC_NONE;
            return;
        } else if (mEscapeState == ESC_APC__ESC) {
            mContinueSequence = false;
            receiveApcEsc(b);
            if (!mContinueSequence) mEscapeState = ESC_NONE;
            return;
        }

        switch (b) {
            case 0: // Null character (NUL, ^@). Do nothing.
                break;
            case 7: // Bell (BEL, ^G, \a). If in an OSC sequence, BEL may terminate a string; otherwise signal bell.
                if (mEscapeState == ESC_OSC)
                    receiveOsc(b);
                else
                    mSession.onBell();
                break;
            case 8: // Backspace (BS, ^H).
                backspace();
                break;
            case 9: // Horizontal tab (HT, \t) - move to next tab stop, but not past edge of screen
                // XXX: Should perhaps use color if writing to new cells. Try with
                //       printf "\033[41m\tXX\033[0m\n"
                // The OSX Terminal.app colors the spaces from the tab red, but xterm does not.
                // Note that Terminal.app only colors on new cells, in e.g.
                //       printf "\033[41m\t\r\033[42m\tXX\033[0m\n"
                // the first cells are created with a red background, but when tabbing over
                // them again with a green background they are not overwritten.
                tabToNextStop();
                break;
            case 10: // Line feed (LF, \n).
            case 11: // Vertical tab (VT, \v).
            case 12: // Form feed (FF, \f).
                // Ignore CR/LF inside DCS by default (including sixel) or OSC if requested (like for iTerm).
                if (!
                    (mEscapeState == ESC_DCS ||
                    ((mEscapeState == ESC_OSC || mEscapeState == ESC_OSC__ESC) && mIgnoreCrLfForOsc))) {
                    doLinefeed();
                    if (mLinefeedMode) carriageReturn();
                }
                break;
            case 13: // Carriage return (CR, \r).
                if (!
                    (mEscapeState == ESC_DCS ||
                    ((mEscapeState == ESC_OSC || mEscapeState == ESC_OSC__ESC) && mIgnoreCrLfForOsc))) {
                    carriageReturn();
                }
                break;
            case 14: // Shift Out (Ctrl-N, SO) → Switch to Alternate Character Set. This invokes the G1 character set.
                mUseLineDrawingUsesG0 = false;
                break;
            case 15: // Shift In (Ctrl-O, SI) → Switch to Standard Character Set. This invokes the G0 character set.
                mUseLineDrawingUsesG0 = true;
                break;
            case 24: // CAN.
            case 26: // SUB.
                if (mEscapeState != ESC_NONE) {
                    // FIXME: What is this??
                    mEscapeState = ESC_NONE;
                    emitCodePoint(127);
                }
                break;
            case 27: // ESC
                // Starts an escape sequence unless we're parsing a string
                if (mEscapeState == ESC_DCS) {
                    // XXX: Ignore escape when reading device control sequence, since it may be part of string terminator.
                    ESC_DCS__ESC = true;
                    return;
                } else if (mEscapeState != ESC_OSC) {
                    startEscapeSequence();
                } else {
                    receiveOsc(b);
                }
                break;
            default:
                mContinueSequence = false;
                switch (mEscapeState) {
                    case ESC_NONE:
                        if (b >= 32) emitCodePoint(b);
                        break;
                    case ESC:
                        doEsc(b);
                        break;
                    case ESC_POUND:
                        doEscPound(b);
                        break;
                    case ESC_SELECT_LEFT_PAREN: // Designate G0 Character Set (ISO 2022, VT100).
                        mUseLineDrawingG0 = (b == '0');
                        break;
                    case ESC_SELECT_RIGHT_PAREN: // Designate G1 Character Set (ISO 2022, VT100).
                        mUseLineDrawingG1 = (b == '0');
                        break;
                    case ESC_CSI:
                        doCsi(b);
                        break;
                    case ESC_CSI_UNSUPPORTED_PARAMETER_BYTE:
                    case ESC_CSI_UNSUPPORTED_INTERMEDIATE_BYTE:
                        doCsiUnsupportedParameterOrIntermediateByte(b);
                        break;
                    case ESC_CSI_EXCLAMATION:
                        if (b == 'p') { // Soft terminal reset (DECSTR, http://vt100.net/docs/vt510-rm/DECSTR).
                            reset();
                        } else {
                            unknownSequence(b);
                        }
                        break;
                    case ESC_CSI_QUESTIONMARK:
                        doCsiQuestionMark(b);
                        break;
                    case ESC_CSI_BIGGERTHAN:
                        doCsiBiggerThan(b);
                        break;
                    case ESC_CSI_DOLLAR:
                        boolean originMode = isDecsetInternalBitSet(DECSET_BIT_ORIGIN_MODE);
                        int effectiveTopMargin = originMode ? mTopMargin : 0;
                        int effectiveBottomMargin = originMode ? mBottomMargin : mRows;
                        int effectiveLeftMargin = originMode ? mLeftMargin : 0;
                        int effectiveRightMargin = originMode ? mRightMargin : mColumns;
                        switch (b) {
                            case 'p': {
                                // Request ANSI mode, DECRQM. 1 is set, 2 is reset, 0 is not recognized.
                                int ansiMode = getArg0(0);
                                int ansiValue;
                                if (ansiMode == 4) ansiValue = mInsertMode ? 1 : 2;
                                else if (ansiMode == 20) ansiValue = mLinefeedMode ? 1 : 2;
                                else if (ansiMode == 2) ansiValue = mKeyboardLocked ? 1 : 2;
                                else if (ansiMode == 12) ansiValue = mLocalEcho ? 2 : 1;
                                else if (isPermanentlyResetAnsiMode(ansiMode)) ansiValue = 4;
                                else ansiValue = 0;
                                mSession.write(String.format(Locale.US, "\033[%d;%d$y", ansiMode, ansiValue));
                                break;
                            }
                            case 'v': // ${CSI}${SRC_TOP}${SRC_LEFT}${SRC_BOTTOM}${SRC_RIGHT}${SRC_PAGE}${DST_TOP}${DST_LEFT}${DST_PAGE}$v"
                                // Copy rectangular area (DECCRA - http://vt100.net/docs/vt510-rm/DECCRA):
                                // "If Pbs is greater than Pts, or Pls is greater than Prs, the terminal ignores DECCRA.
                                // The coordinates of the rectangular area are affected by the setting of origin mode (DECOM).
                                // DECCRA is not affected by the page margins.
                                // The copied text takes on the line attributes of the destination area.
                                // If the value of Pt, Pl, Pb, or Pr exceeds the width or height of the active page, then the value
                                // is treated as the width or height of that page.
                                // If the destination area is partially off the page, then DECCRA clips the off-page data.
                                // DECCRA does not change the active cursor position."
                                int topSource = Math.min(getArg(0, 1, true) - 1 + effectiveTopMargin, mRows);
                                int leftSource = Math.min(getArg(1, 1, true) - 1 + effectiveLeftMargin, mColumns);
                                // Inclusive, so do not subtract one:
                                int bottomSource = Math.min(Math.max(getArg(2, mRows, true) + effectiveTopMargin, topSource), mRows);
                                int rightSource = Math.min(Math.max(getArg(3, mColumns, true) + effectiveLeftMargin, leftSource), mColumns);
                                // int sourcePage = getArg(4, 1, true);
                                int destionationTop = Math.min(getArg(5, 1, true) - 1 + effectiveTopMargin, mRows);
                                int destinationLeft = Math.min(getArg(6, 1, true) - 1 + effectiveLeftMargin, mColumns);
                                // int destinationPage = getArg(7, 1, true);
                                int heightToCopy = Math.min(mRows - destionationTop, bottomSource - topSource);
                                int widthToCopy = Math.min(mColumns - destinationLeft, rightSource - leftSource);
                                mScreen.blockCopy(leftSource, topSource, widthToCopy, heightToCopy, destinationLeft, destionationTop);
                                break;
                            case '{': // ${CSI}${TOP}${LEFT}${BOTTOM}${RIGHT}${"
                                // Selective erase rectangular area (DECSERA - http://www.vt100.net/docs/vt510-rm/DECSERA).
                            case 'x': // ${CSI}${CHAR};${TOP}${LEFT}${BOTTOM}${RIGHT}$x"
                                // Fill rectangular area (DECFRA - http://www.vt100.net/docs/vt510-rm/DECFRA).
                            case 'z': // ${CSI}$${TOP}${LEFT}${BOTTOM}${RIGHT}$z"
                                // Erase rectangular area (DECERA - http://www.vt100.net/docs/vt510-rm/DECERA).
                                boolean erase = b != 'x';
                                boolean selective = b == '{';
                                // Only DECSERA keeps visual attributes, DECERA does not:
                                boolean keepVisualAttributes = erase && selective;
                                int argIndex = 0;
                                int fillChar = erase ? ' ' : getArg(argIndex++, -1, true);
                                // "Pch can be any value from 32 to 126 or from 160 to 255. If Pch is not in this range, then the
                                // terminal ignores the DECFRA command":
                                if ((fillChar >= 32 && fillChar <= 126) || (fillChar >= 160 && fillChar <= 255)) {
                                    // "If the value of Pt, Pl, Pb, or Pr exceeds the width or height of the active page, the value
                                    // is treated as the width or height of that page."
                                    int top = Math.min(getArg(argIndex++, 1, true) + effectiveTopMargin, effectiveBottomMargin + 1);
                                    int left = Math.min(getArg(argIndex++, 1, true) + effectiveLeftMargin, effectiveRightMargin + 1);
                                    int bottom = Math.min(getArg(argIndex++, mRows, true) + effectiveTopMargin, effectiveBottomMargin);
                                    int right = Math.min(getArg(argIndex, mColumns, true) + effectiveLeftMargin, effectiveRightMargin);
                                    long style = getStyle();
                                    for (int row = top - 1; row < bottom; row++)
                                        for (int col = left - 1; col < right; col++)
                                            if (!selective || !isCellProtectedFromErase(row, col, true))
                                                mScreen.setChar(col, row, fillChar, keepVisualAttributes ? mScreen.getStyleAt(row, col) : style);
                                }
                                break;
                            case 'r': // "${CSI}${TOP}${LEFT}${BOTTOM}${RIGHT}${ATTRIBUTES}$r"
                                // Change attributes in rectangular area (DECCARA - http://vt100.net/docs/vt510-rm/DECCARA).
                            case 't': // "${CSI}${TOP}${LEFT}${BOTTOM}${RIGHT}${ATTRIBUTES}$t"
                                // Reverse attributes in rectangular area (DECRARA - http://www.vt100.net/docs/vt510-rm/DECRARA).
                                boolean reverse = b == 't';
                                // FIXME: "coordinates of the rectangular area are affected by the setting of origin mode (DECOM)".
                                int top = Math.min(getArg(0, 1, true) - 1, effectiveBottomMargin) + effectiveTopMargin;
                                int left = Math.min(getArg(1, 1, true) - 1, effectiveRightMargin) + effectiveLeftMargin;
                                int bottom = Math.min(getArg(2, mRows, true) + 1, effectiveBottomMargin - 1) + effectiveTopMargin;
                                int right = Math.min(getArg(3, mColumns, true) + 1, effectiveRightMargin - 1) + effectiveLeftMargin;
                                if (mArgIndex >= 4) {
                                    if (mArgIndex >= mArgs.length) mArgIndex = mArgs.length - 1;
                                    for (int i = 4; i <= mArgIndex; i++) {
                                        int bits = 0;
                                        boolean setOrClear = true; // True if setting, false if clearing.
                                        switch (getArg(i, 0, false)) {
                                            case 0: // Attributes off (no bold, no underline, no blink, positive image).
                                                bits = (TextStyle.CHARACTER_ATTRIBUTE_BOLD | TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE | TextStyle.CHARACTER_ATTRIBUTE_BLINK
                                                    | TextStyle.CHARACTER_ATTRIBUTE_INVERSE);
                                                if (!reverse) setOrClear = false;
                                                break;
                                            case 1: // Bold.
                                                bits = TextStyle.CHARACTER_ATTRIBUTE_BOLD;
                                                break;
                                            case 4: // Underline.
                                                bits = TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE;
                                                break;
                                            case 5: // Blink.
                                                bits = TextStyle.CHARACTER_ATTRIBUTE_BLINK;
                                                break;
                                            case 7: // Negative image.
                                                bits = TextStyle.CHARACTER_ATTRIBUTE_INVERSE;
                                                break;
                                            case 22: // No bold.
                                                bits = TextStyle.CHARACTER_ATTRIBUTE_BOLD;
                                                setOrClear = false;
                                                break;
                                            case 24: // No underline.
                                                bits = TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE;
                                                setOrClear = false;
                                                break;
                                            case 25: // No blink.
                                                bits = TextStyle.CHARACTER_ATTRIBUTE_BLINK;
                                                setOrClear = false;
                                                break;
                                            case 27: // Positive image.
                                                bits = TextStyle.CHARACTER_ATTRIBUTE_INVERSE;
                                                setOrClear = false;
                                                break;
                                        }
                                        if (reverse && !setOrClear) {
                                            // Reverse attributes in rectangular area ignores non-(1,4,5,7) bits.
                                        } else {
                                            mScreen.setOrClearEffect(bits, setOrClear, reverse, isDecsetInternalBitSet(DECSET_BIT_RECTANGULAR_CHANGEATTRIBUTE),
                                                effectiveLeftMargin, effectiveRightMargin, top, left, bottom, right);
                                        }
                                    }
                                } else {
                                    // Do nothing.
                                }
                                break;
                            default:
                                unknownSequence(b);
                        }
                        break;
                    case ESC_CSI_DOUBLE_QUOTE:
                        if (b == 'p') {
                            // DECSCL, set the conformance level, http://www.vt100.net/docs/vt510-rm/DECSCL.
                            // Like xterm this is a soft reset. The second argument selects 7-bit or 8-bit controls,
                            // the controls are always 7-bit here, so it is ignored.
                            int level = getArg0(0);
                            if (level >= 61 && level <= 65) {
                                reset();
                                mConformanceLevel = level;
                            }
                        } else if (b == 'q') {
                            // http://www.vt100.net/docs/vt510-rm/DECSCA
                            int arg = getArg0(0);
                            if (arg == 0 || arg == 2) {
                                // DECSED and DECSEL can erase characters.
                                mEffect &= ~TextStyle.CHARACTER_ATTRIBUTE_PROTECTED;
                                mProtectedMode = PROTECTED_MODE_DEC;
                            } else if (arg == 1) {
                                // DECSED and DECSEL cannot erase characters.
                                mEffect |= TextStyle.CHARACTER_ATTRIBUTE_PROTECTED;
                                mProtectedMode = PROTECTED_MODE_DEC;
                            } else {
                                unknownSequence(b);
                            }
                        } else {
                            unknownSequence(b);
                        }
                        break;
                    case ESC_CSI_SINGLE_QUOTE:
                        boolean inMargins = mCursorRow >= mTopMargin && mCursorRow < mBottomMargin
                            && mCursorCol >= mLeftMargin && mCursorCol < mRightMargin;
                        int regionRows = mBottomMargin - mTopMargin;
                        if (b == '}') { // Insert Ps Column(s) (default = 1) (DECIC), VT420 and up.
                            if (inMargins && isConformanceLevelAtLeast(4)) {
                                int columnsAfterCursor = mRightMargin - mCursorCol;
                                int columnsToInsert = Math.min(getArg0(1), columnsAfterCursor);
                                int columnsToMove = columnsAfterCursor - columnsToInsert;
                                mScreen.blockCopy(mCursorCol, mTopMargin, columnsToMove, regionRows, mCursorCol + columnsToInsert, mTopMargin);
                                blockClear(mCursorCol, mTopMargin, columnsToInsert, regionRows);
                            }
                        } else if (b == '~') { // Delete Ps Column(s) (default = 1) (DECDC), VT420 and up.
                            if (inMargins && isConformanceLevelAtLeast(4)) {
                                int columnsAfterCursor = mRightMargin - mCursorCol;
                                int columnsToDelete = Math.min(getArg0(1), columnsAfterCursor);
                                int columnsToMove = columnsAfterCursor - columnsToDelete;
                                mScreen.blockCopy(mCursorCol + columnsToDelete, mTopMargin, columnsToMove, regionRows, mCursorCol, mTopMargin);
                                blockClear(mCursorCol + columnsToMove, mTopMargin, columnsToDelete, regionRows);
                            }
                        } else {
                            unknownSequence(b);
                        }
                        break;
                    case ESC_PERCENT:
                        break;
                    case ESC_OSC:
                        receiveOsc(b);
                        break;
                    case ESC_OSC__ESC:
                        receiveOscEsc(b);
                        break;
                    case ESC_DCS:
                        doDcs(b);
                        break;
                    case ESC_CSI_QUESTIONMARK_ARG_DOLLAR:
                        if (b == 'p' && !isConformanceLevelAtLeast(3)) {
                            // DECRQM is from VT level 3.
                            unknownSequence(b);
                        } else if (b == 'p') {
                            // Request DEC private mode (DECRQM).
                            int mode = getArg0(0);
                            int value = decPrivateModeValue(mode);
                            if (value == 0) Logger.logError(mClient, LOG_TAG, "Got DECRQM for unrecognized private DEC mode=" + mode);
                            mSession.write(String.format(Locale.US, "\033[?%d;%d$y", mode, value));
                        } else {
                            unknownSequence(b);
                        }
                        break;
                    case ESC_CSI_ARGS_SPACE:
                        int arg = getArg0(0);
                        switch (b) {
                            case 'q': // "${CSI}${STYLE} q" - set cursor style (http://www.vt100.net/docs/vt510-rm/DECSCUSR).
                                switch (arg) {
                                    case 0: // Back to the default style chosen by the user.
                                        setCursorStyle();
                                        mCursorStyleRequested = false;
                                        mCursorBlinkRequested = null;
                                        mCursorBlinkState = true;
                                        break;
                                    case 1:
                                        applyCursorStyle(TERMINAL_CURSOR_STYLE_BLOCK, true);
                                        break;
                                    case 2:
                                        applyCursorStyle(TERMINAL_CURSOR_STYLE_BLOCK, false);
                                        break;
                                    case 3:
                                        applyCursorStyle(TERMINAL_CURSOR_STYLE_UNDERLINE, true);
                                        break;
                                    case 4:
                                        applyCursorStyle(TERMINAL_CURSOR_STYLE_UNDERLINE, false);
                                        break;
                                    case 5:
                                        applyCursorStyle(TERMINAL_CURSOR_STYLE_BAR, true);
                                        break;
                                    case 6:
                                        applyCursorStyle(TERMINAL_CURSOR_STYLE_BAR, false);
                                        break;
                                    default:
                                        break;
                                }
                                break;
                            case 't':
                            case 'u':
                                // Set margin-bell volume - ignore.
                                break;
                            default:
                                unknownSequence(b);
                        }
                        break;
                    case ESC_CSI_ARGS_ASTERIX:
                        int attributeChangeExtent = getArg0(0);
                        if (b == 'x' && (attributeChangeExtent >= 0 && attributeChangeExtent <= 2)) {
                            // Select attribute change extent (DECSACE - http://www.vt100.net/docs/vt510-rm/DECSACE).
                            setDecsetinternalBit(DECSET_BIT_RECTANGULAR_CHANGEATTRIBUTE, attributeChangeExtent == 2);
                            mAttributeChangeExtent = attributeChangeExtent;
                        } else if (b == 'y') {
                            // Request checksum of rectangular area, DECRQCRA. The page argument is ignored.
                            // Coordinates are relative to the margins in origin mode, like CUP.
                            boolean rqOrigin = isDecsetInternalBitSet(DECSET_BIT_ORIGIN_MODE);
                            int rqRowOffset = originRowOffset();
                            int rqColOffset = originColOffset();
                            int rqMaxRow = rqOrigin ? mBottomMargin : mRows;
                            int rqMaxCol = rqOrigin ? mRightMargin : mColumns;
                            int rqTop = rqRowOffset + Math.max(1, getArg(2, 1, true));
                            int rqLeft = rqColOffset + Math.max(1, getArg(3, 1, true));
                            int rqBottom = Math.min(rqMaxRow, rqRowOffset + getArg(4, rqMaxRow - rqRowOffset, true));
                            int rqRight = Math.min(rqMaxCol, rqColOffset + getArg(5, rqMaxCol - rqColOffset, true));
                            int rqSum = sumOfCellsInRect(rqTop - 1, rqLeft - 1, rqBottom, rqRight);
                            // The reply is the negated 16 bit sum, as on DEC terminals.
                            mSession.write(String.format(Locale.US, "\033P%d!~%04X\033\\", getArg(0, 0, false), (0x10000 - (rqSum & 0xFFFF)) & 0xFFFF));
                        } else {
                            unknownSequence(b);
                        }
                        break;
                    default:
                        unknownSequence(b);
                        break;
                }
                if (!mContinueSequence) mEscapeState = ESC_NONE;
                break;
        }
    }



    /**
     * Do {@link #ESC_DCS}. Check its docs for more info.
     */
    void doDcs(final int b) {
        mDcsHandler.doDcs(b);
    }

    public void clearDcsTypeVariables() {
        mDcsHandler.clearDcsTypeVariables();
    }



    public void startIfSixelDcs() {
        mDcsHandler.startIfSixelDcs();
    }

    public static boolean isSixelBackgroundTransparent(int p2) {
        return p2 < 0 || p2 == 1;
    }

    public int[] getSixelDcsSetupArgs(String dcs, int index) {
        return mDcsHandler.getSixelDcsSetupArgs(dcs, index);
    }

    public boolean processSixelDcs(String dcs) {
        return mDcsHandler.processSixelDcs(dcs);
    }



    public int nextTabStop(int numTabs) {
        return mScreenController.nextTabStop(numTabs);
    }

    /**
     * Process byte while in the {@link #ESC_CSI_UNSUPPORTED_PARAMETER_BYTE} or
     * {@link #ESC_CSI_UNSUPPORTED_INTERMEDIATE_BYTE} escape state.
     *
     * Parse unsupported parameter, intermediate and final bytes but ignore them.
     *
     * > For Control Sequence Introducer, ... the ESC [ is followed by
     * > - any number (including none) of "parameter bytes" in the range 0x30–0x3F (ASCII 0–9:;<=>?),
     * > - then by any number of "intermediate bytes" in the range 0x20–0x2F (ASCII space and !"#$%&'()*+,-./),
     * > - then finally by a single "final byte" in the range 0x40–0x7E (ASCII @A–Z[\]^_`a–z{|}~).
     *
     * - https://en.wikipedia.org/wiki/ANSI_escape_code#Control_Sequence_Introducer_commands
     * - https://invisible-island.net/xterm/ecma-48-parameter-format.html#section5.4
     */
    void doCsiUnsupportedParameterOrIntermediateByte(int b) {
        mCsiDispatcher.doCsiUnsupportedParameterOrIntermediateByte(b);
    }

    /** Process byte while in the {@link #ESC_CSI_QUESTIONMARK} escape state. */
    void doCsiQuestionMark(int b) {
        mCsiDispatcher.doCsiQuestionMark(b);
    }

    /**
     * The state of a DEC private mode as DECRQM reports it: 1 is set, 2 is reset, 3 is permanently set,
     * 4 is permanently reset and 0 is not recognized.
     */
    public int decPrivateModeValue(int mode) {
        return mModeController.decPrivateModeValue(mode);
    }

    public void doDecSetOrReset(boolean setting, int externalBit) {
        mModeController.doDecSetOrReset(setting, externalBit);
    }

    void doCsiBiggerThan(int b) {
        mCsiDispatcher.doCsiBiggerThan(b);
    }

    void startEscapeSequence() {
        mEscDispatcher.startEscapeSequence();
    }

    public void doLinefeed() {
        mScreenController.doLinefeed();
    }

    public void continueSequence(int state) {
        mEscDispatcher.continueSequence(state);
    }

    void doEscPound(int b) {
        mEscDispatcher.doEscPound(b);
    }

    /** Encountering a character in the {@link #ESC} state. */
    void doEsc(int b) {
        mEscDispatcher.doEsc(b);
    }

    /** DECSC save cursor - http://www.vt100.net/docs/vt510-rm/DECSC . See {@link #restoreCursor()}. */
    public void saveCursor() {
        mEscDispatcher.saveCursor();
    }

    /** DECRS restore cursor - http://www.vt100.net/docs/vt510-rm/DECRC. See {@link #saveCursor()}. */
    public void restoreCursor() {
        mEscDispatcher.restoreCursor();
    }

    /** Following a CSI - Control Sequence Introducer, "\033[". {@link #ESC_CSI}. */
    void doCsi(int b) {
        mCsiDispatcher.doCsi(b);
    }

    /** Select Graphic Rendition (SGR) - see http://en.wikipedia.org/wiki/ANSI_escape_code#graphics. */
    public void selectGraphicRendition() {
        mSgrFeature.selectGraphicRendition();
    }



    /**
     * Receive {@link #ESC_APC}. Check its docs for more info.
     */
    void receiveApc(final int b) {
        mApcHandler.receiveApc(b);
    }

    /**
     * Receive {@link #ESC_APC__ESC}. Check its docs for more info.
     */
    void receiveApcEsc(final int b) {
        mApcHandler.receiveApcEsc(b);
    }

    /**
     * Clear {@link #ESC_APC} type variables.
     */
    public void clearApcTypeVariables() {
        mApcHandler.clearApcTypeVariables();
    }

    /**
     * Do {@link #ESC_APC}. Check its docs for more info.
     */
    void doApc() {
        mApcHandler.doApc();
    }




    /**
     * Receive {@link #ESC_OSC}. Check its docs for more info.
     */
    void receiveOsc(final int b) {
        mOscHandler.receiveOsc(b);
    }

    /**
     * Receive {@link #ESC_OSC__ESC}. Check its docs for more info.
     */
    void receiveOscEsc(final int b) {
        mOscHandler.receiveOscEsc(b);
    }

    /**
     * Set {@link #ESC_OSC} type variables.
     */
    public void setOscTypeVariables() {
        mOscHandler.setOscTypeVariables();
    }

    /**
     * Clear {@link #ESC_OSC} type variables.
     */
    public void clearOscTypeVariables() {
        mOscHandler.clearOscTypeVariables();
    }

    /**
     * Do {@link #ESC_OSC}. Check its docs for more info.
     *
     * This handles Set Text Parameters commands.
     *
     * The `bellOrStringTerminator` defines whether `OSC` command terminated with a `BEL` or `ST`.
     */
    public void doOsc(String bellOrStringTerminator) {
        mOscHandler.doOsc(bellOrStringTerminator);
    }

    public void blockClear(int sx, int sy, int w) {
        mScreenController.blockClear(sx, sy, w);
    }

    /**
     * True if an erase must not change the cell. Like xterm, the selective erases DECSED and DECSEL keep the cells with
     * either kind of protection, while ED, EL and ECH only keep the cells with ISO protection. DECSCA protection is
     * only for the selective erases.
     */
    public boolean isCellProtectedFromErase(int row, int col, boolean selectiveErase) {
        return mScreenController.isCellProtectedFromErase(row, col, selectiveErase);
    }

    /** Erases like {@link #blockClear(int, int, int, int)} for ED, EL and ECH, the cells with ISO protection stay. */
    public void eraseBlock(int sx, int sy, int w, int h) {
        mScreenController.eraseBlock(sx, sy, w, h);
    }

    public void blockClear(int sx, int sy, int w, int h) {
        mScreenController.blockClear(sx, sy, w, h);
    }

    public long getStyle() {
        return mSgrFeature.getStyle();
    }

    /** The color of the underline of the text that is written now as opaque ARGB, or 0 for the foreground color. */
    public int currentUnderlineColor() {
        return mSgrFeature.currentUnderlineColor();
    }

    /** "CSI P_m h" for set or "CSI P_m l" for reset ANSI mode. */
    public void doSetMode(boolean newValue) {
        mModeController.doSetMode(newValue);
    }

    /**
     * NOTE: The parameters of this function respect the {@link #DECSET_BIT_ORIGIN_MODE}. Use
     * {@link #setCursorRowCol(int, int)} for absolute pos.
     */
    public void setCursorPosition(int x, int y) {
        mScreenController.setCursorPosition(x, y);
    }

    public void scrollDownOneLine() {
        mScreenController.scrollDownOneLine();
    }

    /**
     * Process the next ASCII character of a parameter.
     *
     * <p>You must use the ; character to separate parameters and : to separate sub-parameters.
     *
     * <p>Parameter characters modify the action or interpretation of the sequence. Originally
     * you can use up to 16 parameters per sequence, but following at least xterm and alacritty
     * we use a common space for parameters and sub-parameters, allowing 32 in total.
     *
     * <p>All parameters are unsigned, positive decimal integers, with the most significant
     * digit sent first. Any parameter greater than 9999 (decimal) is set to 9999
     * (decimal). If you do not specify a value, a 0 value is assumed. A 0 value
     * or omitted parameter indicates a default value for the sequence. For most
     * sequences, the default value is 1.
     *
     * <p>References:
     * <a href="https://vt100.net/docs/vt510-rm/chapter4.html#S4.3.3">VT510 Video Terminal Programmer Information: Control Sequences</a>
     * <a href="https://github.com/alacritty/vte/issues/22">alacritty/vte: Implement colon separated CSI parameters</a>
     * */
    public void parseArg(int b) {
        mCsiDispatcher.parseArg(b);
    }

    public int getArg0(int defaultValue) {
        return mCsiDispatcher.getArg0(defaultValue);
    }

    public int getArg1(int defaultValue) {
        return mCsiDispatcher.getArg1(defaultValue);
    }

    public int getArg(int index, int defaultValue, boolean treatZeroAsDefault) {
        return mCsiDispatcher.getArg(index, defaultValue, treatZeroAsDefault);
    }



    /** Collect code point in {@link #mTerminalControlArgs}. */
    public boolean collectTerminalControlArgs(int b) {
        return mCsiDispatcher.collectTerminalControlArgs(b);
    }

    /** Clear {@link #mTerminalControlArgs}. */
    public void clearTerminalControlArgs() {
        mCsiDispatcher.clearTerminalControlArgs();
    }

    /**
     * Ensure enough capacity for {@link #mTerminalControlArgs} to prevent repeated reallocation of
     * memory and copying as more data is received and appended, like with `append(char)`.
     *
     * The default capacity for {@link #mTerminalControlArgs} is defined by
     * {@link #TERMINAL_CONTROL_ARGS__INITIAL_CAPACITY}.
     *
     * By default, if `StringBuilder` reaches capacity, it sets new capacity to `(oldCapacity * 2) + 2`.
     * So if initial capacity is `16`, and data to be received is 1024 bytes, then 6 reallocations
     * will be done, so command processors should
     * - https://cs.android.com/android/platform/superproject/+/android-16.0.0_r1:libcore/ojluni/src/main/java/java/lang/AbstractStringBuilder.java;l=758
     * - https://cs.android.com/android/platform/superproject/+/android-16.0.0_r1:libcore/ojluni/src/main/java/java/lang/AbstractStringBuilder.java;l=183
     * - https://cs.android.com/android/platform/superproject/+/android-16.0.0_r1:libcore/ojluni/src/main/java/java/lang/AbstractStringBuilder.java;l=210
     *
     * See also {@link StringBuilder#ensureCapacity(int)}.
     *
     * @param capacity The new capacity.
     */
    public void ensureTerminalControlArgsCapacity(int capacity) {
        mCsiDispatcher.ensureTerminalControlArgsCapacity(capacity);
    }

    /**
     * Set {@link #mTerminalControlArgsMaxLength} in case a command expects a larger input.
     *
     * @param length The new max length.
     */
    public void setTerminalControlArgsMaxLength(int length) {
        mCsiDispatcher.setTerminalControlArgsMaxLength(length);
    }





    public void unimplementedSequence(int b) {
        mCsiDispatcher.unimplementedSequence(b);
    }

    public void unknownSequence(int b) {
        mCsiDispatcher.unknownSequence(b);
    }

    public void unknownParameter(int parameter) {
        mCsiDispatcher.unknownParameter(parameter);
    }

    public void logError(String errorType) {
        mCsiDispatcher.logError(errorType);
    }

    public void finishSequenceAndLogError(String error) {
        mCsiDispatcher.finishSequenceAndLogError(error);
    }

    public void finishSequence() {
        mCsiDispatcher.finishSequence();
    }

    /**
     * Send a Unicode code point to the screen.
     *
     * @param codePoint The code point of the character to display
     */
    public void emitCodePoint(int codePoint) {
        mScreenWriter.emitCodePoint(codePoint);
    }

    /**
     * Shows text that the keyboard sent while the terminal does local echo (SRM reset). It is written directly to the
     * screen without going through the control sequence parser, so it cannot disturb a partial UTF-8 or escape sequence
     * that is arriving from the pty at the same time.
     */
    public void appendLocalEcho(String text) {
        mLocalEchoHandler.appendLocalEcho(text);
    }

    public boolean wideDisplayCharacterStartingAt(int row, int column) {
        return mScreenWriter.wideDisplayCharacterStartingAt(row, column);
    }

    public void eraseLastLocalEchoCharacter() {
        mLocalEchoHandler.eraseLastLocalEchoCharacter();
    }

    /** Draws an already decoded and character set translated code point at the cursor. */
    public void writeCodePointToScreen(int codePoint) {
        mScreenWriter.writeCodePointToScreen(codePoint);
    }

    /**
     * Backspace (BS, ^H). Moves left, and to the end of the previous row when the cursor is at the left margin and that
     * row was wrapped, as xterm does. The reverse-wrap modes use the CUB implementation below.
     */
    void backspace() {
        mScreenController.backspace();
    }

    /**
     * Moves to the next tab stop. In the more fix mode of xterm, DECSET 41, a tab that follows text up to the right
     * edge first wraps to the next line. Curses depends on it when it draws to the end of a row and then tabs.
     */
    public void tabToNextStop() {
        mScreenController.tabToNextStop();
    }

    /** Go to the left margin, or to the screen edge when left of the margin and origin mode is off. */
    public void carriageReturn() {
        mScreenController.carriageReturn();
    }

    /** Rows above the origin, which is not zero only in origin mode. */
    public int originRowOffset() {
        return mScreenController.originRowOffset();
    }

    /** Columns left of the origin, which is not zero only in origin mode. */
    public int originColOffset() {
        return mScreenController.originColOffset();
    }

    /**
     * Sum of the code points of the cells in a rectangle, as DECRQCRA reports it.
     * Rows and columns are zero based and the end bounds are exclusive.
     */
    int sumOfCellsInRect(int top, int left, int bottom, int right) {
        return mScreenController.sumOfCellsInRect(top, left, bottom, right);
    }

    /**
     * Move the cursor backward the way xterm does, see CursorBack in xterm cursor.c.
     * Reverse wrap-around needs autowrap. Mode 45 wraps only to lines that were wrapped,
     * mode 1045 wraps to any line, and from the top margin to the bottom margin.
     */
    public void cursorBack(int n) {
        mScreenController.cursorBack(n);
    }

    public void setCursorRow(int row) {
        mScreenController.setCursorRow(row);
    }

    public void setCursorCol(int col) {
        mScreenController.setCursorCol(col);
    }

    /** Set the cursor mode, but limit it to margins if {@link #DECSET_BIT_ORIGIN_MODE} is enabled. */
    public void setCursorColRespectingOriginMode(int col) {
        mScreenController.setCursorColRespectingOriginMode(col);
    }

    /** TODO: Better name, distinguished from {@link #setCursorPosition(int, int)} by not regarding origin mode. */
    public void setCursorRowCol(int row, int col) {
        mScreenController.setCursorRowCol(row, col);
    }

    public int getScrollCounter() {
        return mScrollCounter;
    }

    public void clearScrollCounter() {
        mScrollCounter = 0;
    }

    public boolean isAutoScrollDisabled() {
        return mAutoScrollDisabled;
    }

    public void toggleAutoScrollDisabled() {
        mAutoScrollDisabled = !mAutoScrollDisabled;
    }



    public int getTopRow() {
        return mTopRow;
    }

    public void setTopRow(int topRow) {
        mTopRow = topRow;
    }


    /** Reset terminal state so user can interact with it regardless of present state. */
    public void reset() {
        final boolean columnModeChanged = mColumnMode != COLUMN_MODE_VIEW;
        mColumnMode = COLUMN_MODE_VIEW;
        mAllow80To132 = false;
        setCursorStyle();
        mCursorBlinkRequested = null;
        mCursorStyleRequested = false;
        mCursorBlinkState = true;
        mArgIndex = 0;
        mContinueSequence = false;
        mEscapeState = ESC_NONE;
        mInsertMode = false;
        mLinefeedMode = false;
        mKeyboardLocked = false;
        mLocalEcho = false;
        mProtectedMode = PROTECTED_MODE_OFF;
        mAttributeChangeExtent = 0;
        setGraphemeClusters(true);
        mSavedDecModes.clear();
        mEffect = 0;
        mRememberedDecModes = 0;
        mTopMargin = mLeftMargin = 0;
        mBottomMargin = mRows;
        mRightMargin = mColumns;
        mAboutToAutoWrap = false;
        mForeColor = mSavedStateMain.mSavedForeColor = mSavedStateAlt.mSavedForeColor = TextStyle.COLOR_INDEX_FOREGROUND;
        mBackColor = mSavedStateMain.mSavedBackColor = mSavedStateAlt.mSavedBackColor = TextStyle.COLOR_INDEX_BACKGROUND;
        mUnderlineColor = mSavedStateMain.mSavedUnderlineColor = mSavedStateAlt.mSavedUnderlineColor = TextStyle.COLOR_INDEX_FOREGROUND;
        mUnderlineStyle = mSavedStateMain.mSavedUnderlineStyle = mSavedStateAlt.mSavedUnderlineStyle = 0;
        setDefaultTabStops();

        mUseLineDrawingG0 = mUseLineDrawingG1 = false;
        mUseLineDrawingUsesG0 = true;

        mSavedStateMain.mSavedCursorRow = mSavedStateMain.mSavedCursorCol = mSavedStateMain.mSavedEffect = mSavedStateMain.mSavedDecFlags = 0;
        mSavedStateAlt.mSavedCursorRow = mSavedStateAlt.mSavedCursorCol = mSavedStateAlt.mSavedEffect = mSavedStateAlt.mSavedDecFlags = 0;
        mSavedStateMain.mSavedAboutToAutoWrap = mSavedStateAlt.mSavedAboutToAutoWrap = false;
        mCurrentDecSetFlags = 0;
        // Initial wrap-around is not accurate but makes terminal more useful, especially on a small screen:
        setDecsetinternalBit(DECSET_BIT_AUTOWRAP, true);
        setDecsetinternalBit(DECSET_BIT_CURSOR_ENABLED, true);
        mSavedDecSetFlags = mSavedStateMain.mSavedDecFlags = mSavedStateAlt.mSavedDecFlags = mCurrentDecSetFlags;

        // XXX: Should we set terminal driver back to IUTF8 with termios?
        mParser.reset();

        mColors.reset();
        mColors.resetSpecialColors();
        mSession.onColorsChanged();

        clearTerminalControlArgs();
        clearOscTypeVariables();
        mITermImage = null;

        if (columnModeChanged) {
            resizeTo(effectiveColumns(mViewColumns), mRows);
            mSession.onEmulatorResized(mColumns, mRows, mCellWidthPixels, mCellHeightPixels);
        }
    }

    public String getSelectedText(int x1, int y1, int x2, int y2) {
        return mScreen.getSelectedText(x1, y1, x2, y2);
    }

    /** Get the terminal session's title (null if not set). */
    public String getTitle() {
        return mTitle;
    }

    /** Change the terminal session's title. */
    public void setTitle(String newTitle) {
        String oldTitle = mTitle;
        mTitle = newTitle;
        if (!Objects.equals(oldTitle, newTitle)) {
            mSession.titleChanged(oldTitle, newTitle);
        }
    }

    /** If DECSET 2004 is set, prefix paste with "\033[200~" and suffix with "\033[201~". */
    public void paste(String text) {
        // First: Always remove escape key and C1 control characters [0x80,0x9F]:
        text = text.replaceAll("(\u001B|[\u0080-\u009F])", "");
        // Second: Replace all newlines (\n) or CRLF (\r\n) with carriage returns (\r).
        text = text.replaceAll("\r?\n", "\r");

        // Then: Implement bracketed paste mode if enabled:
        boolean bracketed = isDecsetInternalBitSet(DECSET_BIT_BRACKETED_PASTE_MODE);
        if (bracketed) mSession.write("\033[200~");
        mSession.write(text);
        if (bracketed) mSession.write("\033[201~");
    }

    @Override
    public String toString() {
        return "TerminalEmulator[size=" + mScreen.mColumns + "x" + mScreen.mScreenRows + ", margins={" + mTopMargin + "," + mRightMargin + "," + mBottomMargin
            + "," + mLeftMargin + "}]";
    }

}