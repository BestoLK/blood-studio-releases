// Minimal PTY bridge for Blood Studio's terminal (forkpty + execvp, like Termux's libtermux).
#include <jni.h>
#include <errno.h>
#include <fcntl.h>
#include <pty.h>
#include <signal.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/wait.h>
#include <unistd.h>

extern char **environ;

static char **to_c_array(JNIEnv *env, jobjectArray arr) {
    if (arr == NULL) return NULL;
    jsize n = (*env)->GetArrayLength(env, arr);
    char **out = (char **)calloc((size_t)n + 1, sizeof(char *));
    if (out == NULL) return NULL;
    for (jsize i = 0; i < n; i++) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, arr, i);
        if (s == NULL) { out[i] = strdup(""); continue; }
        const char *utf = (*env)->GetStringUTFChars(env, s, NULL);
        out[i] = strdup(utf != NULL ? utf : "");
        if (utf != NULL) (*env)->ReleaseStringUTFChars(env, s, utf);
        (*env)->DeleteLocalRef(env, s);
    }
    out[n] = NULL;
    return out;
}

static void free_c_array(char **a) {
    if (a == NULL) return;
    for (char **p = a; *p != NULL; p++) free(*p);
    free(a);
}

JNIEXPORT jintArray JNICALL
Java_dev_bloodstudio_ide_terminal_BloodPty_create(JNIEnv *env, jclass cls, jobjectArray argv,
                                                  jstring cwd, jobjectArray envArr, jint rows,
                                                  jint cols) {
    (void)cls;
    char **c_argv = to_c_array(env, argv);
    char **c_env = to_c_array(env, envArr);
    const char *c_cwd = (*env)->GetStringUTFChars(env, cwd, NULL);
    if (c_argv == NULL || c_env == NULL || c_cwd == NULL || c_argv[0] == NULL) {
        free_c_array(c_argv);
        free_c_array(c_env);
        if (c_cwd != NULL) (*env)->ReleaseStringUTFChars(env, cwd, c_cwd);
        return NULL;
    }

    struct winsize ws;
    memset(&ws, 0, sizeof(ws));
    ws.ws_row = (unsigned short)(rows > 0 ? rows : 24);
    ws.ws_col = (unsigned short)(cols > 0 ? cols : 80);

    int master = -1;
    pid_t pid = forkpty(&master, NULL, NULL, &ws);
    if (pid < 0) {
        (*env)->ReleaseStringUTFChars(env, cwd, c_cwd);
        free_c_array(c_argv);
        free_c_array(c_env);
        return NULL;
    }
    if (pid == 0) {
        // Child: only async-signal-safe-ish work, then exec.
        if (chdir(c_cwd) != 0) {
            // Keep going in the inherited working directory.
        }
        environ = c_env;
        signal(SIGCHLD, SIG_DFL);
        signal(SIGINT, SIG_DFL);
        signal(SIGQUIT, SIG_DFL);
        signal(SIGTSTP, SIG_DFL);
        signal(SIGTTIN, SIG_DFL);
        signal(SIGTTOU, SIG_DFL);
        execvp(c_argv[0], c_argv);
        _exit(127);
    }

    int flags = fcntl(master, F_GETFD);
    if (flags >= 0) fcntl(master, F_SETFD, flags | FD_CLOEXEC);

    jintArray out = (*env)->NewIntArray(env, 2);
    if (out != NULL) {
        jint vals[2];
        vals[0] = (jint)master;
        vals[1] = (jint)pid;
        (*env)->SetIntArrayRegion(env, out, 0, 2, vals);
    }
    (*env)->ReleaseStringUTFChars(env, cwd, c_cwd);
    free_c_array(c_argv);
    free_c_array(c_env);
    return out;
}

JNIEXPORT void JNICALL
Java_dev_bloodstudio_ide_terminal_BloodPty_resize(JNIEnv *env, jclass cls, jint fd, jint rows,
                                                  jint cols) {
    (void)env;
    (void)cls;
    struct winsize ws;
    memset(&ws, 0, sizeof(ws));
    ws.ws_row = (unsigned short)(rows > 0 ? rows : 24);
    ws.ws_col = (unsigned short)(cols > 0 ? cols : 80);
    ioctl((int)fd, TIOCSWINSZ, &ws);
}

JNIEXPORT jint JNICALL
Java_dev_bloodstudio_ide_terminal_BloodPty_waitFor(JNIEnv *env, jclass cls, jint pid) {
    (void)env;
    (void)cls;
    int status = 0;
    for (;;) {
        pid_t r = waitpid((pid_t)pid, &status, 0);
        if (r < 0) {
            if (errno == EINTR) continue;
            return -1;
        }
        break;
    }
    if (WIFEXITED(status)) return WEXITSTATUS(status);
    if (WIFSIGNALED(status)) return 128 + WTERMSIG(status);
    return -1;
}

JNIEXPORT void JNICALL
Java_dev_bloodstudio_ide_terminal_BloodPty_close(JNIEnv *env, jclass cls, jint fd) {
    (void)env;
    (void)cls;
    if (fd >= 0) close((int)fd);
}

JNIEXPORT jint JNICALL
Java_dev_bloodstudio_ide_terminal_BloodPty_read(JNIEnv *env, jclass cls, jint fd, jbyteArray out) {
    (void)cls;
    jsize len = (*env)->GetArrayLength(env, out);
    if (len <= 0) return 0;
    jbyte *buf = (*env)->GetByteArrayElements(env, out, NULL);
    if (buf == NULL) return -1;
    ssize_t n;
    do {
        n = read((int)fd, buf, (size_t)len);
    } while (n < 0 && errno == EINTR);
    (*env)->ReleaseByteArrayElements(env, out, buf, 0);
    return (jint)n;
}

JNIEXPORT jint JNICALL
Java_dev_bloodstudio_ide_terminal_BloodPty_write(JNIEnv *env, jclass cls, jint fd, jbyteArray data,
                                                 jint off, jint len) {
    (void)cls;
    if (off < 0 || len <= 0) return 0;
    jsize total = (*env)->GetArrayLength(env, data);
    if (off + len > total) return -1;
    jbyte *buf = (*env)->GetByteArrayElements(env, data, NULL);
    if (buf == NULL) return -1;
    ssize_t n;
    do {
        n = write((int)fd, buf + off, (size_t)len);
    } while (n < 0 && errno == EINTR);
    (*env)->ReleaseByteArrayElements(env, data, buf, JNI_ABORT);
    return (jint)n;
}
