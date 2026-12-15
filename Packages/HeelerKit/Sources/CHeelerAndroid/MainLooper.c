// Swift's MainActor runs on libdispatch's main queue. On Linux and Android that
// queue signals new work through an eventfd, but nothing drains it on an
// Android app's main thread, which runs Java's Looper. Registering the fd with
// that Looper lets every main-queue job (and so every @MainActor task) run on
// the UI thread.
//
// Off Android this file compiles to nothing.
#if defined(__ANDROID__)
#include <android/log.h>
#include <android/looper.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <unistd.h>
#include "include/CHeelerAndroid.h"

extern int _dispatch_get_main_queue_handle_4CF(void);
extern void _dispatch_main_queue_callback_4CF(void *message);

static int heeler_drain_main_queue(int fd, int events, void *data) {
    (void)events;
    (void)data;
    uint64_t pending;
    (void)read(fd, &pending, sizeof pending);
    _dispatch_main_queue_callback_4CF(NULL);
    return 1;
}

int heeler_attach_main_queue_to_looper(void) {
    ALooper *looper = ALooper_forThread();
    if (looper == NULL) return -1;
    int fd = _dispatch_get_main_queue_handle_4CF();
    if (fd < 0) return -2;
    return ALooper_addFd(looper, fd, ALOOPER_POLL_CALLBACK, ALOOPER_EVENT_INPUT,
                         heeler_drain_main_queue, NULL) == 1 ? 0 : -3;
}

// An app's stdout and stderr go nowhere; the core logs to stderr
// (HeelerPlatformCompat's Logger). Each line goes to logcat instead.
static int heeler_log_pipe[2] = {-1, -1};

static void *heeler_forward_log(void *unused) {
    (void)unused;
    char buffer[2048];
    size_t used = 0;
    for (;;) {
        ssize_t count = read(heeler_log_pipe[0], buffer + used, sizeof buffer - 1 - used);
        if (count <= 0) return NULL;
        used += (size_t)count;
        size_t start = 0;
        for (size_t i = 0; i < used; i++) {
            if (buffer[i] != '\n') continue;
            buffer[i] = '\0';
            __android_log_write(ANDROID_LOG_INFO, "HeelerCore", buffer + start);
            start = i + 1;
        }
        if (start == 0 && used == sizeof buffer - 1) {
            buffer[used] = '\0';
            __android_log_write(ANDROID_LOG_INFO, "HeelerCore", buffer);
            used = 0;
        } else if (start > 0) {
            for (size_t i = start; i < used; i++) buffer[i - start] = buffer[i];
            used -= start;
        }
    }
}

int heeler_redirect_stdio_to_logcat(void) {
    if (heeler_log_pipe[0] >= 0) return 0;
    if (pipe(heeler_log_pipe) != 0) return -1;
    setvbuf(stdout, NULL, _IOLBF, 0);
    setvbuf(stderr, NULL, _IONBF, 0);
    dup2(heeler_log_pipe[1], STDOUT_FILENO);
    dup2(heeler_log_pipe[1], STDERR_FILENO);
    pthread_t thread;
    if (pthread_create(&thread, NULL, heeler_forward_log, NULL) != 0) return -2;
    pthread_detach(thread);
    return 0;
}
#endif
