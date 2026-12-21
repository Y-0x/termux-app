package com.termux.terminal;

import android.annotation.SuppressLint;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * A terminal session, consisting of a process coupled to a terminal interface.
 * <p>
 * The subprocess will be executed by the constructor, and when the size is made known by a call to
 * {@link #updateSize(int, int, int, int)} terminal emulation will begin and threads will be spawned to handle the subprocess I/O.
 * All terminal emulation and callback methods will be performed on the main thread.
 * <p>
 * The child process may be exited forcefully by using the {@link #finishIfRunning()} method.
 * <p>
 * NOTE: The terminal session may outlive the EmulatorView, so be careful with callbacks!
 */
public final class TerminalSession extends TerminalOutput {

    private static final int MSG_NEW_INPUT = 1;
    private static final int MSG_PROCESS_EXITED = 4;
    private static final int MSG_INPUT_EOF = 5;
    private static final int MSG_PARSER_DONE = 6;

    /** Set on the main thread when the waiter saw the shell exit; the session ends after the pty output is drained. */
    private boolean mProcessExited;
    private int mPendingExitCode;
    private boolean mInputEof;
    private boolean mParserDone;
    private boolean mSessionFinished;
    /** Set by the waiter thread and read by the pty reader to drain output without waiting for every slave fd to close. */
    private volatile boolean mProcessExitSignalled;
    /** Self-pipe that wakes the reader when the direct child process exits. */
    private FileDescriptor mWakeupPipeRead;
    private FileDescriptor mWakeupPipeWrite;

    public final String mHandle = UUID.randomUUID().toString();

    volatile TerminalEmulator mEmulator;

    /**
     * A queue written to by the pty reader thread when the process outputs and read by the parser thread, which
     * feeds it to the terminal emulator.
     */
    final ByteQueue mProcessToTerminalIOQueue = new ByteQueue(64 * 1024);
    /**
     * A queue written to from the main thread due to user interaction, and read by another thread which forwards by
     * writing to the {@link #mTerminalFileDescriptor}.
     */
    final ByteQueue mTerminalToProcessIOQueue = new ByteQueue(4096);
    /** Buffer to write translate code points into utf8 before writing to mTerminalToProcessIOQueue */
    private final byte[] mUtf8InputBuffer = new byte[5];

    /** Callback which gets notified when a session finishes or changes title. */
    volatile TerminalSessionClient mClient;

    /** Client proxy passed to the emulator so its callbacks can be marshalled to the main thread. */
    private final TerminalSessionClient mEmulatorClient = new EmulatorClient();

    /** The pid of the shell process. 0 if not started and -1 if finished running. */
    int mShellPid;

    /** The exit status of the shell process. Only valid if ${@link #mShellPid} is -1. */
    int mShellExitStatus;

    /**
     * The file descriptor referencing the master half of a pseudo-terminal pair, resulting from calling
     * {@link JNI#createSubprocess(String, String, String[], String[], int[], int, int, int, int)}.
     */
    private int mTerminalFileDescriptor;

    /** Set by the application for user identification of session, not by terminal. */
    public String mSessionName;

    final Handler mMainThreadHandler = new MainThreadHandler();

    private final String mShellPath;
    private final String mCwd;
    private final String[] mArgs;
    private final String[] mEnv;
    private final Integer mTranscriptRows;


    private static final String LOG_TAG = "TerminalSession";

    public TerminalSession(String shellPath, String cwd, String[] args, String[] env, Integer transcriptRows, TerminalSessionClient client) {
        this.mShellPath = shellPath;
        this.mCwd = cwd;
        this.mArgs = args;
        this.mEnv = env;
        this.mTranscriptRows = transcriptRows;
        this.mClient = client;
    }

    /**
     * @param client The {@link TerminalSessionClient} interface implementation to allow
     *               for communication between {@link TerminalSession} and its client.
     */
    public void updateTerminalSessionClient(TerminalSessionClient client) {
        mClient = client;

        if (mEmulator != null)
            mEmulator.updateTerminalSessionClient(mEmulatorClient);
    }

    /** Inform the attached pty of the new size and reflow or initialize the emulator. */
    public void updateSize(int columns, int rows, int cellWidthPixels, int cellHeightPixels) {
        TerminalEmulator emulator = mEmulator;
        if (emulator == null) {
            initializeEmulator(columns, rows, cellWidthPixels, cellHeightPixels);
        } else {
            synchronized (emulator.getLock()) {
                JNI.setPtyWindowSize(mTerminalFileDescriptor, rows, emulator.effectiveColumns(columns), cellWidthPixels, cellHeightPixels);
                emulator.resize(columns, rows, cellWidthPixels, cellHeightPixels);
            }
        }
    }

    /** The terminal title as set through escape sequences or null if none set. */
    public String getTitle() {
        TerminalEmulator emulator = mEmulator;
        if (emulator == null) return null;
        synchronized (emulator.getLock()) {
            return emulator.getTitle();
        }
    }

    /**
     * Set the terminal emulator's window size and start terminal emulation.
     *
     * @param columns The number of columns in the terminal window.
     * @param rows    The number of rows in the terminal window.
     */
    public void initializeEmulator(int columns, int rows, int cellWidthPixels, int cellHeightPixels) {
        mEmulator = new TerminalEmulator(this, columns, rows, cellWidthPixels, cellHeightPixels, mTranscriptRows, mEmulatorClient);

        int[] processId = new int[1];
        mTerminalFileDescriptor = JNI.createSubprocess(mShellPath, mCwd, mArgs, mEnv, processId, rows, columns, cellWidthPixels, cellHeightPixels);
        mShellPid = processId[0];
        mClient.setTerminalShellPid(this, mShellPid);

        final FileDescriptor terminalFileDescriptorWrapped = wrapFileDescriptor(mTerminalFileDescriptor, mClient);
        try {
            FileDescriptor[] wakeupPipe = Os.pipe();
            mWakeupPipeRead = wakeupPipe[0];
            mWakeupPipeWrite = wakeupPipe[1];
        } catch (ErrnoException e) {
            mWakeupPipeRead = mWakeupPipeWrite = null;
            Logger.logWarn(mClient, LOG_TAG, "Failed to create pty wakeup pipe: " + e.getMessage());
        }

        new Thread("TermSessionInputReader[pid=" + mShellPid + "]") {
            @Override
            public void run() {
                try {
                    final byte[] buffer = new byte[4096];
                    if (mWakeupPipeRead == null) {
                        try (InputStream termIn = new FileInputStream(terminalFileDescriptorWrapped)) {
                            while (true) {
                                int read = termIn.read(buffer);
                                if (read <= 0) return;
                                if (!mProcessToTerminalIOQueue.write(buffer, 0, read)) return;
                            }
                        }
                    } else {
                        final StructPollfd ptyPoll = new StructPollfd();
                        ptyPoll.fd = terminalFileDescriptorWrapped;
                        ptyPoll.events = (short) (OsConstants.POLLIN | OsConstants.POLLHUP | OsConstants.POLLERR);
                        final StructPollfd wakePoll = new StructPollfd();
                        wakePoll.fd = mWakeupPipeRead;
                        wakePoll.events = (short) OsConstants.POLLIN;
                        final StructPollfd[] fds = {ptyPoll, wakePoll};
                        while (true) {
                            ptyPoll.revents = 0;
                            wakePoll.revents = 0;
                            pollFileDescriptors(fds, -1);
                            if (mProcessExitSignalled && (wakePoll.revents & (OsConstants.POLLIN | OsConstants.POLLHUP | OsConstants.POLLERR)) != 0) {
                                // The direct child exited. Drain bytes already buffered in the pty, then finish even if a
                                // background descendant still holds the slave fd open or keeps writing.
                                for (int drainRounds = 0; drainRounds < 64; drainRounds++) {
                                    ptyPoll.revents = 0;
                                    wakePoll.revents = 0;
                                    pollFileDescriptors(fds, 0);
                                    if ((ptyPoll.revents & (OsConstants.POLLIN | OsConstants.POLLHUP | OsConstants.POLLERR)) == 0) return;
                                    int read = Os.read(terminalFileDescriptorWrapped, buffer, 0, buffer.length);
                                    if (read <= 0) return;
                                    if (!mProcessToTerminalIOQueue.write(buffer, 0, read)) return;
                                }
                                return;
                            }
                            if ((ptyPoll.revents & (OsConstants.POLLIN | OsConstants.POLLHUP | OsConstants.POLLERR)) != 0) {
                                int read = Os.read(terminalFileDescriptorWrapped, buffer, 0, buffer.length);
                                if (read <= 0) return;
                                if (!mProcessToTerminalIOQueue.write(buffer, 0, read)) return;
                            }
                        }
                    }
                } catch (Exception e) {
                    // Ignore, just shutting down.
                } finally {
                    mProcessToTerminalIOQueue.close();
                    mMainThreadHandler.sendEmptyMessage(MSG_INPUT_EOF);
                }
            }
        }.start();

        new Thread("TermSessionParser[pid=" + mShellPid + "]") {
            @Override
            public void run() {
                final byte[] buffer = new byte[64 * 1024];
                try {
                    while (true) {
                        int bytesRead = mProcessToTerminalIOQueue.read(buffer, true);
                        if (bytesRead == -1) return;
                        if (bytesRead == 0) continue;
                        TerminalEmulator emulator = mEmulator;
                        if (emulator == null) return;
                        synchronized (emulator.getLock()) {
                            emulator.append(buffer, bytesRead);
                        }
                        mMainThreadHandler.removeMessages(MSG_NEW_INPUT);
                        mMainThreadHandler.sendEmptyMessage(MSG_NEW_INPUT);
                    }
                } catch (Exception e) {
                    Logger.logWarn(mClient, LOG_TAG, "Terminal parser failed: " + e.getMessage());
                } finally {
                    mMainThreadHandler.sendEmptyMessage(MSG_PARSER_DONE);
                }
            }
        }.start();

        new Thread("TermSessionOutputWriter[pid=" + mShellPid + "]") {
            @Override
            public void run() {
                final byte[] buffer = new byte[4096];
                try {
                    while (true) {
                        int bytesToWrite = mTerminalToProcessIOQueue.read(buffer, true);
                        if (bytesToWrite == -1) return;
                        int offset = 0;
                        while (offset < bytesToWrite) {
                            int written = Os.write(terminalFileDescriptorWrapped, buffer, offset, bytesToWrite - offset);
                            if (written <= 0) return;
                            offset += written;
                        }
                    }
                } catch (Exception e) {
                    // Ignore.
                }
            }
        }.start();

        new Thread("TermSessionWaiter[pid=" + mShellPid + "]") {
            @Override
            public void run() {
                int processExitCode = JNI.waitFor(mShellPid);
                mProcessExitSignalled = true;
                wakeInputReader();
                mMainThreadHandler.sendMessage(mMainThreadHandler.obtainMessage(MSG_PROCESS_EXITED, processExitCode));
            }
        }.start();

    }

    /** Write data to the shell process. */
    @Override
    public void write(byte[] data, int offset, int count) {
        if (mShellPid > 0) mTerminalToProcessIOQueue.write(data, offset, count);
    }

    /** Write the Unicode code point to the terminal encoded in UTF-8. */
    public void writeCodePoint(boolean prependEscape, int codePoint) {
        if (codePoint > 1114111 || (codePoint >= 0xD800 && codePoint <= 0xDFFF)) {
            // 1114111 (= 2**16 + 1024**2 - 1) is the highest code point, [0xD800,0xDFFF] is the surrogate range.
            throw new IllegalArgumentException("Invalid code point: " + codePoint);
        }

        int bufferPosition = 0;
        if (prependEscape) mUtf8InputBuffer[bufferPosition++] = 27;

        if (codePoint <= /* 7 bits */0b1111111) {
            mUtf8InputBuffer[bufferPosition++] = (byte) codePoint;
        } else if (codePoint <= /* 11 bits */0b11111111111) {
            /* 110xxxxx leading byte with leading 5 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b11000000 | (codePoint >> 6));
            /* 10xxxxxx continuation byte with following 6 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | (codePoint & 0b111111));
        } else if (codePoint <= /* 16 bits */0b1111111111111111) {
            /* 1110xxxx leading byte with leading 4 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b11100000 | (codePoint >> 12));
            /* 10xxxxxx continuation byte with following 6 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | ((codePoint >> 6) & 0b111111));
            /* 10xxxxxx continuation byte with following 6 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | (codePoint & 0b111111));
        } else { /* We have checked codePoint <= 1114111 above, so we have max 21 bits = 0b111111111111111111111 */
            /* 11110xxx leading byte with leading 3 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b11110000 | (codePoint >> 18));
            /* 10xxxxxx continuation byte with following 6 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | ((codePoint >> 12) & 0b111111));
            /* 10xxxxxx continuation byte with following 6 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | ((codePoint >> 6) & 0b111111));
            /* 10xxxxxx continuation byte with following 6 bits */
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | (codePoint & 0b111111));
        }
        write(mUtf8InputBuffer, 0, bufferPosition);
    }

    public TerminalEmulator getEmulator() {
        return mEmulator;
    }

    /** Notify the {@link #mClient} that the screen has changed. */
    protected void notifyScreenUpdate() {
        mClient.onTextChanged(this);
    }

    /** Reset state for terminal emulator state. */
    public void reset() {
        TerminalEmulator emulator = mEmulator;
        if (emulator != null) {
            synchronized (emulator.getLock()) {
                emulator.reset();
            }
        }
        notifyScreenUpdate();
    }

    /** Finish this terminal session by sending SIGKILL to the shell. */
    public void finishIfRunning() {
        if (isRunning()) {
            try {
                Os.kill(mShellPid, OsConstants.SIGKILL);
            } catch (ErrnoException e) {
                Logger.logWarn(mClient, LOG_TAG, "Failed sending SIGKILL: " + e.getMessage());
            }
        }
    }

    private static int pollFileDescriptors(StructPollfd[] fds, int timeout) throws ErrnoException {
        while (true) {
            try {
                return Os.poll(fds, timeout);
            } catch (ErrnoException e) {
                if (e.errno != OsConstants.EINTR) throw e;
            }
        }
    }

    private void wakeInputReader() {
        final FileDescriptor wakeupWrite = mWakeupPipeWrite;
        if (wakeupWrite != null) {
            try {
                Os.write(wakeupWrite, new byte[]{1}, 0, 1);
            } catch (Exception e) {
                // The reader already exited or the session is cleaning up.
            }
        }
    }

    /** Cleanup resources when the process exits. */
    void cleanupResources(int exitStatus) {
        synchronized (this) {
            mShellPid = -1;
            mShellExitStatus = exitStatus;
        }

        // Stop the reader and writer threads, and close the I/O streams
        mTerminalToProcessIOQueue.close();
        mProcessToTerminalIOQueue.close();
        JNI.close(mTerminalFileDescriptor);
        if (mWakeupPipeRead != null) {
            try {
                Os.close(mWakeupPipeRead);
            } catch (ErrnoException e) {
                // Ignore.
            }
            mWakeupPipeRead = null;
        }
        if (mWakeupPipeWrite != null) {
            try {
                Os.close(mWakeupPipeWrite);
            } catch (ErrnoException e) {
                // Ignore.
            }
            mWakeupPipeWrite = null;
        }
    }

    private void runOnMain(Runnable runnable) {
        if (Looper.myLooper() == Looper.getMainLooper()) runnable.run();
        else mMainThreadHandler.post(runnable);
    }

    @Override
    public void titleChanged(String oldTitle, String newTitle) {
        runOnMain(() -> mClient.onTitleChanged(TerminalSession.this));
    }

    public synchronized boolean isRunning() {
        return mShellPid != -1;
    }

    /** Only valid if not {@link #isRunning()}. */
    public synchronized int getExitStatus() {
        return mShellExitStatus;
    }

    @Override
    public void onCopyTextToClipboard(String text) {
        runOnMain(() -> mClient.onCopyTextToClipboard(TerminalSession.this, text));
    }

    @Override
    public void onPasteTextFromClipboard() {
        runOnMain(() -> mClient.onPasteTextFromClipboard(TerminalSession.this));
    }

    @Override
    public void onBell() {
        runOnMain(() -> mClient.onBell(TerminalSession.this));
    }

    @Override
    public void onColorsChanged() {
        runOnMain(() -> mClient.onColorsChanged(TerminalSession.this));
    }

    @Override
    public void onEmulatorResized(int columns, int rows, int cellWidthPixels, int cellHeightPixels) {
        JNI.setPtyWindowSize(mTerminalFileDescriptor, rows, columns, cellWidthPixels, cellHeightPixels);
    }

    public int getPid() {
        return mShellPid;
    }

    /** Returns the shell's working directory or null if it was unavailable. */
    public String getCwd() {
        if (mShellPid < 1) {
            return null;
        }
        try {
            final String cwdSymlink = String.format("/proc/%s/cwd/", mShellPid);
            String outputPath = new File(cwdSymlink).getCanonicalPath();
            String outputPathWithTrailingSlash = outputPath;
            if (!outputPath.endsWith("/")) {
                outputPathWithTrailingSlash += '/';
            }
            if (!cwdSymlink.equals(outputPathWithTrailingSlash)) {
                return outputPath;
            }
        } catch (IOException | SecurityException e) {
            Logger.logStackTraceWithMessage(mClient, LOG_TAG, "Error getting current directory", e);
        }
        return null;
    }

    private static FileDescriptor wrapFileDescriptor(int fileDescriptor, TerminalSessionClient client) {
        FileDescriptor result = new FileDescriptor();
        try {
            Field descriptorField;
            try {
                descriptorField = FileDescriptor.class.getDeclaredField("descriptor");
            } catch (NoSuchFieldException e) {
                // For desktop java:
                descriptorField = FileDescriptor.class.getDeclaredField("fd");
            }
            descriptorField.setAccessible(true);
            descriptorField.set(result, fileDescriptor);
        } catch (NoSuchFieldException | IllegalAccessException | IllegalArgumentException e) {
            Logger.logStackTraceWithMessage(client, LOG_TAG, "Error accessing FileDescriptor#descriptor private field", e);
            System.exit(1);
        }
        return result;
    }

    /**
     * Client proxy for the emulator, whose parser runs on its own thread. UI callbacks are posted to the main
     * thread while the parser and logging methods are called directly.
     */
    private final class EmulatorClient implements TerminalSessionClient {
        @Override
        public void onTextChanged(@NonNull TerminalSession changedSession) {
            mClient.onTextChanged(changedSession);
        }

        @Override
        public void onTitleChanged(@NonNull TerminalSession changedSession) {
            mClient.onTitleChanged(changedSession);
        }

        @Override
        public void onSessionFinished(@NonNull TerminalSession finishedSession) {
            mClient.onSessionFinished(finishedSession);
        }

        @Override
        public void onCopyTextToClipboard(@NonNull TerminalSession session, String text) {
            mClient.onCopyTextToClipboard(session, text);
        }

        @Override
        public void onPasteTextFromClipboard(@Nullable TerminalSession session) {
            mClient.onPasteTextFromClipboard(session);
        }

        @Override
        public void onBell(@NonNull TerminalSession session) {
            mClient.onBell(session);
        }

        @Override
        public void onColorsChanged(@NonNull TerminalSession session) {
            mClient.onColorsChanged(session);
        }

        @Override
        public void onTerminalCursorStateChange(boolean state) {
            runOnMain(() -> mClient.onTerminalCursorStateChange(state));
        }

        @Override
        public void setTerminalShellPid(@NonNull TerminalSession session, int pid) {
            mClient.setTerminalShellPid(session, pid);
        }

        @Override
        public Integer getTerminalCursorStyle() {
            return mClient.getTerminalCursorStyle();
        }

        @Override
        public void logError(String tag, String message) {
            mClient.logError(tag, message);
        }

        @Override
        public void logWarn(String tag, String message) {
            mClient.logWarn(tag, message);
        }

        @Override
        public void logInfo(String tag, String message) {
            mClient.logInfo(tag, message);
        }

        @Override
        public void logDebug(String tag, String message) {
            mClient.logDebug(tag, message);
        }

        @Override
        public void logVerbose(String tag, String message) {
            mClient.logVerbose(tag, message);
        }

        @Override
        public void logStackTraceWithMessage(String tag, String message, Exception e) {
            mClient.logStackTraceWithMessage(tag, message, e);
        }

        @Override
        public void logStackTrace(String tag, Exception e) {
            mClient.logStackTrace(tag, e);
        }
    }

    @SuppressLint("HandlerLeak")
    class MainThreadHandler extends Handler {

        private void finishSessionWhenReady() {
            if (mSessionFinished || !mProcessExited || !mInputEof || !mParserDone) return;
            mSessionFinished = true;

            final int exitCode = mPendingExitCode;
            cleanupResources(exitCode);

            String exitDescription = "\r\n[Process completed";
            if (exitCode > 0) {
                // Non-zero process exit.
                exitDescription += " (code " + exitCode + ")";
            } else if (exitCode < 0) {
                // Negated signal.
                exitDescription += " (signal " + (-exitCode) + ")";
            }
            exitDescription += " - press Enter]";

            byte[] bytesToWrite = exitDescription.getBytes(StandardCharsets.UTF_8);
            TerminalEmulator emulator = mEmulator;
            if (emulator != null) {
                synchronized (emulator.getLock()) {
                    emulator.append(bytesToWrite, bytesToWrite.length);
                }
            }
            notifyScreenUpdate();

            mClient.onSessionFinished(TerminalSession.this);
        }

        @Override
        public void handleMessage(Message msg) {
            if (mSessionFinished || mEmulator == null) return;
            if (msg.what == MSG_NEW_INPUT) {
                notifyScreenUpdate();
                return;
            }
            if (msg.what == MSG_PROCESS_EXITED) {
                mProcessExited = true;
                mPendingExitCode = (Integer) msg.obj;
                finishSessionWhenReady();
                return;
            }
            if (msg.what == MSG_INPUT_EOF) {
                mInputEof = true;
                finishSessionWhenReady();
                return;
            }
            if (msg.what == MSG_PARSER_DONE) {
                mParserDone = true;
                finishSessionWhenReady();
            }
        }

    }

}
