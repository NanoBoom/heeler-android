package dev.heeler.android

import android.app.Application
import dev.heeler.android.core.AppState

class HeelerApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // BRIDGE.md: start on the main thread, before any other call.
        AppState.start(this)
    }
}
