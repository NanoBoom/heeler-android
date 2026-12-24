// Termux's terminal-emulator v0.118.1 (GPLv3, see LICENSE.md), vendored from
// https://github.com/termux/termux-app. Heeler's change: TerminalSession talks
// to a remote pane through the bridge instead of spawning a local process, so
// the JNI subprocess code (JNI.java, src/main/jni) is gone.
plugins { alias(libs.plugins.android.library) }

android {
    namespace = "com.termux.terminal"
    compileSdk = 36
    defaultConfig { minSdk = 28 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
