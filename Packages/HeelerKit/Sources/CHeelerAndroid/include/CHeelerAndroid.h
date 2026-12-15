#ifndef CHEELER_ANDROID_H
#define CHEELER_ANDROID_H

// The JNI types and the Android main-thread hooks HeelerAndroid's JNI layer
// uses. Empty off Android.
#if defined(__ANDROID__)
#include <jni.h>

/// Call on the Android main thread. Returns 0 on success.
int heeler_attach_main_queue_to_looper(void);

/// Sends every line written to stdout or stderr to logcat (tag HeelerCore).
/// Returns 0 on success; later calls do nothing.
int heeler_redirect_stdio_to_logcat(void);
#endif

#endif
