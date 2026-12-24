package dev.heeler.android

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.heeler.android.core.AppLocale
import dev.heeler.android.core.AppState
import dev.heeler.android.ui.HeelerApp

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppState.syncLocaleIfNeeded(this)
        enableEdgeToEdge()
        setContent { HeelerApp() }
    }

    override fun onStart() {
        super.onStart()
        AppState.syncLocaleIfNeeded(this)
        AppState.send("app.foreground")
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        AppState.syncLocaleIfNeeded(this)
    }

    override fun onStop() {
        AppState.send("app.background")
        super.onStop()
    }
}
