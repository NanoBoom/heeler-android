package dev.heeler.android.core

// The JNI surface of android/BRIDGE.md. Names and signatures are fixed:
// libheelerandroid.so exports Java_dev_heeler_android_core_HeelerCore_* and
// looks up the listener's methods by name.

interface HeelerListener {
    /** One JSON object. Called on the main thread. */
    fun onEvent(json: String)
    /** Raw output of terminal [terminal]. Called on the main thread. */
    fun onTerminalOutput(terminal: Int, bytes: ByteArray)
    /** Compact UTF-8 JSON delta for live streaming in chat [chat]. Called on the main thread. */
    fun onChatDelta(chat: Int, bytes: ByteArray)
}

object HeelerCore {
    init {
        System.loadLibrary("c++_shared")
        // The built-in Tailscale (BRIDGE.md, "Overlay networks"); libheelerandroid.so links it.
        System.loadLibrary("tailscale")
        System.loadLibrary("heelerandroid")
    }
    /** Call once, on the main thread. Returns 0, or a negative code (see Start). */
    external fun start(configJson: String, listener: HeelerListener): Int
    /** One command (see Commands). Any thread. */
    external fun send(commandJson: String)
    /** Keyboard bytes for an open terminal. Any thread; order is kept. */
    external fun terminalInput(terminal: Int, bytes: ByteArray)
    /** The terminal's grid size in cells. Any thread. */
    external fun terminalResize(terminal: Int, columns: Int, rows: Int)
}
