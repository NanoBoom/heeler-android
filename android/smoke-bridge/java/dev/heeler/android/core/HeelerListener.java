package dev.heeler.android.core;

/** BRIDGE.md's listener, in Java for the smoke app. */
public interface HeelerListener {
    void onEvent(String json);

    void onTerminalOutput(int terminal, byte[] bytes);
}
