#include <cstdio>
#include <ctime>
#include <cerrno>
#include <climits>
#include <cstddef>
#include <cstdint>
#include <jni.h>
#include <sstream>
#include <string>
#include <vector>
#include <unistd.h>

#include <android/log.h>

#include <poll.h>
#include <sys/ioctl.h>
#include <sys/socket.h>
#include <sys/types.h>
#include <sys/un.h>

#define LOG_TAG "local-socket"
#define JNI_EXCEPTION "jni-exception"

using namespace std;


/* Convert a jstring to a std:string. */
string jstring_to_stdstr(JNIEnv *env, jstring jString) {
    if (!jString || env->ExceptionCheck()) return "";

    jclass stringClass = env->GetObjectClass(jString);
    if (!stringClass) return "";

    jmethodID getBytes = env->GetMethodID(stringClass, "getBytes", "(Ljava/lang/String;)[B");
    if (!getBytes || env->ExceptionCheck()) {
        env->DeleteLocalRef(stringClass);
        return "";
    }

    jstring utf8Charset = env->NewStringUTF("UTF-8");
    if (!utf8Charset || env->ExceptionCheck()) {
        if (utf8Charset) env->DeleteLocalRef(utf8Charset);
        env->DeleteLocalRef(stringClass);
        return "";
    }

    jbyteArray jStringBytesArray = (jbyteArray) env->CallObjectMethod(jString, getBytes, utf8Charset);
    env->DeleteLocalRef(utf8Charset);
    if (!jStringBytesArray || env->ExceptionCheck()) {
        env->DeleteLocalRef(stringClass);
        return "";
    }

    jsize length = env->GetArrayLength(jStringBytesArray);
    if (length < 0 || env->ExceptionCheck()) {
        env->DeleteLocalRef(jStringBytesArray);
        env->DeleteLocalRef(stringClass);
        return "";
    }
    if (length == 0) {
        env->DeleteLocalRef(jStringBytesArray);
        env->DeleteLocalRef(stringClass);
        return "";
    }

    jbyte* jStringBytes = env->GetByteArrayElements(jStringBytesArray, nullptr);
    if (!jStringBytes || env->ExceptionCheck()) {
        if (jStringBytes)
            env->ReleaseByteArrayElements(jStringBytesArray, jStringBytes, JNI_ABORT);
        env->DeleteLocalRef(jStringBytesArray);
        env->DeleteLocalRef(stringClass);
        return "";
    }

    string result((char*) jStringBytes, (size_t) length);
    env->ReleaseByteArrayElements(jStringBytesArray, jStringBytes, JNI_ABORT);
    env->DeleteLocalRef(jStringBytesArray);
    env->DeleteLocalRef(stringClass);
    return result;
}

/* Get characters before first occurrence of the delim in a std:string. */
string get_string_till_first_delim(string str, char delim) {
    if (!str.empty()) {
        stringstream cmdline_args(str);
        string tmp;
        if (getline(cmdline_args, tmp, delim))
            return tmp;
    }
    return "";
}

/* Replace `\0` values with spaces in a std:string. */
string replace_null_with_space(string str) {
    if (str.empty())
        return "";

    stringstream tokens(str);
    string tmp;
    string str_spaced;
    while (getline(tokens, tmp, '\0')){
        str_spaced.append(" " + tmp);
    }

    if (!str_spaced.empty()) {
        if (str_spaced.front() == ' ')
            str_spaced.erase(0, 1);
    }

    return str_spaced;
}

/* Get class name of a jclazz object with a call to `Class.getName()`. */
string get_class_name(JNIEnv *env, jclass clazz) {
    if (!clazz || env->ExceptionCheck()) return "";

    jclass classClass = env->FindClass("java/lang/Class");
    if (!classClass) return "";

    jmethodID getName = env->GetMethodID(classClass, "getName", "()Ljava/lang/String;");
    if (!getName || env->ExceptionCheck()) {
        env->DeleteLocalRef(classClass);
        return "";
    }

    jstring className = (jstring) env->CallObjectMethod(clazz, getName);
    if (!className || env->ExceptionCheck()) {
        env->DeleteLocalRef(classClass);
        return "";
    }

    string result = jstring_to_stdstr(env, className);
    env->DeleteLocalRef(className);
    env->DeleteLocalRef(classClass);
    return result;
}



/*
 * Get /proc/[pid]/cmdline for a process with pid.
 *
 * https://manpages.debian.org/testing/manpages/proc.5.en.html
 */
string get_process_cmdline(const pid_t pid) {
    if (pid <= 0) return "";

    static const size_t MAX_CMDLINE_SIZE = 64 * 1024;
    string cmdline;
    char buf[4096];
    char procfile[64];
    if (snprintf(procfile, sizeof(procfile), "/proc/%d/cmdline", (int) pid) >= (int) sizeof(procfile)) return "";

    FILE *fp = fopen(procfile, "rb");
    if (fp) {
        while (cmdline.size() < MAX_CMDLINE_SIZE) {
            size_t remaining = MAX_CMDLINE_SIZE - cmdline.size();
            size_t len = fread(buf, 1, sizeof(buf) < remaining ? sizeof(buf) : remaining, fp);
            if (len == 0) break;
            cmdline.append(buf, len);
        }
        fclose(fp);
    }

    return cmdline;
}

/* Read the process start time so a reused pid can be detected. */
static unsigned long long get_process_start_time(const pid_t pid) {
    if (pid <= 0) return 0;

    char procfile[64];
    if (snprintf(procfile, sizeof(procfile), "/proc/%d/stat", (int) pid) >= (int) sizeof(procfile)) return 0;

    FILE *fp = fopen(procfile, "rb");
    if (!fp) return 0;

    char buf[1024];
    size_t len = fread(buf, 1, sizeof(buf), fp);
    fclose(fp);
    if (len == 0) return 0;

    string stat(buf, len);
    size_t closeParen = stat.rfind(')');
    if (closeParen == string::npos || closeParen + 2 >= stat.size()) return 0;

    stringstream fields(stat.substr(closeParen + 2));
    string state;
    if (!(fields >> state)) return 0;

    unsigned long long startTime = 0;
    for (int i = 1; i < 20; ++i) {
        if (!(fields >> startTime)) return 0;
    }
    return startTime;
}

/* Extract process name from /proc/[pid]/cmdline value of a process. */
string get_process_name_from_cmdline(string cmdline) {
    return get_string_till_first_delim(cmdline, '\0');
}

/* Replace `\0` values with spaces in /proc/[pid]/cmdline value of a process. */
string get_process_cmdline_spaced(string cmdline) {
    return replace_null_with_space(cmdline);
}


/* Send an ERROR log message to android logcat. */
void log_error(string message) {
    __android_log_write(ANDROID_LOG_ERROR, LOG_TAG, message.c_str());
}

/* Send an WARN log message to android logcat. */
void log_warn(string message) {
    __android_log_write(ANDROID_LOG_WARN, LOG_TAG, message.c_str());
}

/* Get "title: message" formatted string. */
string get_title_and_message(JNIEnv *env, jstring title, string message) {
    if (title)
        message = jstring_to_stdstr(env, title) + ": " + message;
    return message;
}


/* Convert timespec to milliseconds. */
int64_t timespec_to_milliseconds(const struct timespec* const time) {
    return (((int64_t)time->tv_sec) * 1000) + (((int64_t)time->tv_nsec)/1000000);
}

/* Convert milliseconds to timeval. */
timeval milliseconds_to_timeval(int milliseconds) {
    struct timeval tv = {};
    tv.tv_sec = milliseconds / 1000;
    tv.tv_usec = (milliseconds % 1000) * 1000;
    return tv;
}

/* Wait for a socket event without exceeding the absolute realtime deadline. */
static int wait_for_socket_ready(int fd, short events, jlong deadline, int* errorErrno) {
    if (deadline <= 0) return 2;

    struct timespec now = {};
    if (clock_gettime(CLOCK_REALTIME, &now) == -1) return 2;

    int64_t remaining = deadline - timespec_to_milliseconds(&now);
    if (remaining <= 0) return 0;

    int timeout = remaining > INT_MAX ? INT_MAX : (int) remaining;
    struct pollfd pfd = {};
    pfd.fd = fd;
    pfd.events = events;

    int result;
    do {
        result = poll(&pfd, 1, timeout);
    } while (result == -1 && errno == EINTR);

    if (result == 0) return 0;
    if (result == -1) {
        *errorErrno = errno;
        return -1;
    }
    return 1;
}


// Note: Exceptions thrown from JNI must be caught with Throwable class instead of Exception,
// otherwise exception will be sent to UncaughtExceptionHandler of the thread.
// Android studio complains that getJniResult functions always return nullptr since linter is broken
// for jboolean and jobject if comparisons.
bool checkJniException(JNIEnv *env) {
    if (env->ExceptionCheck()) {
        jthrowable throwable = env->ExceptionOccurred();
        if (throwable != NULL) {
            env->ExceptionClear();
            env->Throw(throwable);
            env->DeleteLocalRef(throwable);
            return true;
        }
        return true;
    }

    return false;
}

static jstring newStringFromUtf8(JNIEnv *env, const string& input) {
    if (env->ExceptionCheck() || input.size() > (size_t) INT_MAX) return NULL;

    vector<jchar> utf16;
    utf16.reserve(input.size());
    const unsigned char* bytes = reinterpret_cast<const unsigned char*>(input.data());
    size_t i = 0;
    while (i < input.size()) {
        unsigned char first = bytes[i++];
        uint32_t codePoint;

        if (first < 0x80) {
            codePoint = first;
        } else if ((first & 0xE0) == 0xC0) {
            if (i >= input.size() || (bytes[i] & 0xC0) != 0x80) {
                codePoint = 0xFFFD;
            } else {
                codePoint = ((first & 0x1F) << 6) | (bytes[i++] & 0x3F);
                if (codePoint < 0x80) codePoint = 0xFFFD;
            }
        } else if ((first & 0xF0) == 0xE0) {
            if (i + 1 >= input.size() || (bytes[i] & 0xC0) != 0x80 || (bytes[i + 1] & 0xC0) != 0x80) {
                codePoint = 0xFFFD;
            } else {
                codePoint = ((first & 0x0F) << 12) | ((bytes[i] & 0x3F) << 6) | (bytes[i + 1] & 0x3F);
                i += 2;
                if (codePoint < 0x800 || (codePoint >= 0xD800 && codePoint <= 0xDFFF)) codePoint = 0xFFFD;
            }
        } else if ((first & 0xF8) == 0xF0) {
            if (i + 2 >= input.size() || (bytes[i] & 0xC0) != 0x80 || (bytes[i + 1] & 0xC0) != 0x80 || (bytes[i + 2] & 0xC0) != 0x80) {
                codePoint = 0xFFFD;
            } else {
                codePoint = ((first & 0x07) << 18) | ((bytes[i] & 0x3F) << 12) | ((bytes[i + 1] & 0x3F) << 6) | (bytes[i + 2] & 0x3F);
                i += 3;
                if (codePoint < 0x10000 || codePoint > 0x10FFFF) codePoint = 0xFFFD;
            }
        } else {
            codePoint = 0xFFFD;
        }

        if (codePoint <= 0xFFFF) {
            utf16.push_back((jchar) codePoint);
        } else {
            codePoint -= 0x10000;
            utf16.push_back((jchar) (0xD800 + (codePoint >> 10)));
            utf16.push_back((jchar) (0xDC00 + (codePoint & 0x3FF)));
        }
    }

    if (utf16.size() > (size_t) INT_MAX) return NULL;
    static const jchar empty = 0;
    const jchar* data = utf16.empty() ? &empty : utf16.data();
    return env->NewString(data, (jsize) utf16.size());
}

string getJniResultString(const int retvalParam, const int errnoParam,
                          string errmsgParam, const int intDataParam) {
    return "retval=" + to_string(retvalParam) + ", errno=" + to_string(errnoParam) +
           ", errmsg=\"" + errmsgParam + "\"" + ", intData=" + to_string(intDataParam);
}

/* Get "com/termux/shared/jni/models/JniResult" object that can be returned as result for a JNI call. */
jobject getJniResult(JNIEnv *env, jstring title, const int retvalParam, const int errnoParam,
                     string errmsgParam, const int intDataParam) {
    jclass clazz = env->FindClass("com/termux/shared/jni/models/JniResult");
    if (checkJniException(env)) return NULL;
    if (!clazz) {
        log_error(get_title_and_message(env, title,
                                        "Failed to find JniResult class to create object for " +
                                        getJniResultString(retvalParam, errnoParam, errmsgParam, intDataParam)));
        return NULL;
    }

    jmethodID constructor = env->GetMethodID(clazz, "<init>", "(IILjava/lang/String;I)V");
    if (checkJniException(env)) {
        env->DeleteLocalRef(clazz);
        return NULL;
    }
    if (!constructor) {
        log_error(get_title_and_message(env, title,
                                        "Failed to get constructor for JniResult class to create object for " +
                                        getJniResultString(retvalParam, errnoParam, errmsgParam, intDataParam)));
        env->DeleteLocalRef(clazz);
        return NULL;
    }

    if (!errmsgParam.empty())
        errmsgParam = get_title_and_message(env, title, string(errmsgParam));

    jstring errmsg = newStringFromUtf8(env, errmsgParam);
    if (checkJniException(env)) {
        if (errmsg) env->DeleteLocalRef(errmsg);
        env->DeleteLocalRef(clazz);
        return NULL;
    }
    if (!errmsg) {
        log_error(get_title_and_message(env, title,
                                        "Failed to create JniResult error message for " +
                                        getJniResultString(retvalParam, errnoParam, errmsgParam, intDataParam)));
        env->DeleteLocalRef(clazz);
        return NULL;
    }

    jobject obj = env->NewObject(clazz, constructor, retvalParam, errnoParam, errmsg, intDataParam);
    env->DeleteLocalRef(errmsg);
    env->DeleteLocalRef(clazz);
    if (checkJniException(env)) {
        if (obj) env->DeleteLocalRef(obj);
        return NULL;
    }
    if (obj == NULL) {
        log_error(get_title_and_message(env, title,
                                        "Failed to get JniResult object for " +
                                        getJniResultString(retvalParam, errnoParam, errmsgParam, intDataParam)));
        return NULL;
    }

    return obj;
}


jobject getJniResult(JNIEnv *env, jstring title, const int retvalParam, const int errnoParam) {
    return getJniResult(env, title, retvalParam, errnoParam, strerror(errnoParam), 0);
}

jobject getJniResult(JNIEnv *env, jstring title, const int retvalParam, string errmsgPrefixParam) {
    return getJniResult(env, title, retvalParam, 0, errmsgPrefixParam, 0);
}

jobject getJniResult(JNIEnv *env, jstring title, const int retvalParam, const int errnoParam, string errmsgPrefixParam) {
    return getJniResult(env, title, retvalParam, errnoParam, errmsgPrefixParam + ": " + string(strerror(errnoParam)), 0);
}

jobject getJniResult(JNIEnv *env, jstring title, const int intDataParam) {
    return getJniResult(env, title, 0, 0, "", intDataParam);
}

jobject getJniResult(JNIEnv *env, jstring title) {
    return getJniResult(env, title, 0, 0, "", 0);
}


/* Set int fieldName field for clazz to value. */
string setIntField(JNIEnv *env, jobject obj, jclass clazz, const string fieldName, const int value) {
    jfieldID field = env->GetFieldID(clazz, fieldName.c_str(), "I");
    if (checkJniException(env)) return JNI_EXCEPTION;
    if (!field) {
        return "Failed to get int \"" + string(fieldName) + "\" field of \"" +
               get_class_name(env, clazz) + "\" class to set value \"" + to_string(value) + "\"";
    }

    env->SetIntField(obj, field, value);
    if (checkJniException(env)) return JNI_EXCEPTION;

    return "";
}

/* Set String fieldName field for clazz to value. */
string setStringField(JNIEnv *env, jobject obj, jclass clazz, const string fieldName, const string value) {
    jfieldID field = env->GetFieldID(clazz, fieldName.c_str(), "Ljava/lang/String;");
    if (checkJniException(env)) return JNI_EXCEPTION;
    if (!field) {
        return "Failed to get String \"" + string(fieldName) + "\" field of \"" +
               get_class_name(env, clazz) + "\" class to set value \"" + value + "\"";
    }

    jstring newValue = newStringFromUtf8(env, value);
    if (checkJniException(env)) {
        if (newValue) env->DeleteLocalRef(newValue);
        return JNI_EXCEPTION;
    }
    if (!newValue) {
        return "Failed to create String value for field \"" + string(fieldName) + "\"";
    }

    env->SetObjectField(obj, field, newValue);
    env->DeleteLocalRef(newValue);
    if (checkJniException(env)) return JNI_EXCEPTION;

    return "";
}



extern "C"
JNIEXPORT jobject JNICALL
Java_com_termux_shared_net_socket_local_LocalSocketManager_createServerSocketNative(JNIEnv *env, jclass clazz,
                                                                                    jstring logTitle,
                                                                                    jbyteArray pathArray,
                                                                                    jint backlog) {
    if (backlog < 1 || backlog > 500) {
        return getJniResult(env, logTitle, -1, "createServerSocketNative(): Backlog \"" +
                                               to_string(backlog) + "\" is not between 1-500");
    }
    if (!pathArray) {
        return getJniResult(env, logTitle, -1, "createServerSocketNative(): Path passed is null");
    }

    // Create server socket
    int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd == -1) {
        return getJniResult(env, logTitle, -1, errno, "createServerSocketNative(): Create local socket failed");
    }

    jbyte* path = env->GetByteArrayElements(pathArray, nullptr);
    if (path == nullptr) {
        if (checkJniException(env)) {
            close(fd);
            return NULL;
        }
        close(fd);
        return getJniResult(env, logTitle, -1, "createServerSocketNative(): Path passed is null");
    }
    if (checkJniException(env)) {
        env->ReleaseByteArrayElements(pathArray, path, JNI_ABORT);
        close(fd);
        return NULL;
    }

    // On Linux, sun_path is 108 bytes (UNIX_PATH_MAX) in size
    int chars = env->GetArrayLength(pathArray);
    if (checkJniException(env)) {
        env->ReleaseByteArrayElements(pathArray, path, JNI_ABORT);
        close(fd);
        return NULL;
    }
    if (chars <= 0) {
        env->ReleaseByteArrayElements(pathArray, path, JNI_ABORT);
        if (checkJniException(env)) {
            close(fd);
            return NULL;
        }
        close(fd);
        return getJniResult(env, logTitle, -1, "createServerSocketNative(): Path passed is empty");
    }

    struct sockaddr_un adr = {};
    adr.sun_family = AF_UNIX;
    const int sunPathSize = (int) sizeof(adr.sun_path);
    const bool isAbstract = path[0] == 0;
    const int maxChars = isAbstract ? sunPathSize : sunPathSize - 1;
    if (chars > maxChars) {
        env->ReleaseByteArrayElements(pathArray, path, JNI_ABORT);
        if (checkJniException(env)) {
            close(fd);
            return NULL;
        }
        close(fd);
        return getJniResult(env, logTitle, -1, "createServerSocketNative(): Path passed is too long");
    }
    if (!isAbstract) {
        for (int i = 0; i < chars; ++i) {
            if (path[i] == 0) {
                env->ReleaseByteArrayElements(pathArray, path, JNI_ABORT);
                if (checkJniException(env)) {
                    close(fd);
                    return NULL;
                }
                close(fd);
                return getJniResult(env, logTitle, -1, "createServerSocketNative(): Path contains a null byte");
            }
        }
    }
    memcpy(adr.sun_path, path, chars);
    socklen_t addrLen = isAbstract
        ? (socklen_t) (offsetof(struct sockaddr_un, sun_path) + chars)
        : (socklen_t) (offsetof(struct sockaddr_un, sun_path) + chars + 1);

    // Bind path to server socket
    if (::bind(fd, reinterpret_cast<struct sockaddr*>(&adr), addrLen) == -1) {
        int errnoBackup = errno;
        env->ReleaseByteArrayElements(pathArray, path, JNI_ABORT);
        if (checkJniException(env)) {
            close(fd);
            return NULL;
        }
        close(fd);
        return getJniResult(env, logTitle, -1, errnoBackup,
                            "createServerSocketNative(): Bind to local socket at path \"" + string(adr.sun_path) + "\" with fd " + to_string(fd) + " failed");
    }

    // Start listening for client sockets on server socket
    if (listen(fd, backlog) == -1) {
        int errnoBackup = errno;
        if (!isAbstract) unlink(adr.sun_path);
        env->ReleaseByteArrayElements(pathArray, path, JNI_ABORT);
        if (checkJniException(env)) {
            close(fd);
            return NULL;
        }
        close(fd);
        return getJniResult(env, logTitle, -1, errnoBackup,
                            "createServerSocketNative(): Listen on local socket at path \"" + string(adr.sun_path) + "\" with fd " + to_string(fd) + " failed");
    }

    env->ReleaseByteArrayElements(pathArray, path, JNI_ABORT);
    if (checkJniException(env)) {
        close(fd);
        return NULL;
    }

    // Return success and server socket fd in JniResult.intData field
    jobject result = getJniResult(env, logTitle, fd);
    if (!result) close(fd);
    return result;
}

extern "C"
JNIEXPORT jobject JNICALL
Java_com_termux_shared_net_socket_local_LocalSocketManager_closeSocketNative(JNIEnv *env, jclass clazz,
                                                                             jstring logTitle, jint fd) {
    if (fd < 0) {
        return getJniResult(env, logTitle, -1, "closeSocketNative(): Invalid fd \"" + to_string(fd) + "\" passed");
    }

    int socketType = 0;
    socklen_t socketTypeLength = sizeof(socketType);
    if (getsockopt(fd, SOL_SOCKET, SO_TYPE, &socketType, &socketTypeLength) == -1) {
        return getJniResult(env, logTitle, -1, errno, "closeSocketNative(): fd \"" + to_string(fd) + "\" is not a socket");
    }

    if (close(fd) == -1) {
        return getJniResult(env, logTitle, -1, errno, "closeSocketNative(): Failed to close socket fd " + to_string(fd));
    }

    // Return success
    return getJniResult(env, logTitle);
}

extern "C"
JNIEXPORT jobject JNICALL
Java_com_termux_shared_net_socket_local_LocalSocketManager_acceptNative(JNIEnv *env, jclass clazz,
                                                                        jstring logTitle, jint fd) {
    if (fd < 0) {
        return getJniResult(env, logTitle, -1, "acceptNative(): Invalid fd \"" + to_string(fd) + "\" passed");
    }

    // Accept client socket
    int clientFd = accept4(fd, nullptr, nullptr, SOCK_CLOEXEC);
    if (clientFd == -1) {
        return getJniResult(env, logTitle, -1, errno, "acceptNative(): Failed to accept client on fd " + to_string(fd));
    }

    // Return success and client socket fd in JniResult.intData field
    jobject result = getJniResult(env, logTitle, clientFd);
    if (!result) close(clientFd);
    return result;
}

extern "C"
JNIEXPORT jobject JNICALL
Java_com_termux_shared_net_socket_local_LocalSocketManager_readNative(JNIEnv *env, jclass clazz,
                                                                      jstring logTitle,
                                                                      jint fd, jbyteArray dataArray,
                                                                      jlong deadline) {
    if (fd < 0) {
        return getJniResult(env, logTitle, -1, "readNative(): Invalid fd \"" + to_string(fd) + "\" passed");
    }
    if (!dataArray) {
        return getJniResult(env, logTitle, -1, "readNative(): data passed is null");
    }

    int bytes = env->GetArrayLength(dataArray);
    if (checkJniException(env)) return NULL;
    if (bytes <= 0) {
        return getJniResult(env, logTitle, 0);
    }

    jbyte* data = env->GetByteArrayElements(dataArray, nullptr);
    if (data == nullptr) {
        if (checkJniException(env)) return NULL;
        return getJniResult(env, logTitle, -1, "readNative(): data passed is null");
    }
    if (checkJniException(env)) {
        env->ReleaseByteArrayElements(dataArray, data, JNI_ABORT);
        return NULL;
    }

    jbyte* current = data;
    int bytesRead = 0;
    while (bytesRead < bytes) {
        int waitErrno = 0;
        int ready = wait_for_socket_ready(fd, POLLIN, deadline, &waitErrno);
        bool nonBlocking = ready == 1;
        if (ready == 0) {
            env->ReleaseByteArrayElements(dataArray, data, JNI_ABORT);
            if (checkJniException(env)) return NULL;
            return getJniResult(env, logTitle, -1,
                                "readNative(): Deadline \"" + to_string(deadline) + "\" timeout");
        }
        if (ready < 0) {
            env->ReleaseByteArrayElements(dataArray, data, JNI_ABORT);
            if (checkJniException(env)) return NULL;
            return getJniResult(env, logTitle, -1, waitErrno, "readNative(): Failed to wait for data on fd " + to_string(fd));
        }

        // Read data from socket
        int ret;
        do {
            if (nonBlocking)
                ret = recv(fd, current, bytes - bytesRead, MSG_DONTWAIT);
            else
                ret = read(fd, current, bytes - bytesRead);
        } while (ret == -1 && errno == EINTR);
        if (ret == -1) {
            if (nonBlocking && (errno == EAGAIN || errno == EWOULDBLOCK)) continue;
            int errnoBackup = errno;
            env->ReleaseByteArrayElements(dataArray, data, JNI_ABORT);
            if (checkJniException(env)) return NULL;
            return getJniResult(env, logTitle, -1, errnoBackup, "readNative(): Failed to read on fd "  + to_string(fd));
        }
        // EOF, peer closed writing end
        if (ret == 0) {
            break;
        }

        bytesRead += ret;
        current += ret;
    }

    env->ReleaseByteArrayElements(dataArray, data, 0);
    if (checkJniException(env)) return NULL;

    // Return success and bytes read in JniResult.intData field
    return getJniResult(env, logTitle, bytesRead);
}


extern "C"
JNIEXPORT jobject JNICALL
Java_com_termux_shared_net_socket_local_LocalSocketManager_sendNative(JNIEnv *env, jclass clazz,
                                                                      jstring logTitle,
                                                                      jint fd, jbyteArray dataArray,
                                                                      jlong deadline) {
    if (fd < 0) {
        return getJniResult(env, logTitle, -1, "sendNative(): Invalid fd \"" + to_string(fd) + "\" passed");
    }
    if (!dataArray) {
        return getJniResult(env, logTitle, -1, "sendNative(): data passed is null");
    }

    int bytes = env->GetArrayLength(dataArray);
    if (checkJniException(env)) return NULL;
    if (bytes <= 0) {
        return getJniResult(env, logTitle);
    }

    jbyte* data = env->GetByteArrayElements(dataArray, nullptr);
    if (data == nullptr) {
        if (checkJniException(env)) return NULL;
        return getJniResult(env, logTitle, -1, "sendNative(): data passed is null");
    }
    if (checkJniException(env)) {
        env->ReleaseByteArrayElements(dataArray, data, JNI_ABORT);
        return NULL;
    }

    jbyte* current = data;
    while (bytes > 0) {
        int waitErrno = 0;
        int ready = wait_for_socket_ready(fd, POLLOUT, deadline, &waitErrno);
        bool nonBlocking = ready == 1;
        if (ready == 0) {
            env->ReleaseByteArrayElements(dataArray, data, JNI_ABORT);
            if (checkJniException(env)) return NULL;
            return getJniResult(env, logTitle, -1,
                                "sendNative(): Deadline \"" + to_string(deadline) + "\" timeout");
        }
        if (ready < 0) {
            env->ReleaseByteArrayElements(dataArray, data, JNI_ABORT);
            if (checkJniException(env)) return NULL;
            return getJniResult(env, logTitle, -1, waitErrno, "sendNative(): Failed to wait for send buffer on fd " + to_string(fd));
        }

        // Send data to socket
        int ret;
        do {
            if (nonBlocking)
                ret = send(fd, current, bytes, MSG_NOSIGNAL | MSG_DONTWAIT);
            else
                ret = send(fd, current, bytes, MSG_NOSIGNAL);
        } while (ret == -1 && errno == EINTR);
        if (ret == -1) {
            if (nonBlocking && (errno == EAGAIN || errno == EWOULDBLOCK)) continue;
            int errnoBackup = errno;
            env->ReleaseByteArrayElements(dataArray, data, JNI_ABORT);
            if (checkJniException(env)) return NULL;
            return getJniResult(env, logTitle, -1, errnoBackup, "sendNative(): Failed to send on fd " + to_string(fd));
        }
        if (ret == 0) {
            env->ReleaseByteArrayElements(dataArray, data, JNI_ABORT);
            if (checkJniException(env)) return NULL;
            return getJniResult(env, logTitle, -1, "sendNative(): send() returned 0 bytes on fd " + to_string(fd));
        }

        bytes -= ret;
        current += ret;
    }

    env->ReleaseByteArrayElements(dataArray, data, JNI_ABORT);
    if (checkJniException(env)) return NULL;

    // Return success
    return getJniResult(env, logTitle);
}

extern "C"
JNIEXPORT jobject JNICALL
Java_com_termux_shared_net_socket_local_LocalSocketManager_availableNative(JNIEnv *env, jclass clazz,
                                                                           jstring logTitle, jint fd) {
    if (fd < 0) {
        return getJniResult(env, logTitle, -1, "availableNative(): Invalid fd \"" + to_string(fd) + "\" passed");
    }

    int available = 0;
    if (ioctl(fd, SIOCINQ, &available) == -1) {
        return getJniResult(env, logTitle, -1, errno,
                            "availableNative(): Failed to get number of unread bytes in the receive buffer of fd " + to_string(fd));
    }

    // Return success and bytes available in JniResult.intData field
    return getJniResult(env, logTitle, available);
}

/* Sets socket option timeout in milliseconds. */
int set_socket_timeout(int fd, int option, int timeout) {
    struct timeval tv = milliseconds_to_timeval(timeout);
    socklen_t len = sizeof(tv);
    return setsockopt(fd, SOL_SOCKET, option, &tv, len);
}

extern "C"
JNIEXPORT jobject JNICALL
Java_com_termux_shared_net_socket_local_LocalSocketManager_setSocketReadTimeoutNative(JNIEnv *env, jclass clazz,
                                                                                      jstring logTitle,
                                                                                      jint fd, jint timeout) {
    if (fd < 0) {
        return getJniResult(env, logTitle, -1, "setSocketReadTimeoutNative(): Invalid fd \"" + to_string(fd) + "\" passed");
    }
    if (timeout < 0) {
        return getJniResult(env, logTitle, -1, "setSocketReadTimeoutNative(): Invalid timeout \"" + to_string(timeout) + "\" passed");
    }

    if (set_socket_timeout(fd, SO_RCVTIMEO, timeout) == -1) {
        return getJniResult(env, logTitle, -1, errno,
                            "setSocketReadTimeoutNative(): Failed to set socket receiving (SO_RCVTIMEO) timeout for fd " + to_string(fd));
    }

    // Return success
    return getJniResult(env, logTitle);
}

extern "C"
JNIEXPORT jobject JNICALL
Java_com_termux_shared_net_socket_local_LocalSocketManager_setSocketSendTimeoutNative(JNIEnv *env, jclass clazz,
                                                                                      jstring logTitle,
                                                                                      jint fd, jint timeout) {
    if (fd < 0) {
        return getJniResult(env, logTitle, -1, "setSocketSendTimeoutNative(): Invalid fd \"" +
                                               to_string(fd) + "\" passed");
    }
    if (timeout < 0) {
        return getJniResult(env, logTitle, -1, "setSocketSendTimeoutNative(): Invalid timeout \"" +
                                               to_string(timeout) + "\" passed");
    }

    if (set_socket_timeout(fd, SO_SNDTIMEO, timeout) == -1) {
        return getJniResult(env, logTitle, -1, errno,
                            "setSocketSendTimeoutNative(): Failed to set socket sending (SO_SNDTIMEO) timeout for fd " + to_string(fd));
    }

    // Return success
    return getJniResult(env, logTitle);
}

extern "C"
JNIEXPORT jobject JNICALL
Java_com_termux_shared_net_socket_local_LocalSocketManager_getPeerCredNative(JNIEnv *env, jclass clazz,
                                                                             jstring logTitle,
                                                                             jint fd, jobject peerCred) {
    if (fd < 0) {
        return getJniResult(env, logTitle, -1, "getPeerCredNative(): Invalid fd \"" + to_string(fd) + "\" passed");
    }

    if (peerCred == nullptr) {
        return getJniResult(env, logTitle, -1, "getPeerCredNative(): peerCred passed is null");
    }

    // Initialize to -1 instead of 0 in case a failed getsockopt() call somehow doesn't report failure and returns the uid of root
    struct ucred cred = {};
    cred.pid = -1; cred.uid = -1; cred.gid = -1;

    socklen_t len = sizeof(cred);

    if (getsockopt(fd, SOL_SOCKET, SO_PEERCRED, &cred, &len) == -1) {
        return getJniResult(env, logTitle, -1, errno, "getPeerCredNative(): Failed to get peer credentials for fd " + to_string(fd));
    }

    // Fill "com.termux.shared.net.socket.local.PeerCred" object.
    // The pid, uid and gid will always be set based on ucred.
    // The pname and cmdline will only be set if current process has access to "/proc/[pid]/cmdline"
    // of peer process. Processes of other users/apps are not normally accessible.
    jclass peerCredClazz = env->GetObjectClass(peerCred);
    if (checkJniException(env)) return NULL;
    if (!peerCredClazz) {
        return getJniResult(env, logTitle, -1, errno, "getPeerCredNative(): Failed to get PeerCred class");
    }

    string error;

    error = setIntField(env, peerCred, peerCredClazz, "pid", cred.pid);
    if (!error.empty()) {
        if (error == JNI_EXCEPTION) return NULL;
        return getJniResult(env, logTitle, -1, "getPeerCredNative(): " + error);
    }

    error = setIntField(env, peerCred, peerCredClazz, "uid", cred.uid);
    if (!error.empty()) {
        if (error == JNI_EXCEPTION) return NULL;
        return getJniResult(env, logTitle, -1, "getPeerCredNative(): " + error);
    }

    error = setIntField(env, peerCred, peerCredClazz, "gid", cred.gid);
    if (!error.empty()) {
        if (error == JNI_EXCEPTION) return NULL;
        return getJniResult(env, logTitle, -1, "getPeerCredNative(): " + error);
    }

    string cmdline;
    if (cred.pid > 0) {
        unsigned long long startTimeBefore = get_process_start_time(cred.pid);
        if (startTimeBefore > 0) {
            string candidate = get_process_cmdline(cred.pid);
            unsigned long long startTimeAfter = get_process_start_time(cred.pid);
            if (startTimeBefore == startTimeAfter) cmdline = candidate;
        }
    }
    if (!cmdline.empty()) {
        error = setStringField(env, peerCred, peerCredClazz, "pname", get_process_name_from_cmdline(cmdline));
        if (!error.empty()) {
            if (error == JNI_EXCEPTION) return NULL;
            return getJniResult(env, logTitle, -1, "getPeerCredNative(): " + error);
        }

        error = setStringField(env, peerCred, peerCredClazz, "cmdline", get_process_cmdline_spaced(cmdline));
        if (!error.empty()) {
            if (error == JNI_EXCEPTION) return NULL;
            return getJniResult(env, logTitle, -1, "getPeerCredNative(): " + error);
        }
    }

    // Return success since PeerCred was filled successfully
    return getJniResult(env, logTitle);
}
