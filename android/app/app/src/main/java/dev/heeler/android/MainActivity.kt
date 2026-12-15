package dev.heeler.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.heeler.android.core.AppState
import dev.heeler.android.ui.HeelerApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { HeelerApp() }
    }

    override fun onStart() {
        super.onStart()
        AppState.send("app.foreground")
    }

    override fun onStop() {
        AppState.send("app.background")
        super.onStop()
    }
}
