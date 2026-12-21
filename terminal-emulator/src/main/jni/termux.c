#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/syscall.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>

extern char** environ;
static char* empty_environment[] = { NULL };

#define TERMUX_UNUSED(x) x __attribute__((__unused__))
#ifdef __APPLE__
# define LACKS_PTSNAME_R
#endif

static char* jstring_to_utf8(JNIEnv* env, jstring java_string)
{
    if (!java_string) return NULL;

    jsize length = (*env)->GetStringLength(env, java_string);
    if (length < 0 || (size_t) length > (SIZE_MAX - 1) / 3) return NULL;

    const jchar* chars = (*env)->GetStringChars(env, java_string, NULL);
    if (!chars) return NULL;

    size_t capacity = (size_t) length * 3 + 1;
    char* result = (char*) malloc(capacity);
    if (!result) {
        (*env)->ReleaseStringChars(env, java_string, chars);
        return NULL;
    }

    size_t out = 0;
    for (jsize i = 0; i < length; ++i) {
        uint32_t code_point;
        jchar c = chars[i];

        if (c == 0) {
            free(result);
            (*env)->ReleaseStringChars(env, java_string, chars);
            return NULL;
        } else if (c >= 0xD800 && c <= 0xDBFF) {
            if (i + 1 < length && chars[i + 1] >= 0xDC00 && chars[i + 1] <= 0xDFFF) {
                code_point = 0x10000 + (((uint32_t) (c - 0xD800) << 10) | (uint32_t) (chars[++i] - 0xDC00));
            } else {
                code_point = 0xFFFD;
            }
        } else if (c >= 0xDC00 && c <= 0xDFFF) {
            code_point = 0xFFFD;
        } else {
            code_point = c;
        }

        if (code_point < 0x80) {
            result[out++] = (char) code_point;
        } else if (code_point < 0x800) {
            result[out++] = (char) (0xC0 | (code_point >> 6));
            result[out++] = (char) (0x80 | (code_point & 0x3F));
        } else if (code_point < 0x10000) {
            result[out++] = (char) (0xE0 | (code_point >> 12));
            result[out++] = (char) (0x80 | ((code_point >> 6) & 0x3F));
            result[out++] = (char) (0x80 | (code_point & 0x3F));
        } else {
            result[out++] = (char) (0xF0 | (code_point >> 18));
            result[out++] = (char) (0x80 | ((code_point >> 12) & 0x3F));
            result[out++] = (char) (0x80 | ((code_point >> 6) & 0x3F));
            result[out++] = (char) (0x80 | (code_point & 0x3F));
        }
    }

    result[out] = '\0';
    (*env)->ReleaseStringChars(env, java_string, chars);
    return result;
}

static size_t append_child_error(char* buffer, size_t pos, size_t capacity, const char* text)
{
    if (!text) return pos;
    while (*text && pos + 1 < capacity) buffer[pos++] = *text++;
    return pos;
}

static void write_child_error(const char* action, const char* value)
{
    char buffer[512];
    size_t pos = 0;
    pos = append_child_error(buffer, pos, sizeof(buffer), "termux: ");
    pos = append_child_error(buffer, pos, sizeof(buffer), action);
    pos = append_child_error(buffer, pos, sizeof(buffer), "(\"");
    pos = append_child_error(buffer, pos, sizeof(buffer), value);
    pos = append_child_error(buffer, pos, sizeof(buffer), "\")\n");

    size_t written = 0;
    while (written < pos) {
        ssize_t result = write(STDERR_FILENO, buffer + written, pos - written);
        if (result < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (result == 0) break;
        written += (size_t) result;
    }
}

static void reset_signal_handlers(void)
{
    struct sigaction action;
    memset(&action, 0, sizeof(action));
    action.sa_handler = SIG_DFL;
    sigemptyset(&action.sa_mask);

    for (int signal_number = 1; signal_number < 65; ++signal_number) {
        if (signal_number == SIGKILL || signal_number == SIGSTOP) continue;
        sigaction(signal_number, &action, NULL);
    }
}

static void close_extra_fds(void)
{
#ifdef __NR_close_range
    if (syscall(__NR_close_range, 3U, ~0U, 0) == 0) return;
#endif
    long max_fd = sysconf(_SC_OPEN_MAX);
    if (max_fd < 3) max_fd = 3;
    for (int fd = 3; fd < max_fd; ++fd) close(fd);
}

static int throw_runtime_exception(JNIEnv* env, char const* message)
{
    if ((*env)->ExceptionCheck(env)) return -1;

    jclass exClass = (*env)->FindClass(env, "java/lang/RuntimeException");
    if (!exClass) return -1;

    (*env)->ThrowNew(env, exClass, message);
    (*env)->DeleteLocalRef(env, exClass);
    return -1;
}

static unsigned short clamp_winsize_value(jint value)
{
    if (value <= 0) return 0;
    if (value > 65535) return 65535;
    return (unsigned short) value;
}

static unsigned short winsize_pixels(jint cells, jint cell_size)
{
    if (cells <= 0 || cell_size <= 0) return 0;
    int64_t pixels = (int64_t) cells * cell_size;
    if (pixels > 65535) return 65535;
    return (unsigned short) pixels;
}

static void free_string_array(char** strings)
{
    if (!strings) return;
    for (char** tmp = strings; *tmp; ++tmp) free(*tmp);
    free(strings);
}

static int create_subprocess(JNIEnv* env,
        char const* cmd,
        char const* cwd,
        char* const argv[],
        char** envp,
        int* pProcessId,
        jint rows,
        jint columns,
        jint cell_width,
        jint cell_height)
{
    int ptm = open("/dev/ptmx", O_RDWR | O_CLOEXEC);
    if (ptm < 0) return throw_runtime_exception(env, "Cannot open /dev/ptmx");

#ifdef LACKS_PTSNAME_R
    char* devname;
#else
    char devname[64];
#endif
    if (grantpt(ptm) || unlockpt(ptm) ||
#ifdef LACKS_PTSNAME_R
            (devname = ptsname(ptm)) == NULL
#else
            ptsname_r(ptm, devname, sizeof(devname))
#endif
       ) {
        close(ptm);
        return throw_runtime_exception(env, "Cannot grantpt()/unlockpt()/ptsname_r() on /dev/ptmx");
    }

    // Enable UTF-8 mode and disable flow control to prevent Ctrl+S from locking up the display.
    struct termios tios = {0};
    if (tcgetattr(ptm, &tios) != 0) {
        close(ptm);
        return throw_runtime_exception(env, "tcgetattr() failed on /dev/ptmx");
    }
    tios.c_iflag |= IUTF8;
    tios.c_iflag &= ~(IXON | IXOFF);
    if (tcsetattr(ptm, TCSANOW, &tios) != 0) {
        close(ptm);
        return throw_runtime_exception(env, "tcsetattr() failed on /dev/ptmx");
    }

    /** Set initial winsize. */
    struct winsize sz = {
        .ws_row = clamp_winsize_value(rows),
        .ws_col = clamp_winsize_value(columns),
        .ws_xpixel = winsize_pixels(columns, cell_width),
        .ws_ypixel = winsize_pixels(rows, cell_height)
    };
    if (ioctl(ptm, TIOCSWINSZ, &sz) != 0) {
        close(ptm);
        return throw_runtime_exception(env, "ioctl(TIOCSWINSZ) failed on /dev/ptmx");
    }

    pid_t pid = fork();
    if (pid < 0) {
        close(ptm);
        return throw_runtime_exception(env, "Fork failed");
    } else if (pid > 0) {
        *pProcessId = (int) pid;
        return ptm;
    } else {
        // Clear signals which the Android java process may have blocked:
        sigset_t signals_to_unblock;
        sigfillset(&signals_to_unblock);
        sigprocmask(SIG_UNBLOCK, &signals_to_unblock, 0);
        reset_signal_handlers();

        close(ptm);
        if (setsid() < 0) _exit(1);

        int pts = open(devname, O_RDWR | O_CLOEXEC);
        if (pts < 0) _exit(1);

        if (dup2(pts, 0) < 0 || dup2(pts, 1) < 0 || dup2(pts, 2) < 0) _exit(1);
        if (pts > 2) {
            close(pts);
        } else {
            int flags = fcntl(pts, F_GETFD);
            if (flags >= 0) fcntl(pts, F_SETFD, flags & ~FD_CLOEXEC);
        }

        close_extra_fds();

        environ = envp ? envp : empty_environment;

        if (chdir(cwd) != 0) {
            write_child_error("chdir", cwd);
            _exit(1);
        }
        char* default_argv[] = { (char*) cmd, NULL };
        execvp(cmd, argv ? argv : default_argv);
        // Show terminal output about failing exec() call:
        write_child_error("exec", cmd);
        _exit(1);
    }
}

JNIEXPORT jint JNICALL Java_com_termux_terminal_JNI_createSubprocess(
        JNIEnv* env,
        jclass TERMUX_UNUSED(clazz),
        jstring cmd,
        jstring cwd,
        jobjectArray args,
        jobjectArray envVars,
        jintArray processIdArray,
        jint rows,
        jint columns,
        jint cell_width,
        jint cell_height)
{
    if (!cmd || !cwd) return throw_runtime_exception(env, "Null command or working directory");
    if (!processIdArray || (*env)->GetArrayLength(env, processIdArray) < 1) {
        return throw_runtime_exception(env, "processId array must have at least one element");
    }

    char** argv = NULL;
    char** envp = NULL;
    char* cmd_cwd = NULL;
    char* cmd_utf8 = NULL;
    int procId = 0;

    jsize size = args ? (*env)->GetArrayLength(env, args) : 0;
    if (size > 0) {
        argv = (char**) calloc((size_t) size + 1, sizeof(char*));
        if (!argv) {
            throw_runtime_exception(env, "Couldn't allocate argv array");
            goto fail;
        }
        for (int i = 0; i < size; ++i) {
            jstring arg_java_string = (jstring) (*env)->GetObjectArrayElement(env, args, i);
            if (!arg_java_string) {
                throw_runtime_exception(env, "Null element in argv");
                goto fail;
            }
            char* arg_utf8 = jstring_to_utf8(env, arg_java_string);
            (*env)->DeleteLocalRef(env, arg_java_string);
            if (!arg_utf8) {
                throw_runtime_exception(env, "jstring_to_utf8() failed for argv");
                goto fail;
            }
            argv[i] = strdup(arg_utf8);
            free(arg_utf8);
            if (!argv[i]) {
                throw_runtime_exception(env, "strdup() failed for argv");
                goto fail;
            }
        }
    }

    size = envVars ? (*env)->GetArrayLength(env, envVars) : 0;
    if (size > 0) {
        envp = (char**) calloc((size_t) size + 1, sizeof(char*));
        if (!envp) {
            throw_runtime_exception(env, "malloc() for envp array failed");
            goto fail;
        }
        for (int i = 0; i < size; ++i) {
            jstring env_java_string = (jstring) (*env)->GetObjectArrayElement(env, envVars, i);
            if (!env_java_string) {
                throw_runtime_exception(env, "Null element in environment");
                goto fail;
            }
            char* env_utf8 = jstring_to_utf8(env, env_java_string);
            (*env)->DeleteLocalRef(env, env_java_string);
            if (!env_utf8) {
                throw_runtime_exception(env, "jstring_to_utf8() failed for env");
                goto fail;
            }
            envp[i] = strdup(env_utf8);
            free(env_utf8);
            if (!envp[i]) {
                throw_runtime_exception(env, "strdup() failed for env");
                goto fail;
            }
        }
    }

    cmd_cwd = jstring_to_utf8(env, cwd);
    cmd_utf8 = jstring_to_utf8(env, cmd);
    if (!cmd_cwd || !cmd_utf8) {
        throw_runtime_exception(env, "jstring_to_utf8() failed for command or working directory");
        goto fail;
    }
    int ptm = create_subprocess(env, cmd_utf8, cmd_cwd, argv, envp, &procId, rows, columns, cell_width, cell_height);
    free(cmd_cwd);
    free(cmd_utf8);
    free_string_array(argv);
    free_string_array(envp);
    if (ptm < 0) return -1;

    int* pProcId = (int*) (*env)->GetPrimitiveArrayCritical(env, processIdArray, NULL);
    if (!pProcId) {
        if (procId > 0) {
            kill(procId, SIGKILL);
            while (waitpid(procId, NULL, 0) == -1 && errno == EINTR) {}
        }
        close(ptm);
        return throw_runtime_exception(env, "JNI call GetPrimitiveArrayCritical(processIdArray, &isCopy) failed");
    }

    *pProcId = procId;
    (*env)->ReleasePrimitiveArrayCritical(env, processIdArray, pProcId, 0);

    return ptm;

fail:
    free(cmd_cwd);
    free(cmd_utf8);
    free_string_array(argv);
    free_string_array(envp);
    return -1;
}

JNIEXPORT void JNICALL Java_com_termux_terminal_JNI_setPtyWindowSize(JNIEnv* TERMUX_UNUSED(env), jclass TERMUX_UNUSED(clazz), jint fd, jint rows, jint cols, jint cell_width, jint cell_height)
{
    if (fd < 0) return;
    struct winsize sz = {
        .ws_row = clamp_winsize_value(rows),
        .ws_col = clamp_winsize_value(cols),
        .ws_xpixel = winsize_pixels(cols, cell_width),
        .ws_ypixel = winsize_pixels(rows, cell_height)
    };
    ioctl(fd, TIOCSWINSZ, &sz);
}

JNIEXPORT void JNICALL Java_com_termux_terminal_JNI_setPtyUTF8Mode(JNIEnv* TERMUX_UNUSED(env), jclass TERMUX_UNUSED(clazz), jint fd)
{
    struct termios tios = {0};
    if (tcgetattr(fd, &tios) != 0) return;
    if ((tios.c_iflag & IUTF8) == 0) {
        tios.c_iflag |= IUTF8;
        tcsetattr(fd, TCSANOW, &tios);
    }
}

JNIEXPORT jint JNICALL Java_com_termux_terminal_JNI_waitFor(JNIEnv* TERMUX_UNUSED(env), jclass TERMUX_UNUSED(clazz), jint pid)
{
    if (pid <= 0) return -1;

    int status = 0;
    pid_t result;
    do {
        result = waitpid((pid_t) pid, &status, 0);
    } while (result == -1 && errno == EINTR);

    if (result != (pid_t) pid) return -1;

    if (WIFEXITED(status)) {
        return WEXITSTATUS(status);
    } else if (WIFSIGNALED(status)) {
        return -WTERMSIG(status);
    } else {
        // Should never happen - waitpid(2) says "One of the first three macros will evaluate to a non-zero (true) value".
        return -1;
    }
}

JNIEXPORT void JNICALL Java_com_termux_terminal_JNI_close(JNIEnv* TERMUX_UNUSED(env), jclass TERMUX_UNUSED(clazz), jint fileDescriptor)
{
    close(fileDescriptor);
}
