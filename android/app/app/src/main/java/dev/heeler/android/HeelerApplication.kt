package dev.heeler.android

import android.app.Application
import android.content.Context
import dev.heeler.android.core.AppLocale
import dev.heeler.android.core.AppState

class HeelerApplication : Application() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrapContext(newBase))
    }

    override fun onCreate() {
        super.onCreate()
        // BRIDGE.md: start on the main thread, before any other call.
        AppState.start(this)
    }
}
