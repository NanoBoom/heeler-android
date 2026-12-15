package dev.heeler.android.core;

/** BRIDGE.md's JNI class, in Java for the smoke app (static natives; the app's is a Kotlin object). */
public final class HeelerCore {
    static {
        System.loadLibrary("c++_shared");
        System.loadLibrary("heelerandroid");
    }

    private HeelerCore() {}

    public static native int start(String configJson, HeelerListener listener);

    public static native void send(String commandJson);

    public static native void terminalInput(int terminal, byte[] bytes);

    public static native void terminalResize(int terminal, int columns, int rows);
}
