// Swift's MainActor runs on libdispatch's main queue. On Linux and Android that
// queue signals new work through an eventfd, but nothing drains it on an
// Android app's main thread, which runs Java's Looper. Registering the fd with
// that Looper lets every main-queue job (and so every @MainActor task) run on
// the UI thread.
#include <android/looper.h>
#include <stdint.h>
#include <unistd.h>
#include "include/CJNI.h"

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
